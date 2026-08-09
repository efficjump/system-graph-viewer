package io.systemgraph.viewer.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.systemgraph.viewer.config.ChangeReviewProperties;
import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.GraphModels.AnalysisStatus;
import io.systemgraph.viewer.domain.GraphModels.ColumnInfo;
import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.GraphModels.FlowInfo;
import io.systemgraph.viewer.domain.GraphModels.FlowStep;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.domain.GraphModels.TableInfo;
import io.systemgraph.viewer.domain.ProjectModels.AnalysisRun;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.domain.SnapshotDiffModels.ChangeType;
import io.systemgraph.viewer.domain.SnapshotDiffModels.EntityType;
import io.systemgraph.viewer.repository.ProjectStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SnapshotDiffServiceTest {
    private static final String PROJECT_ID = "project-1";
    private static final Evidence EVIDENCE = new Evidence(
            "src/main/java/example/OrderService.java",
            12,
            16,
            "class OrderService"
    );

    @Test
    void comparesLatestAndPreviousRetainedSnapshotsAcrossEveryEntityType() {
        ProjectStore store = mock(ProjectStore.class);
        AnalysisSnapshot base = baseSnapshot();
        AnalysisSnapshot target = targetSnapshot();
        when(store.findSnapshot(PROJECT_ID)).thenReturn(Optional.of(target));
        when(store.findRunsForProject(PROJECT_ID)).thenReturn(List.of(
                run("run-target", target),
                run("run-base", base),
                run("run-pruned", "pruned", Instant.parse("2026-08-07T00:00:00Z"))
        ));
        when(store.findSnapshotById(base.id())).thenReturn(Optional.of(base));
        when(store.findSnapshotById("pruned")).thenReturn(Optional.empty());

        var response = service(store).compare(PROJECT_ID, null, null);

        assertThat(response.comparable()).isTrue();
        assertThat(response.base().id()).isEqualTo(base.id());
        assertThat(response.target().id()).isEqualTo(target.id());
        assertThat(response.availableSnapshots()).extracting(ref -> ref.id())
                .containsExactly(target.id(), base.id());
        assertThat(response.summary().total()).isEqualTo(8);
        assertThat(response.summary().added()).isEqualTo(2);
        assertThat(response.summary().removed()).isEqualTo(2);
        assertThat(response.summary().modified()).isEqualTo(4);
        assertThat(response.summary().byEntityType().get(EntityType.NODE))
                .satisfies(counts -> {
                    assertThat(counts.total()).isEqualTo(3);
                    assertThat(counts.added()).isEqualTo(1);
                    assertThat(counts.removed()).isEqualTo(1);
                    assertThat(counts.modified()).isEqualTo(1);
                });
        assertThat(response.changes()).anySatisfy(change -> {
            assertThat(change.entityType()).isEqualTo(EntityType.NODE);
            assertThat(change.entityId()).isEqualTo("service:orders");
            assertThat(change.changeType()).isEqualTo(ChangeType.MODIFIED);
            assertThat(change.changedFields()).containsExactly("label");
            assertThat(change.before()).containsEntry("label", "Order service");
            assertThat(change.after()).containsEntry("label", "Order application service");
            assertThat(change.beforeEvidence()).containsExactly(EVIDENCE);
            assertThat(change.affectedNodeIds()).contains("service:orders", "table:app.orders");
        });
        assertThat(response.changes()).anySatisfy(change -> {
            assertThat(change.entityType()).isEqualTo(EntityType.TABLE);
            assertThat(change.entityId()).isEqualTo("table:app.orders");
            assertThat(change.changedFields()).containsExactly("columns");
        });
    }

    @Test
    void honorsExplicitSnapshotSelectionInsteadOfForcingTheLatestPair() {
        ProjectStore store = mock(ProjectStore.class);
        AnalysisSnapshot oldest = snapshot(
                "snapshot-oldest",
                Instant.parse("2026-08-07T00:00:00Z"),
                List.of(node("service", "Old")),
                List.of(),
                List.of(),
                List.of()
        );
        AnalysisSnapshot middle = snapshot(
                "snapshot-middle",
                Instant.parse("2026-08-08T00:00:00Z"),
                List.of(node("service", "Middle")),
                List.of(),
                List.of(),
                List.of()
        );
        AnalysisSnapshot latest = snapshot(
                "snapshot-latest",
                Instant.parse("2026-08-09T00:00:00Z"),
                List.of(node("service", "Latest")),
                List.of(),
                List.of(),
                List.of()
        );
        when(store.findSnapshot(PROJECT_ID)).thenReturn(Optional.of(latest));
        when(store.findRunsForProject(PROJECT_ID)).thenReturn(List.of(
                run("run-latest", latest), run("run-middle", middle), run("run-oldest", oldest)
        ));
        when(store.findSnapshotById(oldest.id())).thenReturn(Optional.of(oldest));
        when(store.findSnapshotById(middle.id())).thenReturn(Optional.of(middle));

        var response = service(store).compare(PROJECT_ID, oldest.id(), middle.id());

        assertThat(response.base().id()).isEqualTo(oldest.id());
        assertThat(response.target().id()).isEqualTo(middle.id());
        assertThat(response.changes()).singleElement().satisfies(change ->
                assertThat(change.changedFields()).containsExactly("label", "qualifiedName")
        );
    }

    @Test
    void rejectsARequestedSnapshotOwnedByAnotherProject() {
        ProjectStore store = mock(ProjectStore.class);
        AnalysisSnapshot foreign = new AnalysisSnapshot(
                "foreign-snapshot",
                "project-2",
                AnalysisStatus.COMPLETED,
                Instant.parse("2026-08-08T00:00:00Z"),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null,
                List.of(), List.of()
        );
        when(store.findSnapshot(PROJECT_ID)).thenReturn(Optional.empty());
        when(store.findRunsForProject(PROJECT_ID)).thenReturn(List.of());
        when(store.findSnapshotById(foreign.id())).thenReturn(Optional.of(foreign));

        assertThatThrownBy(() -> service(store).compare(PROJECT_ID, foreign.id(), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not belong to project", PROJECT_ID);
    }

    @Test
    void rejectsAnUnknownProjectBeforeLookingUpSnapshots() {
        ProjectStore store = mock(ProjectStore.class);
        when(store.findProject("missing-project")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> new SnapshotDiffService(
                store,
                new ObjectMapper().findAndRegisterModules()
        ).compare("missing-project", null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Project not found.");
    }

    @Test
    void returnsANonComparableResponseWhenOnlyOneSnapshotIsRetained() {
        ProjectStore store = mock(ProjectStore.class);
        AnalysisSnapshot only = snapshot(
                "snapshot-only",
                Instant.parse("2026-08-09T00:00:00Z"),
                List.of(node("service", "Only")),
                List.of(),
                List.of(),
                List.of()
        );
        when(store.findSnapshot(PROJECT_ID)).thenReturn(Optional.of(only));
        when(store.findRunsForProject(PROJECT_ID)).thenReturn(List.of(run("run-only", only)));

        var response = service(store).compare(PROJECT_ID, null, null);

        assertThat(response.comparable()).isFalse();
        assertThat(response.base()).isNull();
        assertThat(response.target().id()).isEqualTo(only.id());
        assertThat(response.summary().total()).isZero();
        assertThat(response.changes()).isEmpty();
    }

    @Test
    void boundsAffectedNodesForHighlyConnectedGraphs() {
        ProjectStore store = mock(ProjectStore.class);
        List<GraphNode> beforeNodes = new ArrayList<>();
        List<GraphNode> afterNodes = new ArrayList<>();
        List<GraphEdge> edges = new ArrayList<>();
        beforeNodes.add(node("root", "Before"));
        afterNodes.add(node("root", "After"));
        for (int index = 0; index < 400; index++) {
            GraphNode neighbor = node("neighbor-" + index, "Neighbor " + index);
            beforeNodes.add(neighbor);
            afterNodes.add(neighbor);
            edges.add(edge("edge-" + index, "root", neighbor.id(), 1));
        }
        AnalysisSnapshot base = snapshot(
                "snapshot-base",
                Instant.parse("2026-08-08T00:00:00Z"),
                beforeNodes,
                edges,
                List.of(),
                List.of()
        );
        AnalysisSnapshot target = snapshot(
                "snapshot-target",
                Instant.parse("2026-08-09T00:00:00Z"),
                afterNodes,
                edges,
                List.of(),
                List.of()
        );
        when(store.findSnapshot(PROJECT_ID)).thenReturn(Optional.of(target));
        when(store.findRunsForProject(PROJECT_ID)).thenReturn(List.of(
                run("run-target", target), run("run-base", base)
        ));
        when(store.findSnapshotById(base.id())).thenReturn(Optional.of(base));

        when(store.findProject(PROJECT_ID)).thenReturn(Optional.of(new Project(
                PROJECT_ID,
                "Fixture",
                "Snapshot diff fixture",
                "/fixture",
                List.of(),
                null,
                "completed",
                null,
                null,
                null,
                List.of()
        )));
        SnapshotDiffService boundedService = new SnapshotDiffService(
                store,
                new ObjectMapper().findAndRegisterModules(),
                new ChangeReviewProperties(32, 2, 24, 12, 24, 4, 1_000),
                null
        );

        var response = boundedService.compare(PROJECT_ID, null, null);

        assertThat(response.changes()).singleElement().satisfies(change -> {
            assertThat(change.entityId()).isEqualTo("root");
            assertThat(change.affectedNodeIds()).contains("root").hasSizeLessThanOrEqualTo(32);
        });
    }

    @Test
    void appliesRelationVisibilityOverridesBeforeCalculatingChanges() {
        ProjectStore store = mock(ProjectStore.class);
        RelationReviewService reviews = mock(RelationReviewService.class);
        List<GraphNode> nodes = List.of(node("source", "Source"), node("target", "Target"));
        AnalysisSnapshot base = snapshot(
                "snapshot-base",
                Instant.parse("2026-08-08T00:00:00Z"),
                nodes,
                List.of(),
                List.of(),
                List.of()
        );
        AnalysisSnapshot target = snapshot(
                "snapshot-target",
                Instant.parse("2026-08-09T00:00:00Z"),
                nodes,
                List.of(new GraphEdge(
                        "edge:inferred",
                        "source",
                        "target",
                        "calls",
                        "heuristic",
                        0.6,
                        List.of(),
                        Map.of()
                )),
                List.of(),
                List.of()
        );
        AnalysisSnapshot hiddenTarget = snapshot(
                target.id(),
                target.generatedAt(),
                nodes,
                List.of(),
                List.of(),
                List.of()
        );
        when(store.findProject(PROJECT_ID)).thenReturn(Optional.of(new Project(
                PROJECT_ID, "Fixture", "fixture", "/fixture", List.of(),
                target.generatedAt(), "completed", null, 2, 1, List.of()
        )));
        when(store.findSnapshot(PROJECT_ID)).thenReturn(Optional.of(target));
        when(store.findRunsForProject(PROJECT_ID)).thenReturn(List.of(
                run("run-target", target), run("run-base", base)
        ));
        when(store.findSnapshotById(base.id())).thenReturn(Optional.of(base));
        when(reviews.applyVisibility(base)).thenReturn(base);
        when(reviews.applyVisibility(target)).thenReturn(hiddenTarget);

        var response = new SnapshotDiffService(
                store,
                new ObjectMapper().findAndRegisterModules(),
                reviews
        ).compare(PROJECT_ID, null, null);

        assertThat(response.comparable()).isTrue();
        assertThat(response.changes()).isEmpty();
        assertThat(response.summary().total()).isZero();
        verify(reviews).applyVisibility(base);
        verify(reviews).applyVisibility(target);
    }

    private SnapshotDiffService service(ProjectStore store) {
        when(store.findProject(PROJECT_ID)).thenReturn(Optional.of(new Project(
                PROJECT_ID,
                "Fixture",
                "Snapshot diff fixture",
                "/fixture",
                List.of(),
                null,
                "completed",
                null,
                null,
                null,
                List.of()
        )));
        return new SnapshotDiffService(store, new ObjectMapper().findAndRegisterModules());
    }

    private AnalysisSnapshot baseSnapshot() {
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("module", "orders");
        attributes.put("ownerType", "service");
        GraphNode service = new GraphNode(
                "service:orders", "service", "Order service", "example.OrderService",
                attributes, List.of(EVIDENCE)
        );
        GraphNode table = node("table:app.orders", "orders");
        return snapshot(
                "snapshot-base",
                Instant.parse("2026-08-08T00:00:00Z"),
                List.of(service, node("legacy", "Legacy"), table),
                List.of(
                        edge("access", service.id(), table.id(), 0.8),
                        edge("legacy-edge", "legacy", service.id(), 1)
                ),
                List.of(table(false)),
                List.of(flow("flow:orders", "Create order"))
        );
    }

    private AnalysisSnapshot targetSnapshot() {
        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("ownerType", "service");
        attributes.put("module", "orders");
        GraphNode service = new GraphNode(
                "service:orders", "service", "Order application service", "example.OrderService",
                attributes, List.of(EVIDENCE)
        );
        GraphNode table = node("table:app.orders", "orders");
        return snapshot(
                "snapshot-target",
                Instant.parse("2026-08-09T00:00:00Z"),
                List.of(service, node("new-service", "New service"), table),
                List.of(
                        edge("access", service.id(), table.id(), 0.95),
                        edge("new-edge", "new-service", service.id(), 1)
                ),
                List.of(table(true)),
                List.of(flow("flow:orders", "Submit order"))
        );
    }

    private TableInfo table(boolean includeStatus) {
        List<ColumnInfo> columns = new ArrayList<>();
        columns.add(new ColumnInfo("id", "bigint", false, true, 1, null, null));
        if (includeStatus) {
            columns.add(new ColumnInfo("status", "varchar(32)", false, false, 2, null, null));
        }
        return new TableInfo("app", "orders", "TABLE", null, columns, List.of());
    }

    private FlowInfo flow(String id, String name) {
        return new FlowInfo(
                id,
                name,
                "POST /api/orders",
                List.of(
                        new FlowStep("service:orders", "Order service", "service"),
                        new FlowStep("table:app.orders", "orders", "table")
                ),
                1,
                List.of(EVIDENCE),
                false
        );
    }

    private AnalysisSnapshot snapshot(
            String id,
            Instant generatedAt,
            List<GraphNode> nodes,
            List<GraphEdge> edges,
            List<TableInfo> tables,
            List<FlowInfo> flows
    ) {
        return new AnalysisSnapshot(
                id,
                PROJECT_ID,
                AnalysisStatus.COMPLETED,
                generatedAt,
                nodes,
                edges,
                tables,
                flows,
                List.of(),
                List.of(),
                null,
                List.of(),
                List.of()
        );
    }

    private GraphNode node(String id, String label) {
        return new GraphNode(id, id.startsWith("table:") ? "table" : "method", label, label, Map.of(), List.of());
    }

    private GraphEdge edge(String id, String source, String target, double confidence) {
        return new GraphEdge(
                id, source, target, "calls", "static-analysis", confidence, List.of(), Map.of()
        );
    }

    private AnalysisRun run(String id, AnalysisSnapshot snapshot) {
        return run(id, snapshot.id(), snapshot.generatedAt());
    }

    private AnalysisRun run(String id, String snapshotId, Instant completedAt) {
        return new AnalysisRun(
                id,
                PROJECT_ID,
                "completed",
                100,
                "completed",
                completedAt.minusSeconds(5),
                completedAt,
                "done",
                snapshotId
        );
    }
}
