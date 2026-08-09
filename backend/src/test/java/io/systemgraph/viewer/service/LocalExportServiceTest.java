package io.systemgraph.viewer.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.systemgraph.viewer.config.StateProperties;
import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.GraphModels.AnalysisStatus;
import io.systemgraph.viewer.domain.GraphModels.Coverage;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.repository.ProjectStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class LocalExportServiceTest {
    private LocalExportService service;

    @BeforeEach
    void setUp() {
        ProjectStore store = new ProjectStore();
        store.save(new Project(
                "project", "Orders & Billing", "description", "/tmp/project",
                List.of(), null, "completed", 100, 2, 1, List.of()
        ), null);
        GraphNode source = new GraphNode("source", "service", "A < B", "sample.Source", Map.of(), List.of());
        GraphNode target = new GraphNode("target", "table", "orders", "sales.orders", Map.of(), List.of());
        GraphEdge edge = new GraphEdge(
                "edge", source.id(), target.id(), "reads", "static-analysis", 0.9, List.of(), Map.of()
        );
        store.saveSnapshot(new AnalysisSnapshot(
                "snapshot", "project", AnalysisStatus.COMPLETED, Instant.parse("2026-08-09T10:00:00Z"),
                List.of(source, target), List.of(edge), List.of(), List.of(), List.of(), List.of(),
                new Coverage(1, 1, 0, 0, 0, 1, 1, 0, 100), List.of(), List.of(), Map.of()
        ));
        service = new LocalExportService(store, new ObjectMapper().findAndRegisterModules(), StateProperties.disabled());
    }

    @Test
    void exportsCompleteJsonSnapshotLocally() {
        LocalExportService.ExportArtifact artifact = service.export("project", "json");

        assertThat(artifact.filename()).endsWith(".json");
        assertThat(artifact.mediaType()).isEqualTo("application/json");
        assertThat(new String(artifact.content(), StandardCharsets.UTF_8))
                .contains("\"nodes\"")
                .contains("\"edges\"");
    }

    @Test
    void escapesGraphmlAndCreatesMarkdownReport() {
        String graphml = new String(service.export("project", "graphml").content(), StandardCharsets.UTF_8);
        String markdown = new String(service.export("project", "markdown").content(), StandardCharsets.UTF_8);

        assertThat(graphml).contains("A &lt; B").contains("<edge id=\"edge\"");
        assertThat(markdown).contains("# Orders & Billing 시스템 분석 보고서")
                .contains("구성 요소: 2");
    }
}
