package io.systemgraph.viewer.web;

import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.GraphModels.AnalysisStatus;
import io.systemgraph.viewer.domain.GraphModels.Coverage;
import io.systemgraph.viewer.domain.GraphModels.ColumnInfo;
import io.systemgraph.viewer.domain.GraphModels.Diagnostic;
import io.systemgraph.viewer.domain.GraphModels.DiagnosticSeverity;
import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.domain.GraphModels.Finding;
import io.systemgraph.viewer.domain.GraphModels.RelationInfo;
import io.systemgraph.viewer.domain.GraphModels.TableInfo;
import io.systemgraph.viewer.domain.ProjectModels.AnalysisRun;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.config.SensitiveDataProperties;
import io.systemgraph.viewer.config.FindingProperties;
import io.systemgraph.viewer.domain.FindingReviewModels.FindingReviewStatus;
import io.systemgraph.viewer.domain.RelationReviewModels.RelationReview;
import io.systemgraph.viewer.domain.RelationReviewModels.RelationReviewDecision;
import io.systemgraph.viewer.domain.RelationReviewModels.RelationReviewState;
import io.systemgraph.viewer.repository.PersistentStateStore;
import io.systemgraph.viewer.repository.ProjectStore;
import io.systemgraph.viewer.service.FindingReviewService;
import io.systemgraph.viewer.service.FlowProfileFactory;
import io.systemgraph.viewer.service.GraphQueryService;
import io.systemgraph.viewer.service.NodePresentationFactory;
import io.systemgraph.viewer.service.RelationIdentity;
import io.systemgraph.viewer.service.RelationReviewService;
import io.systemgraph.viewer.service.SensitiveColumnClassifier;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class WorkspaceViewFactoryTest {
    private final WorkspaceViewFactory factory = new WorkspaceViewFactory();

    @Test
    void resolvesQualifiedJdbcRelationsAndMergesDuplicateSemanticRelations() {
        RelationInfo first = relation("database-metadata", "first declaration");
        RelationInfo second = relation("schema.sql", "second declaration");
        TableInfo orders = new TableInfo(
                "order_system",
                "orders",
                "TABLE",
                null,
                List.of(),
                List.of(first, second)
        );
        Map<String, String> tableIds = Map.of(
                "order_system.orders", "table:order_system.orders",
                "order_system.customers", "table:order_system.customers"
        );

        List<WorkspaceViewFactory.TableRelationView> relations =
                factory.tableRelations(List.of(orders), tableIds);

        assertThat(relations).singleElement().satisfies(relation -> {
            assertThat(relation.sourceTable()).isEqualTo("table:order_system.orders");
            assertThat(relation.targetTable()).isEqualTo("table:order_system.customers");
            assertThat(relation.evidence()).hasSize(2);
        });
    }

    @Test
    void groupsCompositeForeignKeyColumnsByConstraintName() {
        RelationInfo first = new RelationInfo(
                "orders", "tenant_id", "customers", "tenant_id", "foreign-key",
                "schema-ddl", 1, List.of(), "fk_orders_customer"
        );
        RelationInfo second = new RelationInfo(
                "orders", "customer_id", "customers", "id", "foreign-key",
                "schema-ddl", 1, List.of(), "fk_orders_customer"
        );
        TableInfo orders = new TableInfo(
                "", "orders", "TABLE", null, List.of(), List.of(first, second)
        );

        List<WorkspaceViewFactory.TableRelationView> relations = factory.tableRelations(
                List.of(orders),
                Map.of("orders", "table:orders", "customers", "table:customers")
        );

        assertThat(relations).singleElement().satisfies(relation -> {
            assertThat(relation.sourceColumns()).containsExactly("tenant_id", "customer_id");
            assertThat(relation.targetColumns()).containsExactly("tenant_id", "id");
        });
    }

    @Test
    void classifiesSensitiveColumnsFromConfigurableRules() {
        WorkspaceViewFactory configuredFactory = new WorkspaceViewFactory(
                new GraphQueryService(),
                new SensitiveColumnClassifier(new SensitiveDataProperties(
                        List.of("(?i)(^|_)(pin|email)(_|$)"),
                        List.of("(?i)personal information")
                ))
        );
        TableInfo users = new TableInfo(
                "app", "users", "TABLE", null,
                List.of(
                        new ColumnInfo("pin_hash", "varchar", false, false, 1, null, null),
                        new ColumnInfo("display_name", "varchar", true, false, 2, null, null)
                ),
                List.of()
        );
        AnalysisSnapshot snapshot = new AnalysisSnapshot(
                "snapshot-sensitive", "project-sensitive", AnalysisStatus.COMPLETED, Instant.now(),
                List.of(), List.of(), List.of(users), List.of(), List.of(), List.of(),
                new Coverage(1, 1, 0, 0, 1, 1, 1, 0, 100), List.of(), List.of()
        );
        Project project = new Project(
                "project-sensitive", "Fixture", "fixture", "/fixture", List.of(),
                snapshot.generatedAt(), "completed", 100, 0, 0, List.of()
        );

        WorkspaceViewFactory.WorkspaceSnapshotView view = configuredFactory.create(
                project, snapshot, List.of()
        );

        assertThat(view.tables()).singleElement().satisfies(table -> {
            assertThat(table.columns()).filteredOn(column -> column.name().equals("pin_hash"))
                    .singleElement().extracting(WorkspaceViewFactory.ColumnView::sensitive)
                    .isEqualTo(true);
            assertThat(table.columns()).filteredOn(column -> column.name().equals("display_name"))
                    .singleElement().extracting(WorkspaceViewFactory.ColumnView::sensitive)
                    .isEqualTo(false);
        });
    }

    @Test
    void keepsCoverageAndDiagnosticsBoundToEachAnalysisRunSnapshot() {
        Instant firstStartedAt = Instant.parse("2026-07-26T01:00:00Z");
        Instant secondStartedAt = Instant.parse("2026-07-26T02:00:00Z");
        AnalysisSnapshot firstSnapshot = snapshot(
                "snapshot-1",
                firstStartedAt.plusSeconds(10),
                new Coverage(10, 6, 2, 3, 4, 2, 2, 0, 60),
                new Diagnostic(
                        DiagnosticSeverity.WARNING,
                        "FIRST_RUN_WARNING",
                        "First run warning.",
                        "test-analyzer",
                        null
                )
        );
        AnalysisSnapshot secondSnapshot = snapshot(
                "snapshot-2",
                secondStartedAt.plusSeconds(20),
                new Coverage(12, 11, 4, 8, 6, 2, 2, 0, 91.67),
                new Diagnostic(
                        DiagnosticSeverity.INFO,
                        "SECOND_RUN_INFO",
                        "Second run info.",
                        "test-analyzer",
                        null
                )
        );
        AnalysisRun firstRun = run(
                "run-1", firstStartedAt, firstStartedAt.plusSeconds(10), firstSnapshot.id()
        ).withResult(firstSnapshot);
        AnalysisRun secondRun = run(
                "run-2", secondStartedAt, secondStartedAt.plusSeconds(20), secondSnapshot.id()
        ).withResult(secondSnapshot);
        Project project = new Project(
                "project-1",
                "Fixture",
                "fixture project",
                "/fixture",
                List.of("Auto-detect"),
                secondSnapshot.generatedAt(),
                "completed",
                100,
                0,
                0,
                List.of()
        );

        WorkspaceViewFactory.WorkspaceSnapshotView view = factory.create(
                project,
                secondSnapshot,
                List.of(secondRun, firstRun)
        );

        assertThat(view.analyses()).hasSize(2);
        assertThat(view.analyses().get(0).coverage().getFirst().analyzed()).isEqualTo(11);
        assertThat(view.analyses().get(0).diagnostics())
                .extracting(WorkspaceViewFactory.DiagnosticView::code)
                .containsExactly("SECOND_RUN_INFO");
        assertThat(view.analyses().get(1).coverage().getFirst().analyzed()).isEqualTo(6);
        assertThat(view.analyses().get(1).diagnostics())
                .extracting(WorkspaceViewFactory.DiagnosticView::code)
                .containsExactly("FIRST_RUN_WARNING");
    }

    @Test
    void diagnosticIdentityIncludesAnalyzerAndEvidenceLocation() {
        Diagnostic first = new Diagnostic(
                DiagnosticSeverity.INFO,
                "DUPLICATE_MESSAGE",
                "The same message.",
                "first-analyzer",
                new Evidence("first.xml", 10, 10, "first")
        );
        Diagnostic second = new Diagnostic(
                DiagnosticSeverity.INFO,
                "DUPLICATE_MESSAGE",
                "The same message.",
                "first-analyzer",
                new Evidence("second.xml", 20, 20, "second")
        );
        AnalysisSnapshot snapshot = new AnalysisSnapshot(
                "snapshot-diagnostics",
                "project-1",
                AnalysisStatus.COMPLETED,
                Instant.now(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                new Coverage(2, 2, 0, 0, 0, 1, 1, 0, 100),
                List.of(first, second),
                List.of()
        );
        Project project = new Project(
                "project-1", "Fixture", "fixture", "/fixture", List.of(),
                snapshot.generatedAt(), "completed", 100, 0, 0, List.of()
        );

        WorkspaceViewFactory.WorkspaceSnapshotView view = factory.create(
                project, snapshot, List.of()
        );

        assertThat(view.diagnostics()).extracting(WorkspaceViewFactory.DiagnosticView::id)
                .doesNotHaveDuplicates();
    }

    @Test
    void preservesTheDetectorOfMixedStaticAndRuntimeEvidence() {
        GraphNode source = new GraphNode(
                "method:source", "method", "source", "example.Source#run()", Map.of(), List.of()
        );
        GraphNode target = new GraphNode(
                "method:target", "method", "target", "example.Target#load()", Map.of(), List.of()
        );
        GraphEdge edge = new GraphEdge(
                "edge:calls",
                source.id(),
                target.id(),
                "calls",
                "static-analysis",
                1,
                List.of(
                        new Evidence("Source.java", 10, 10, "target.load()"),
                        new Evidence(
                                "runtime/local-probe", null, null, "Observed once",
                                "runtime-evidence-ingest"
                        )
                ),
                Map.of("runtimeObserved", true)
        );
        AnalysisSnapshot snapshot = new AnalysisSnapshot(
                "snapshot-evidence",
                "project-evidence",
                AnalysisStatus.COMPLETED,
                Instant.now(),
                List.of(source, target),
                List.of(edge),
                List.of(), List.of(), List.of(), List.of(),
                new Coverage(1, 1, 0, 0, 0, 1, 1, 0, 100),
                List.of(), List.of()
        );
        Project project = new Project(
                "project-evidence", "Fixture", "fixture", "/fixture", List.of(),
                snapshot.generatedAt(), "completed", 100, 2, 1, List.of()
        );

        WorkspaceViewFactory.WorkspaceSnapshotView view = factory.create(project, snapshot, List.of());

        assertThat(view.graph().edges()).singleElement().satisfies(edgeView -> {
            assertThat(edgeView.derivation()).isEqualTo("OBSERVED");
            assertThat(edgeView.evidence())
                    .extracting(WorkspaceViewFactory.EvidenceView::detector)
                    .containsExactly("static-analysis", "runtime-evidence-ingest");
        });
    }

    @Test
    void mergesPersistedFindingReviewIntoTheWorkspaceView() {
        ProjectStore store = new ProjectStore();
        Finding finding = new Finding(
                "finding:stable", "medium", "architecture", "Cycle", "A cycle remains.",
                List.of("node:a", "node:b"), List.of(), "Break one dependency."
        );
        AnalysisSnapshot snapshot = new AnalysisSnapshot(
                "snapshot-review", "project-review", AnalysisStatus.COMPLETED, Instant.now(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(finding),
                new Coverage(1, 1, 0, 0, 0, 1, 1, 0, 100), List.of(), List.of()
        );
        Project project = new Project(
                "project-review", "Fixture", "fixture", "/fixture", List.of(),
                snapshot.generatedAt(), "completed", 100, 0, 0, List.of()
        );
        store.save(project, null);
        store.saveSnapshot(snapshot);
        FindingReviewService reviews = new FindingReviewService(store, FindingProperties.defaults());
        reviews.update(
                project.id(), finding.id(), FindingReviewStatus.RESOLVED, "Verified in schema."
        );
        FlowProfileFactory profiles = new FlowProfileFactory();
        WorkspaceViewFactory reviewFactory = new WorkspaceViewFactory(
                new GraphQueryService(),
                new SensitiveColumnClassifier(new SensitiveDataProperties(List.of(), List.of())),
                profiles,
                new NodePresentationFactory(profiles),
                reviews,
                null
        );

        WorkspaceViewFactory.WorkspaceSnapshotView view = reviewFactory.create(
                project, snapshot, List.of()
        );

        assertThat(view.findings()).singleElement().satisfies(item -> {
            assertThat(item.status()).isEqualTo("resolved");
            assertThat(item.reviewNote()).isEqualTo("Verified in schema.");
            assertThat(item.affectedNodeIds()).containsExactly("node:a", "node:b");
            assertThat(item.recommendation()).isEqualTo("Break one dependency.");
        });
    }

    @Test
    void hidesReviewedInferenceOverridesFromGraphAndTableRelationViews() {
        String projectId = "project-hidden-relations";
        GraphNode orders = new GraphNode(
                "table:app.orders", "table", "orders", "app.orders", Map.of(), List.of()
        );
        GraphNode customers = new GraphNode(
                "table:app.customers", "table", "customers", "app.customers", Map.of(), List.of()
        );
        GraphEdge inferredEdge = new GraphEdge(
                "edge:inferred",
                orders.id(),
                customers.id(),
                "depends-on",
                "sql-join-inference",
                0.8,
                List.of(),
                Map.of()
        );
        RelationInfo inferredTableRelation = new RelationInfo(
                "orders",
                "customer_id",
                "customers",
                "id",
                "sql-join",
                "heuristic",
                0.7,
                List.of()
        );
        TableInfo ordersTable = new TableInfo(
                "app", "orders", "TABLE", null, List.of(), List.of(inferredTableRelation)
        );
        AnalysisSnapshot snapshot = new AnalysisSnapshot(
                "snapshot-hidden-relations",
                projectId,
                AnalysisStatus.COMPLETED,
                Instant.now(),
                List.of(orders, customers),
                List.of(inferredEdge),
                List.of(ordersTable),
                List.of(),
                List.of(),
                List.of(),
                new Coverage(1, 1, 0, 0, 1, 1, 1, 0, 100),
                List.of(),
                List.of()
        );
        Project project = new Project(
                projectId, "Fixture", "fixture", "/fixture", List.of(),
                snapshot.generatedAt(), "completed", 100, 2, 1, List.of()
        );
        ProjectStore store = new ProjectStore();
        store.save(project, null);
        store.saveSnapshot(snapshot);
        RelationReviewService relationReviews = new RelationReviewService(
                store,
                FindingProperties.defaults()
        );
        relationReviews.update(
                projectId,
                inferredEdge.id(),
                RelationReviewDecision.HIDDEN,
                "Generated join is not part of the logical model.",
                null
        );
        Map<String, String> tableIds = Map.of(
                "app.orders", orders.id(),
                "app.customers", customers.id(),
                "orders", orders.id(),
                "customers", customers.id()
        );
        String tableRelationId = RelationIdentity.tableRelationId(
                ordersTable,
                inferredTableRelation,
                tableIds
        );
        relationReviews.update(
                projectId,
                tableRelationId,
                RelationReviewDecision.HIDDEN,
                null,
                null
        );
        FlowProfileFactory profiles = new FlowProfileFactory();
        WorkspaceViewFactory reviewedFactory = new WorkspaceViewFactory(
                new GraphQueryService(),
                new SensitiveColumnClassifier(new SensitiveDataProperties(List.of(), List.of())),
                profiles,
                new NodePresentationFactory(profiles),
                null,
                relationReviews
        );

        WorkspaceViewFactory.WorkspaceSnapshotView view = reviewedFactory.create(
                project,
                snapshot,
                List.of()
        );

        assertThat(view.graph().edges()).isEmpty();
        assertThat(view.tableRelations()).isEmpty();

        Instant expiredAt = Instant.parse("2000-01-01T00:00:00Z");
        store.saveRelationReviews(new RelationReviewState(
                PersistentStateStore.SCHEMA_VERSION,
                projectId,
                Map.of(
                        inferredEdge.id(), new RelationReview(
                                inferredEdge.id(),
                                RelationReviewDecision.HIDDEN,
                                "Graph inference was hidden.",
                                expiredAt.minusSeconds(60),
                                expiredAt
                        ),
                        tableRelationId, new RelationReview(
                                tableRelationId,
                                RelationReviewDecision.HIDDEN,
                                "Table inference was hidden.",
                                expiredAt.minusSeconds(60),
                                expiredAt
                        )
                )
        ));

        WorkspaceViewFactory.WorkspaceSnapshotView restored = reviewedFactory.create(
                project,
                snapshot,
                List.of()
        );

        assertThat(restored.graph().edges()).singleElement().satisfies(edge -> {
            assertThat(edge.reviewDecision()).isEqualTo("default");
            assertThat(edge.reviewStoredDecision()).isEqualTo("hidden");
            assertThat(edge.reviewNote()).isEqualTo("Graph inference was hidden.");
            assertThat(edge.reviewExpiresAt()).isEqualTo(expiredAt);
            assertThat(edge.reviewExpired()).isTrue();
        });
        assertThat(restored.tableRelations()).singleElement().satisfies(relation -> {
            assertThat(relation.reviewDecision()).isEqualTo("default");
            assertThat(relation.reviewStoredDecision()).isEqualTo("hidden");
            assertThat(relation.reviewNote()).isEqualTo("Table inference was hidden.");
            assertThat(relation.reviewExpiresAt()).isEqualTo(expiredAt);
            assertThat(relation.reviewExpired()).isTrue();
        });
    }

    private AnalysisSnapshot snapshot(
            String id,
            Instant generatedAt,
            Coverage coverage,
            Diagnostic diagnostic
    ) {
        return new AnalysisSnapshot(
                id,
                "project-1",
                AnalysisStatus.COMPLETED,
                generatedAt,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                coverage,
                List.of(diagnostic),
                List.of()
        );
    }

    private AnalysisRun run(
            String id,
            Instant startedAt,
            Instant completedAt,
            String snapshotId
    ) {
        return new AnalysisRun(
                id,
                "project-1",
                "completed",
                100,
                "completed",
                startedAt,
                completedAt,
                "Analysis completed.",
                snapshotId
        );
    }

    private RelationInfo relation(String path, String excerpt) {
        return new RelationInfo(
                "order_system.orders",
                "customer_id",
                "order_system.customers",
                "id",
                "foreign-key",
                "jdbc-metadata",
                1,
                List.of(new Evidence(path, null, null, excerpt))
        );
    }
}
