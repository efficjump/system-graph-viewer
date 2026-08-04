package io.systemgraph.viewer.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.systemgraph.viewer.config.RuntimeEvidenceProperties;
import io.systemgraph.viewer.config.StateProperties;
import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.GraphModels.AnalysisStatus;
import io.systemgraph.viewer.domain.GraphModels.Coverage;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.domain.RuntimeEvidenceModels.RuntimeEvidenceBatch;
import io.systemgraph.viewer.domain.RuntimeEvidenceModels.RuntimeRelationInput;
import io.systemgraph.viewer.repository.PersistentStateStore;
import io.systemgraph.viewer.repository.ProjectStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.systemgraph.viewer.domain.GraphModels.Derivations.STATIC_ANALYSIS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.CALLS;
import static org.assertj.core.api.Assertions.assertThat;

class RuntimeEvidenceServiceTest {
    @Test
    void mergesIdempotentRuntimeObservationsIntoStaticEdges() {
        PersistentStateStore files = new PersistentStateStore(
                new ObjectMapper().findAndRegisterModules(),
                StateProperties.disabled()
        );
        ProjectStore store = new ProjectStore(files);
        Project project = project();
        store.save(project, null);
        GraphNode source = node("method:source", "example.Source#run()");
        GraphNode target = node("method:target", "example.Target#load()");
        GraphEdge staticEdge = new GraphEdge(
                "edge:static",
                source.id(),
                target.id(),
                CALLS,
                STATIC_ANALYSIS,
                0.8,
                List.of(),
                Map.of()
        );
        store.saveSnapshot(snapshot(project.id(), source, target, staticEdge));
        RuntimeEvidenceService service = new RuntimeEvidenceService(
                store,
                files,
                new RuntimeEvidenceProperties(true, 100, 100)
        );
        RuntimeEvidenceBatch batch = new RuntimeEvidenceBatch(
                "batch-1",
                "local-test-agent",
                List.of(new RuntimeRelationInput(
                        source.id(),
                        null,
                        target.id(),
                        null,
                        "CALLS",
                        3,
                        Instant.parse("2026-08-01T00:00:00Z"),
                        Instant.parse("2026-08-01T00:01:00Z"),
                        "trace-1"
                ))
        );

        RuntimeEvidenceService.IngestOutcome accepted = service.ingest(project.id(), batch);
        RuntimeEvidenceService.IngestOutcome duplicate = service.ingest(project.id(), batch);
        Map<String, GraphNode> nodes = new LinkedHashMap<>(Map.of(
                source.id(), source,
                target.id(), target
        ));
        Map<String, GraphEdge> edges = new LinkedHashMap<>(Map.of(staticEdge.id(), staticEdge));
        RuntimeEvidenceService.MergeResult merge = service.apply(project.id(), nodes, edges);

        assertThat(accepted.duplicate()).isFalse();
        assertThat(duplicate.duplicate()).isTrue();
        assertThat(merge.appliedRelations()).isEqualTo(1);
        assertThat(edges.get(staticEdge.id()).derivation()).isEqualTo(STATIC_ANALYSIS);
        assertThat(edges.get(staticEdge.id()).attributes())
                .containsEntry("runtimeObserved", true)
                .containsEntry("runtimeObservationCount", 3L);
        assertThat(edges.get(staticEdge.id()).evidence())
                .extracting(evidence -> evidence.detector())
                .containsExactly("runtime-evidence-ingest");
    }

    private Project project() {
        return new Project(
                "project-runtime",
                "runtime",
                "runtime fixture",
                "/tmp/runtime-fixture",
                List.of("Auto-detect"),
                null,
                "completed",
                100,
                2,
                1,
                List.of("local")
        );
    }

    private GraphNode node(String id, String qualifiedName) {
        return new GraphNode(
                id,
                "method",
                qualifiedName.substring(qualifiedName.lastIndexOf('.') + 1),
                qualifiedName,
                Map.of("declaration", true),
                List.of()
        );
    }

    private AnalysisSnapshot snapshot(
            String projectId,
            GraphNode source,
            GraphNode target,
            GraphEdge edge
    ) {
        return new AnalysisSnapshot(
                "snapshot-runtime",
                projectId,
                AnalysisStatus.COMPLETED,
                Instant.parse("2026-08-01T00:00:00Z"),
                List.of(source, target),
                List.of(edge),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                new Coverage(1, 1, 0, 0, 0, 1, 1, 0, 100),
                List.of(),
                List.of()
        );
    }
}
