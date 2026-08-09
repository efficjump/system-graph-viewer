package io.systemgraph.viewer.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.systemgraph.viewer.config.FindingProperties;
import io.systemgraph.viewer.config.StateProperties;
import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.GraphModels.AnalysisStatus;
import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.domain.GraphModels.RelationInfo;
import io.systemgraph.viewer.domain.GraphModels.TableInfo;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.domain.RelationReviewModels.RelationReviewDecision;
import io.systemgraph.viewer.repository.PersistentStateStore;
import io.systemgraph.viewer.repository.ProjectStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RelationReviewServiceTest {
    private static final String PROJECT_ID = "project-relations";
    private static final String INFERRED_EDGE_ID = "edge:inferred-orders-customer";
    private static final String DECLARED_EDGE_ID = "edge:declared-orders-service";
    private static final Instant NOW = Instant.parse("2026-08-09T12:00:00Z");

    private ProjectStore store;

    @TempDir
    Path stateDirectory;

    @BeforeEach
    void setUp() {
        store = new ProjectStore();
        store.save(new Project(
                PROJECT_ID,
                "Relations",
                "Relation review fixture",
                "/fixture",
                List.of(),
                NOW,
                "completed",
                100,
                3,
                2,
                List.of()
        ), null);
        store.saveSnapshot(snapshot());
    }

    @Test
    void listsOnlyInferredRelationsFromGraphAndTableMetadata() {
        var response = serviceAt(NOW).list(PROJECT_ID);

        assertThat(response.projectId()).isEqualTo(PROJECT_ID);
        assertThat(response.relations())
                .extracting(item -> item.relationId())
                .contains(INFERRED_EDGE_ID)
                .doesNotContain(DECLARED_EDGE_ID);
        assertThat(response.relations())
                .filteredOn(item -> item.relationId().equals(INFERRED_EDGE_ID))
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.decision()).isEqualTo(RelationReviewDecision.DEFAULT);
                    assertThat(item.storedDecision()).isEqualTo(RelationReviewDecision.DEFAULT);
                    assertThat(item.updatedAt()).isNull();
                });
        assertThat(response.relations()).hasSize(2);
    }

    @Test
    void appliesAndExpiresAHiddenOverrideWithoutLosingTheAuditRecord() {
        RelationReviewService service = serviceAt(NOW);
        Instant expiry = NOW.plusSeconds(600);

        var hidden = service.update(
                PROJECT_ID,
                INFERRED_EDGE_ID,
                RelationReviewDecision.HIDDEN,
                "False positive caused by a generated query.",
                expiry
        );

        assertThat(hidden.decision()).isEqualTo(RelationReviewDecision.HIDDEN);
        assertThat(hidden.storedDecision()).isEqualTo(RelationReviewDecision.HIDDEN);
        assertThat(store.findRelationReviews(PROJECT_ID).orElseThrow().reviews())
                .containsKey(INFERRED_EDGE_ID);

        RelationReviewService afterExpiry = serviceAt(expiry.plusSeconds(1));
        assertThat(afterExpiry.list(PROJECT_ID).relations())
                .filteredOn(item -> item.relationId().equals(INFERRED_EDGE_ID))
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.decision()).isEqualTo(RelationReviewDecision.DEFAULT);
                    assertThat(item.storedDecision()).isEqualTo(RelationReviewDecision.HIDDEN);
                    assertThat(item.expired()).isTrue();
                    assertThat(item.note()).contains("generated query");
                });

        afterExpiry.update(
                PROJECT_ID,
                INFERRED_EDGE_ID,
                RelationReviewDecision.DEFAULT,
                null,
                null
        );
        assertThat(store.findRelationReviews(PROJECT_ID).orElseThrow().reviews())
                .doesNotContainKey(INFERRED_EDGE_ID);
    }

    @Test
    void rejectsOverridesForRelationsThatAreNotInferred() {
        assertThatThrownBy(() -> serviceAt(NOW).update(
                PROJECT_ID,
                DECLARED_EDGE_ID,
                RelationReviewDecision.CONFIRMED,
                null,
                null
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Inferred relation not found");
    }

    @Test
    void restoresAReviewAfterReanalysisAndProcessRestart() {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        StateProperties stateProperties = new StateProperties(
                true,
                stateDirectory.toString(),
                true,
                2,
                8_000_000
        );
        ProjectStore firstStore = new ProjectStore(
                new PersistentStateStore(mapper, stateProperties)
        );
        Project project = project();
        firstStore.save(project, null);
        firstStore.saveSnapshot(snapshot());
        RelationReviewService firstService = new RelationReviewService(
                firstStore,
                FindingProperties.defaults(),
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
        firstService.update(
                PROJECT_ID,
                INFERRED_EDGE_ID,
                RelationReviewDecision.CONFIRMED,
                "Checked against the generated SQL.",
                null
        );

        AnalysisSnapshot reanalyzed = new AnalysisSnapshot(
                "snapshot-relations-next",
                PROJECT_ID,
                AnalysisStatus.COMPLETED,
                NOW.plusSeconds(30),
                snapshot().nodes(),
                snapshot().edges(),
                snapshot().tables(),
                List.of(),
                List.of(),
                List.of(),
                null,
                List.of(),
                List.of()
        );
        firstStore.saveSnapshot(reanalyzed);

        ProjectStore restoredStore = new ProjectStore(
                new PersistentStateStore(mapper, stateProperties)
        );
        RelationReviewService restoredService = new RelationReviewService(
                restoredStore,
                FindingProperties.defaults(),
                Clock.fixed(NOW.plusSeconds(60), ZoneOffset.UTC)
        );

        assertThat(restoredService.list(PROJECT_ID).relations())
                .filteredOn(item -> item.relationId().equals(INFERRED_EDGE_ID))
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.decision()).isEqualTo(RelationReviewDecision.CONFIRMED);
                    assertThat(item.storedDecision()).isEqualTo(RelationReviewDecision.CONFIRMED);
                    assertThat(item.note()).isEqualTo("Checked against the generated SQL.");
                    assertThat(item.expired()).isFalse();
                });
    }

    private RelationReviewService serviceAt(Instant instant) {
        return new RelationReviewService(
                store,
                FindingProperties.defaults(),
                Clock.fixed(instant, ZoneOffset.UTC)
        );
    }

    private AnalysisSnapshot snapshot() {
        GraphNode orders = node("table:app.orders", "orders");
        GraphNode customers = node("table:app.customers", "customers");
        GraphNode service = node("service:orders", "OrderService");
        GraphEdge inferred = new GraphEdge(
                INFERRED_EDGE_ID,
                orders.id(),
                customers.id(),
                "sql-join",
                "sql-join-inference",
                0.8,
                List.of(new Evidence("queries/orders.sql", 12, 12, "join customers")),
                Map.of()
        );
        GraphEdge declared = new GraphEdge(
                DECLARED_EDGE_ID,
                service.id(),
                orders.id(),
                "writes",
                "static-analysis",
                1,
                List.of(),
                Map.of()
        );
        TableInfo table = new TableInfo(
                "app",
                "orders",
                "TABLE",
                null,
                List.of(),
                List.of(new RelationInfo(
                        "orders",
                        "customer_id",
                        "customers",
                        "id",
                        "sql-join",
                        "heuristic",
                        0.7,
                        List.of(new Evidence("queries/orders.sql", 12, 12, "customer_id = id"))
                ))
        );
        return new AnalysisSnapshot(
                "snapshot-relations",
                PROJECT_ID,
                AnalysisStatus.COMPLETED,
                NOW,
                List.of(orders, customers, service),
                List.of(inferred, declared),
                List.of(table),
                List.of(),
                List.of(),
                List.of(),
                null,
                List.of(),
                List.of()
        );
    }

    private Project project() {
        return new Project(
                PROJECT_ID,
                "Relations",
                "Relation review fixture",
                "/fixture",
                List.of(),
                NOW,
                "completed",
                100,
                3,
                2,
                List.of()
        );
    }

    private GraphNode node(String id, String label) {
        return new GraphNode(
                id,
                id.startsWith("table:") ? "table" : "service",
                label,
                label,
                Map.of(),
                List.of()
        );
    }
}
