package io.systemgraph.viewer.service;

import io.systemgraph.viewer.config.AnalysisProperties;
import io.systemgraph.viewer.config.IntelligenceProperties;
import io.systemgraph.viewer.config.SensitiveDataProperties;
import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.GraphModels.AnalysisStatus;
import io.systemgraph.viewer.domain.GraphModels.ColumnInfo;
import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.domain.GraphModels.TableInfo;
import io.systemgraph.viewer.domain.IntelligenceModels.ReviewRoutingRequest;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.repository.ProjectStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static io.systemgraph.viewer.domain.GraphModels.Derivations.DECLARED_SOURCE;
import static io.systemgraph.viewer.domain.GraphModels.Derivations.RUNTIME_TRACE;
import static io.systemgraph.viewer.domain.GraphModels.Derivations.STATIC_ANALYSIS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.CALLS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.CONTAINS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.READS;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.CLIENT_REQUEST;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.COLUMN;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.ENDPOINT;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.SQL_STATEMENT;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.TABLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class IntelligenceServiceTest {
    @TempDir
    Path root;

    @TempDir
    Path outside;

    @Test
    void classifiesObservedStaticRuntimeOnlyAndStaticOnlyRelations() {
        ProjectStore store = mock(ProjectStore.class);
        Project project = project("orders", root);
        List<GraphNode> nodes = List.of(
                node("source", "method", "Source", Map.of(), evidence("src/Source.java")),
                node("target", "method", "Target", Map.of(), evidence("src/Target.java"))
        );
        List<GraphEdge> edges = List.of(
                edge("static", "source", "target", CALLS, STATIC_ANALYSIS, Map.of(), List.of()),
                edge("observed", "source", "target", CALLS, STATIC_ANALYSIS, Map.of(
                        "runtimeObserved", true,
                        "runtimeObservationCount", 7,
                        "runtimeFirstSeen", "2026-08-08T00:00:00Z",
                        "runtimeLastSeen", "2026-08-09T00:00:00Z",
                        "runtimeProducerCount", 2
                ), List.of()),
                edge("runtime", "target", "source", CALLS, RUNTIME_TRACE, Map.of(
                        "runtimeObserved", true,
                        "runtimeObservationCount", 3
                ), List.of())
        );
        AnalysisSnapshot snapshot = snapshot("snapshot-orders", project.id(), nodes, edges, List.of());
        when(store.findProject(project.id())).thenReturn(Optional.of(project));
        when(store.findSnapshot(project.id())).thenReturn(Optional.of(snapshot));

        var report = service(store).runtimeDivergence(project.id());

        assertThat(report.counts()).containsEntry("observed_static", 1)
                .containsEntry("runtime_only", 1)
                .containsEntry("static_only", 1);
        assertThat(report.totalRelations()).isEqualTo(3);
        assertThat(report.relations()).extracting(item -> item.status())
                .containsExactly("runtime_only", "static_only", "observed_static");
        assertThat(report.relations()).filteredOn(item -> item.edgeId().equals("observed"))
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.observedCount()).isEqualTo(7);
                    assertThat(item.firstSeen()).isEqualTo(Instant.parse("2026-08-08T00:00:00Z"));
                    assertThat(item.producerCount()).isEqualTo(2);
                });
    }

    @Test
    void boundsRuntimeRelationsWithoutLosingAggregateCountsOrEvidenceLimits() {
        ProjectStore store = mock(ProjectStore.class);
        Project project = project("runtime-budget", root);
        List<GraphNode> nodes = List.of(
                node("source", "method", "Source", Map.of(), List.of()),
                node("target", "method", "Target", Map.of(), List.of())
        );
        List<Evidence> evidence = List.of(
                new Evidence("src/First.java", 1, 1, "first"),
                new Evidence("src/Second.java", 2, 2, "second")
        );
        List<GraphEdge> edges = List.of(
                edge("runtime", "source", "target", CALLS, RUNTIME_TRACE,
                        Map.of("runtimeObservationCount", 4), evidence),
                edge("static-a", "source", "target", CALLS, STATIC_ANALYSIS, Map.of(), evidence),
                edge("static-b", "target", "source", CALLS, STATIC_ANALYSIS, Map.of(), evidence)
        );
        when(store.findProject(project.id())).thenReturn(Optional.of(project));
        when(store.findSnapshot(project.id())).thenReturn(Optional.of(snapshot(
                "runtime-budget-snapshot", project.id(), nodes, edges, List.of()
        )));

        var report = service(store, new IntelligenceProperties(
                1, 1_000, 5_000, 5_000, 12,
                100, 2_000, 100, 262_144, 1
        )).runtimeDivergence(project.id());

        assertThat(report.totalRelations()).isEqualTo(3);
        assertThat(report.returnedRelations()).isOne();
        assertThat(report.truncated()).isTrue();
        assertThat(report.counts()).containsEntry("runtime_only", 1)
                .containsEntry("static_only", 2);
        assertThat(report.relations()).singleElement().satisfies(relation -> {
            assertThat(relation.edgeId()).isEqualTo("runtime");
            assertThat(relation.evidence()).hasSize(1);
        });
        assertThat(report.coverageNote()).contains("truncated to 1 relations");
    }

    @Test
    void rejectsCrossProjectSnapshotsForEveryProjectScopedProjection() {
        ProjectStore store = mock(ProjectStore.class);
        Project requested = project("requested", root);
        AnalysisSnapshot foreign = snapshot(
                "foreign-snapshot", "foreign-project", List.of(), List.of(), List.of()
        );
        when(store.findProject(requested.id())).thenReturn(Optional.of(requested));
        when(store.findSnapshot(requested.id())).thenReturn(Optional.of(foreign));
        IntelligenceService service = service(store);

        assertThatThrownBy(() -> service.runtimeDivergence(requested.id()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Analysis snapshot does not belong to project requested.");
        assertThatThrownBy(() -> service.fieldLineage(requested.id()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Analysis snapshot does not belong to project requested.");
        assertThatThrownBy(() -> service.reviewRouting(
                requested.id(), new ReviewRoutingRequest(List.of())
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Analysis snapshot does not belong to project requested.");
    }

    @Test
    void linksAUniqueNormalizedHttpContractExactlyAndKeepsUnanalyzedProjectsVisible() {
        ProjectStore store = mock(ProjectStore.class);
        Project client = project("client", root);
        Project provider = project("provider", root);
        Project pending = project("pending", root);
        AnalysisSnapshot clientSnapshot = snapshot(
                "snapshot-client", client.id(),
                List.of(node("request", CLIENT_REQUEST, "loadOrder", Map.of(
                        "httpMethod", "get", "path", "https://orders.local/api/orders/${orderId}?expand=true"
                ), evidence("src/client.ts"))),
                List.of(), List.of()
        );
        AnalysisSnapshot providerSnapshot = snapshot(
                "snapshot-provider", provider.id(),
                List.of(node("endpoint", ENDPOINT, "GET /api/orders/{id}", Map.of(
                        "httpMethod", "GET", "path", "/api/orders/{id}/"
                ), evidence("src/OrdersController.java"))),
                List.of(), List.of()
        );
        when(store.findProjects()).thenReturn(List.of(client, pending, provider));
        when(store.findSnapshot(client.id())).thenReturn(Optional.of(clientSnapshot));
        when(store.findSnapshot(provider.id())).thenReturn(Optional.of(providerSnapshot));
        when(store.findSnapshot(pending.id())).thenReturn(Optional.empty());

        var landscape = service(store).landscape();

        assertThat(landscape.projects()).hasSize(3)
                .anySatisfy(item -> {
                    if (item.projectId().equals(pending.id())) {
                        assertThat(item.snapshotId()).isNull();
                        assertThat(item.nodeCount()).isZero();
                    }
                });
        assertThat(landscape.connections()).singleElement().satisfies(connection -> {
            assertThat(connection.protocol()).isEqualTo("http");
            assertThat(connection.contract()).isEqualTo("GET /api/orders/{}");
            assertThat(connection.status()).isEqualTo("exact");
            assertThat(connection.sourceProjectId()).isEqualTo(client.id());
            assertThat(connection.targetProjectId()).isEqualTo(provider.id());
        });
        assertThat(landscape.exactConnections()).isOne();
        assertThat(landscape.message()).contains("Analyzed 2 of 3");
    }

    @Test
    void omitsAMisfiledForeignSnapshotFromTheSystemLandscape() {
        ProjectStore store = mock(ProjectStore.class);
        Project requested = project("requested", root);
        when(store.findProjects()).thenReturn(List.of(requested));
        when(store.findSnapshot(requested.id())).thenReturn(Optional.of(snapshot(
                "foreign-snapshot", "foreign-project",
                List.of(node("foreign", ENDPOINT, "foreign", Map.of(
                        "httpMethod", "GET", "path", "/foreign"
                ), List.of())),
                List.of(),
                List.of()
        )));

        var landscape = service(store).landscape();

        assertThat(landscape.projects()).singleElement().satisfies(project -> {
            assertThat(project.projectId()).isEqualTo(requested.id());
            assertThat(project.snapshotId()).isNull();
            assertThat(project.nodeCount()).isZero();
        });
        assertThat(landscape.connections()).isEmpty();
        assertThat(landscape.message()).contains("Analyzed 0 of 1");
    }

    @Test
    void downgradesAnHttpContractWithMultipleViableProvidersToCandidates() {
        ProjectStore store = mock(ProjectStore.class);
        Project client = project("client", root);
        Project first = project("provider-a", root);
        Project second = project("provider-b", root);
        when(store.findProjects()).thenReturn(List.of(client, first, second));
        when(store.findSnapshot(client.id())).thenReturn(Optional.of(snapshot(
                "client-snapshot", client.id(),
                List.of(node("request", CLIENT_REQUEST, "find", Map.of(
                        "httpMethod", "GET", "path", "/items/{itemId}"
                ), List.of())), List.of(), List.of()
        )));
        when(store.findSnapshot(first.id())).thenReturn(Optional.of(snapshot(
                "first-snapshot", first.id(),
                List.of(node("endpoint-a", ENDPOINT, "find", Map.of(
                        "httpMethod", "GET", "path", "/items/{id}"
                ), List.of())), List.of(), List.of()
        )));
        when(store.findSnapshot(second.id())).thenReturn(Optional.of(snapshot(
                "second-snapshot", second.id(),
                List.of(node("endpoint-b", ENDPOINT, "find", Map.of(
                        "httpMethod", "GET", "path", "/items/{key}"
                ), List.of())), List.of(), List.of()
        )));

        var landscape = service(store).landscape();

        assertThat(landscape.connections()).hasSize(2)
                .allSatisfy(connection -> {
                    assertThat(connection.status()).isEqualTo("candidate");
                    assertThat(connection.confidence()).isLessThan(0.7);
                });
        assertThat(landscape.exactConnections()).isZero();
        assertThat(landscape.candidateConnections()).isEqualTo(2);
    }

    @Test
    void linksExplicitMessageProducerAndConsumerRolesExactly() {
        ProjectStore store = mock(ProjectStore.class);
        Project producer = project("publisher", root);
        Project consumer = project("subscriber", root);
        when(store.findProjects()).thenReturn(List.of(producer, consumer));
        when(store.findSnapshot(producer.id())).thenReturn(Optional.of(snapshot(
                "publisher-snapshot", producer.id(),
                List.of(node("publisher-node", "message-publisher", "OrderPublisher", Map.of(
                        "topic", "orders.changed", "role", "producer"
                ), List.of())), List.of(), List.of()
        )));
        when(store.findSnapshot(consumer.id())).thenReturn(Optional.of(snapshot(
                "subscriber-snapshot", consumer.id(),
                List.of(node("subscriber-node", "message-listener", "OrderListener", Map.of(
                        "topic", "orders.changed", "role", "consumer"
                ), List.of())), List.of(), List.of()
        )));

        var landscape = service(store).landscape();

        assertThat(landscape.connections()).singleElement().satisfies(connection -> {
            assertThat(connection.protocol()).isEqualTo("message");
            assertThat(connection.contract()).isEqualTo("topic:orders.changed");
            assertThat(connection.status()).isEqualTo("exact");
            assertThat(connection.sourceProjectId()).isEqualTo(producer.id());
            assertThat(connection.targetProjectId()).isEqualTo(consumer.id());
        });
    }

    @Test
    void keepsCatalogOnlyDdlColumnsOnHonestTableFallbackLineage() {
        ProjectStore store = mock(ProjectStore.class);
        Project project = project("orders", root);
        Evidence ddl = new Evidence("schema.sql", 2, 2, "customer_email varchar(255)");
        GraphNode table = node("table:app.orders", TABLE, "orders", Map.of(), List.of(ddl));
        GraphNode column = new GraphNode(
                "column:app.orders.customer_email",
                COLUMN,
                "customer_email",
                "app.orders.customer_email",
                Map.of("tableId", table.id(), "columnName", "customer_email"),
                List.of(ddl)
        );
        GraphNode sql = node("sql", SQL_STATEMENT, "selectOrders", Map.of(), evidence("OrderMapper.xml"));
        GraphNode endpoint = node("endpoint", ENDPOINT, "GET /orders", Map.of(), evidence("OrdersController.java"));
        List<GraphEdge> edges = List.of(
                edge("contains", table.id(), column.id(), CONTAINS, DECLARED_SOURCE, Map.of(), List.of(ddl)),
                edge("reads", sql.id(), table.id(), READS, STATIC_ANALYSIS, Map.of(),
                        List.of(new Evidence("OrderMapper.xml", 5, 5, "select * from orders"))),
                edge("calls", endpoint.id(), sql.id(), CALLS, STATIC_ANALYSIS, Map.of(), List.of())
        );
        TableInfo tableInfo = new TableInfo(
                "app", "orders", "TABLE", null,
                List.of(new ColumnInfo("customer_email", "varchar", true, false, 1, null, null)),
                List.of()
        );
        AnalysisSnapshot snapshot = snapshot(
                "snapshot", project.id(), List.of(table, column, sql, endpoint), edges, List.of(tableInfo)
        );
        when(store.findProject(project.id())).thenReturn(Optional.of(project));
        when(store.findSnapshot(project.id())).thenReturn(Optional.of(snapshot));

        var report = service(store).fieldLineage(project.id());

        assertThat(report.sensitiveColumnCount()).isOne();
        assertThat(report.exactColumnEvidenceCount()).isZero();
        assertThat(report.columns()).singleElement().satisfies(lineage -> {
            assertThat(lineage.basis()).isEqualTo("table-fallback");
            assertThat(lineage.endpointNodeIds()).containsExactly(endpoint.id());
            assertThat(lineage.operations()).contains(READS);
            assertThat(lineage.evidence()).contains(ddl);
        });
        assertThat(report.limitation()).contains("does not prove");
    }

    @Test
    void upgradesAColumnWhenTableAccessEvidenceNamesThatColumn() {
        ProjectStore store = mock(ProjectStore.class);
        Project project = project("orders", root);
        GraphNode table = node("table:app.orders", TABLE, "orders", Map.of(), List.of());
        GraphNode sql = node("sql", SQL_STATEMENT, "findEmails", Map.of(), evidence("OrderMapper.xml"));
        GraphNode endpoint = node("endpoint", ENDPOINT, "GET /emails", Map.of(), List.of());
        List<GraphEdge> edges = List.of(
                edge("reads", sql.id(), table.id(), READS, STATIC_ANALYSIS, Map.of(),
                        List.of(new Evidence("OrderMapper.xml", 5, 5,
                                "select customer_email from orders"))),
                edge("calls", endpoint.id(), sql.id(), CALLS, STATIC_ANALYSIS, Map.of(), List.of())
        );
        TableInfo tableInfo = new TableInfo(
                "app", "orders", "TABLE", null,
                List.of(new ColumnInfo("customer_email", "varchar", true, false, 1, null, null)),
                List.of()
        );
        when(store.findProject(project.id())).thenReturn(Optional.of(project));
        when(store.findSnapshot(project.id())).thenReturn(Optional.of(snapshot(
                "snapshot", project.id(), List.of(table, sql, endpoint), edges, List.of(tableInfo)
        )));

        var report = service(store).fieldLineage(project.id());

        assertThat(report.exactColumnEvidenceCount()).isOne();
        assertThat(report.columns()).singleElement().satisfies(lineage -> {
            assertThat(lineage.basis()).isEqualTo("column-evidence");
            assertThat(lineage.endpointNodeIds()).containsExactly(endpoint.id());
            assertThat(lineage.evidence()).anySatisfy(item ->
                    assertThat(item.excerpt()).contains("customer_email")
            );
        });
    }

    @Test
    void boundsFieldLineageWhileReportingTheFullCatalogCardinality() {
        ProjectStore store = mock(ProjectStore.class);
        Project project = project("lineage-budget", root);
        GraphNode table = node("table:app.customers", TABLE, "customers", Map.of(), List.of());
        TableInfo tableInfo = new TableInfo(
                "app", "customers", "TABLE", null,
                List.of(
                        new ColumnInfo("id", "bigint", false, true, 1, null, null),
                        new ColumnInfo("display_name", "varchar", true, false, 2, null, null)
                ),
                List.of()
        );
        when(store.findProject(project.id())).thenReturn(Optional.of(project));
        when(store.findSnapshot(project.id())).thenReturn(Optional.of(snapshot(
                "lineage-budget-snapshot", project.id(), List.of(table), List.of(), List.of(tableInfo)
        )));

        var report = service(store, new IntelligenceProperties(
                500, 1_000, 1, 10, 2,
                100, 2_000, 100, 262_144, 12
        )).fieldLineage(project.id());

        assertThat(report.columnCount()).isEqualTo(2);
        assertThat(report.columns()).singleElement().satisfies(column -> {
            assertThat(column.columnName()).isEqualTo("id");
            assertThat(column.basis()).isEqualTo("table-fallback");
        });
        assertThat(report.limitation()).contains("limited to 1 of 2 columns");
    }

    @Test
    void usesHighestPriorityCodeownersFileAndRecommendsSymbolMatchingTests() throws IOException {
        Files.createDirectories(root.resolve(".github"));
        Files.createDirectories(root.resolve("src/main/java/com/acme"));
        Files.createDirectories(root.resolve("src/test/java/com/acme"));
        Files.writeString(root.resolve(".github/CODEOWNERS"), """
                * @default
                /src/main/java/** @backend
                /src/main/java/com/acme/OrderService.java @orders
                """);
        Files.writeString(root.resolve("CODEOWNERS"), "* @lower-priority\n");
        Files.writeString(root.resolve("src/main/java/com/acme/OrderService.java"),
                "package com.acme; class OrderService { void submitOrder() {} }");
        Files.writeString(root.resolve("src/test/java/com/acme/OrderServiceTest.java"),
                "package com.acme; class OrderServiceTest { OrderService service; void submitOrder() {} }");

        ProjectStore store = mock(ProjectStore.class);
        Project project = project("orders", root);
        GraphNode selected = new GraphNode(
                "service", "service", "OrderService", "com.acme.OrderService#submitOrder()",
                Map.of("methodName", "submitOrder"),
                List.of(
                        new Evidence("src/main/java/com/acme/OrderService.java", 1, 1, "class OrderService"),
                        new Evidence("runtime/collector", null, null, "virtual evidence")
                )
        );
        AnalysisSnapshot snapshot = snapshot(
                "snapshot", project.id(), List.of(selected), List.of(), List.of()
        );
        when(store.findProject(project.id())).thenReturn(Optional.of(project));
        when(store.findSnapshot(project.id())).thenReturn(Optional.of(snapshot));

        var report = service(store).reviewRouting(
                project.id(), new ReviewRoutingRequest(List.of(selected.id(), "unknown"))
        );

        assertThat(report.owners()).singleElement().satisfies(owner -> {
            assertThat(owner.owner()).isEqualTo("@orders");
            assertThat(owner.evidencePaths()).containsExactly("src/main/java/com/acme/OrderService.java");
        });
        assertThat(report.owners()).noneSatisfy(owner ->
                assertThat(owner.owner()).isEqualTo("@lower-priority")
        );
        assertThat(report.testCandidates()).first().satisfies(candidate -> {
            assertThat(candidate.path()).isEqualTo("src/test/java/com/acme/OrderServiceTest.java");
            assertThat(candidate.matchedSymbols()).contains("OrderService", "submitOrder");
        });
        assertThat(report.unmatchedEvidencePaths()).isEmpty();
        assertThat(report.unknownNodeIds()).containsExactly("unknown");
    }

    @Test
    void rejectsOversizedReviewSelectionsBeforeReadingProjectFiles() {
        ProjectStore store = mock(ProjectStore.class);
        Project project = project("review-budget", root);
        when(store.findProject(project.id())).thenReturn(Optional.of(project));
        when(store.findSnapshot(project.id())).thenReturn(Optional.of(snapshot(
                "review-budget-snapshot", project.id(), List.of(), List.of(), List.of()
        )));
        IntelligenceService service = service(store, new IntelligenceProperties(
                500, 1_000, 5_000, 5_000, 12,
                1, 2_000, 100, 262_144, 12
        ));

        assertThatThrownBy(() -> service.reviewRouting(
                project.id(), new ReviewRoutingRequest(List.of("node-a", "node-b"))
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Review routing accepts at most 1 unique node IDs.");
    }

    @Test
    void excludesTraversalAndSensitiveEvidenceFromReviewRouting() throws IOException {
        Files.createDirectories(root.resolve(".github"));
        Files.createDirectories(root.resolve("src/main/java/com/acme"));
        Files.writeString(root.resolve(".github/CODEOWNERS"), "* @owner\n");
        Files.writeString(root.resolve("src/main/java/com/acme/SafeService.java"),
                "package com.acme; class SafeService {}");
        Files.writeString(root.resolve(".env"), "TOKEN=local-secret");
        Path outsideFile = outside.resolve("OutsideReview.java");
        Files.writeString(outsideFile, "class OutsideReview {}");

        ProjectStore store = mock(ProjectStore.class);
        Project project = project("review-safety", root);
        GraphNode selected = new GraphNode(
                "safe-service", "service", "SafeService", "com.acme.SafeService",
                Map.of(),
                List.of(
                        new Evidence("src/main/java/com/acme/SafeService.java", 1, 1, "safe"),
                        new Evidence(root.relativize(outsideFile).toString(), 1, 1, "outside"),
                        new Evidence(".env", 1, 1, "secret")
                )
        );
        when(store.findProject(project.id())).thenReturn(Optional.of(project));
        when(store.findSnapshot(project.id())).thenReturn(Optional.of(snapshot(
                "review-safety-snapshot", project.id(), List.of(selected), List.of(), List.of()
        )));

        var report = service(store).reviewRouting(
                project.id(), new ReviewRoutingRequest(List.of(selected.id()))
        );

        assertThat(report.owners()).singleElement().satisfies(owner -> {
            assertThat(owner.owner()).isEqualTo("@owner");
            assertThat(owner.evidencePaths())
                    .containsExactly("src/main/java/com/acme/SafeService.java");
        });
        assertThat(report.unmatchedEvidencePaths()).isEmpty();
        assertThat(report.message()).contains("across 1 local evidence path");
    }

    private IntelligenceService service(ProjectStore store) {
        return service(store, IntelligenceProperties.defaults());
    }

    private IntelligenceService service(ProjectStore store, IntelligenceProperties properties) {
        SourcePathPolicy policy = new SourcePathPolicy(new AnalysisProperties(
                List.of(root.toString()), 10_000, 1_048_576, 30, ""
        ));
        SensitiveColumnClassifier classifier = new SensitiveColumnClassifier(
                new SensitiveDataProperties(List.of("(?i)email"), List.of())
        );
        return new IntelligenceService(store, classifier, policy, properties);
    }

    private Project project(String id, Path sourceRoot) {
        return new Project(
                id, id, null, sourceRoot.toString(), List.of(), null,
                "completed", null, null, null, List.of()
        );
    }

    private AnalysisSnapshot snapshot(
            String id,
            String projectId,
            List<GraphNode> nodes,
            List<GraphEdge> edges,
            List<TableInfo> tables
    ) {
        return new AnalysisSnapshot(
                id, projectId, AnalysisStatus.COMPLETED, Instant.parse("2026-08-09T00:00:00Z"),
                nodes, edges, tables, List.of(), List.of(), List.of(), null, List.of(), List.of()
        );
    }

    private GraphNode node(
            String id,
            String type,
            String label,
            Map<String, Object> attributes,
            List<Evidence> evidence
    ) {
        return new GraphNode(id, type, label, label, attributes, evidence);
    }

    private GraphEdge edge(
            String id,
            String source,
            String target,
            String type,
            String derivation,
            Map<String, Object> attributes,
            List<Evidence> evidence
    ) {
        return new GraphEdge(id, source, target, type, derivation, 0.9, evidence, attributes);
    }

    private List<Evidence> evidence(String path) {
        return List.of(new Evidence(path, 1, 1, "evidence"));
    }
}
