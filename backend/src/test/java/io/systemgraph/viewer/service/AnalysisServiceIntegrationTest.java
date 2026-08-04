package io.systemgraph.viewer.service;

import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.GraphModels.FlowInfo;
import io.systemgraph.viewer.domain.GraphModels.FlowStep;
import io.systemgraph.viewer.domain.ProjectModels.CreateProjectRequest;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.repository.ProjectStore;
import io.systemgraph.viewer.web.ProjectController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.SQL_JOIN;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.CALLS_API;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.FOREIGN_KEY;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.COLUMN;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.CLIENT_REQUEST;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.ENDPOINT;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.TABLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class AnalysisServiceIntegrationTest {
    private static final Path FIXTURE = fixture();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("system-graph.analysis.allowed-roots", () -> FIXTURE.getParent().toString());
        registry.add("system-graph.analysis.bootstrap-source", () -> "");
        registry.add("system-graph.state.enabled", () -> "false");
    }

    @Autowired
    private ProjectService projectService;

    @Autowired
    private AnalysisService analysisService;

    @Autowired
    private ProjectController projectController;

    @Autowired
    private ProjectStore store;

    @Test
    void buildsAnEvidenceBackedEndpointToTableSnapshot() {
        Project project = projectService.create(new CreateProjectRequest(
                "fixture",
                "integration fixture",
                FIXTURE.toString(),
                List.of("Auto-detect"),
                null,
                null,
                null,
                null,
                null,
                null,
                null
        ));

        AnalysisSnapshot snapshot = analysisService.analyzeNow(project.id());

        assertThat(snapshot.nodes()).anyMatch(node -> ENDPOINT.equals(node.type()));
        assertThat(snapshot.nodes()).anyMatch(node -> TABLE.equals(node.type()) && "orders".equals(node.label()));
        assertThat(snapshot.nodes()).anyMatch(node -> COLUMN.equals(node.type())
                && node.qualifiedName().equalsIgnoreCase("orders.customer_id"));
        assertThat(snapshot.edges()).anyMatch(edge -> SQL_JOIN.equals(edge.type()));
        assertThat(snapshot.edges()).anyMatch(edge -> FOREIGN_KEY.equals(edge.type()));
        assertThat(snapshot.nodes()).anyMatch(node -> CLIENT_REQUEST.equals(node.type())
                && "loadOrder".equals(node.label()));
        assertThat(snapshot.edges()).anyMatch(edge -> CALLS_API.equals(edge.type())
                && snapshot.nodes().stream().anyMatch(node -> node.id().equals(edge.source())
                && CLIENT_REQUEST.equals(node.type()))
                && snapshot.nodes().stream().anyMatch(node -> node.id().equals(edge.target())
                && ENDPOINT.equals(node.type())));
        FlowInfo listOrders = snapshot.flows().stream()
                .filter(flow -> flow.trigger().equals("GET /api/orders"))
                .findFirst()
                .orElseThrow();
        assertThat(listOrders.steps())
                .extracting(FlowStep::type)
                .doesNotContain(COLUMN);
        assertThat(listOrders.steps().stream()
                .filter(step -> TABLE.equals(step.type()))
                .map(FlowStep::label))
                .containsExactly("orders");
        assertThat(snapshot.flows())
                .allSatisfy(flow -> assertThat(flow.steps())
                        .extracting(FlowStep::type)
                        .doesNotContain(COLUMN));
        assertThat(snapshot.flows().stream()
                .filter(flow -> flow.trigger().equals("GET /api/orders/{orderId}"))
                .findFirst().orElseThrow().steps())
                .extracting(FlowStep::type)
                .startsWith(CLIENT_REQUEST, ENDPOINT);
        assertThat(snapshot.coverage().filesDiscovered()).isEqualTo(11);
        assertThat(snapshot.coverage().filesAnalyzed()).isEqualTo(11);
        assertThat(snapshot.coverage().percentage()).isEqualTo(100);
        assertThat(snapshot.coverage().analyzersSucceeded()).isGreaterThanOrEqualTo(4);
        assertThat(snapshot.diagnostics())
                .noneMatch(item -> "ANALYZER_FAILED".equals(item.code()));
    }

    @Test
    void runsOnlyAnalyzersSelectedByStablePluginId() {
        Project project = projectService.create(new CreateProjectRequest(
                "spring-only",
                "plugin selection fixture",
                FIXTURE.toString(),
                List.of("spring-java-source"),
                null,
                null,
                null,
                null,
                null,
                null,
                null
        ));

        AnalysisSnapshot snapshot = analysisService.analyzeNow(project.id());

        assertThat(snapshot.analyzerRuns())
                .extracting(run -> run.analyzerId())
                .containsExactly("spring-java-source");
        assertThat(snapshot.nodes()).anyMatch(node -> ENDPOINT.equals(node.type()));
        assertThat(snapshot.nodes()).noneMatch(node -> TABLE.equals(node.type()));
    }

    @Test
    void createFollowedByImmediateSnapshotNeverStartsASecondAnalysisRun() {
        Project project = projectController.create(new CreateProjectRequest(
                "single-flight",
                "create and immediate snapshot fixture",
                FIXTURE.toString(),
                List.of("Auto-detect"),
                null,
                null,
                null,
                null,
                null,
                null,
                null
        ));

        try {
            projectController.snapshot(project.id());
        } catch (IllegalStateException ignored) {
            // A not-yet-ready snapshot is reported immediately instead of blocking the HTTP request.
        }

        assertThat(store.findRunsForProject(project.id())).hasSize(1);
    }

    @Test
    void reusesUnchangedAnalyzerContributionsOnRefresh() {
        Project project = projectService.create(new CreateProjectRequest(
                "incremental",
                "incremental analysis fixture",
                FIXTURE.toString(),
                List.of("Auto-detect"),
                null,
                null,
                null,
                null,
                null,
                null,
                null
        ));

        AnalysisSnapshot first = analysisService.analyzeNow(project.id());
        AnalysisSnapshot second = analysisService.refreshNow(project.id());

        assertThat(first.id()).isNotEqualTo(second.id());
        assertThat(second.nodes()).hasSameSizeAs(first.nodes());
        assertThat(second.edges()).hasSameSizeAs(first.edges());
        assertThat(second.analyzerRuns())
                .isNotEmpty()
                .filteredOn(run -> run.detected())
                .allMatch(run -> "reused".equals(run.status()));
        assertThat(second.analyzerRuns())
                .filteredOn(run -> !run.detected())
                .allMatch(run -> "skipped".equals(run.status()));
        assertThat(store.findRunsForProject(project.id()).getFirst().message())
                .contains("0 source file(s) changed")
                .contains("detected source analyzer result(s) reused");
    }

    @Test
    void deletingAProjectRemovesItsRegistrationSnapshotAndRuns() {
        Project project = projectService.create(new CreateProjectRequest(
                "deletable",
                "project deletion fixture",
                FIXTURE.toString(),
                List.of("spring-java-source"),
                null,
                null,
                null,
                null,
                null,
                null,
                null
        ));
        AnalysisSnapshot snapshot = analysisService.analyzeNow(project.id());

        projectController.delete(project.id());
        store.save(project, null);
        store.saveSnapshot(snapshot);

        assertThat(store.findProject(project.id())).isEmpty();
        assertThat(store.findSnapshot(project.id())).isEmpty();
        assertThat(store.findRunsForProject(project.id())).isEmpty();
    }

    private static Path fixture() {
        try {
            return Path.of("../samples/order-service").toRealPath();
        } catch (IOException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }
}
