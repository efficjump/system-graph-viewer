package io.systemgraph.viewer.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.systemgraph.viewer.config.FlowSemanticProperties;
import io.systemgraph.viewer.domain.AssistantModels.AssistantTaskResult;
import io.systemgraph.viewer.domain.FlowSemanticModels.FlowExplanation;
import io.systemgraph.viewer.domain.FlowSemanticModels.FlowSearchRequest;
import io.systemgraph.viewer.domain.FlowSemanticModels.FlowSearchResponse;
import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.GraphModels.AnalysisStatus;
import io.systemgraph.viewer.domain.GraphModels.Coverage;
import io.systemgraph.viewer.domain.GraphModels.FlowInfo;
import io.systemgraph.viewer.domain.GraphModels.FlowStep;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.repository.ProjectStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FlowSemanticServiceTest {
    @Test
    void searchesGraphFactsWithoutAModel() {
        ProjectStore store = storeWithSnapshot();
        AssistantService assistant = mock(AssistantService.class);
        FlowSemanticService service = service(store, assistant, false);

        FlowSearchResponse response = service.search(
                "project",
                new FlowSearchRequest("quote create", "en")
        );

        assertThat(response.mode()).isEqualTo("STRUCTURAL");
        assertThat(response.results()).isNotEmpty();
        assertThat(response.results().getFirst().flowId()).isEqualTo("flow:quote");
        assertThat(response.results().getFirst().summary()).contains("QuoteService", "sales.QUOTES");
        assertThat(response.features()).singleElement().satisfies(feature -> {
            assertThat(feature.flowIds()).containsExactly("flow:quote");
            assertThat(feature.methods()).extracting(method -> method.name())
                    .contains("QuoteController.createQuote", "QuoteService.createQuote");
        });
    }

    @Test
    void usesTheModelOnlyToExpandAndRerankVerifiedCandidates() {
        ProjectStore store = storeWithRelatedSnapshot();
        AssistantService assistant = mock(AssistantService.class);
        when(assistant.completeTask(anyString(), anyString())).thenReturn(
                completed("{\"intent\":\"견적 생성\",\"terms\":[\"quote\",\"create\"]}"),
                completed("""
                        {"intent":"견적 생성 기능","features":[
                          {"title":"견적 작성","summary":"견적 생성과 미리보기 요청을 함께 확인하는 기능입니다.","reason":"F1과 F2는 같은 견적 업무의 검증된 흐름입니다.","score":0.99,"refs":["F1","F2"]}
                        ],"results":[
                          {"ref":"F1","title":"견적 생성","summary":"견적 요청을 저장합니다.","reason":"견적 생성 경로와 일치합니다.","score":0.98},
                          {"ref":"F2","title":"견적 미리보기","summary":"견적 요청을 저장 전에 확인합니다.","reason":"견적 미리보기 경로와 일치합니다.","score":0.91}
                        ]}
                        """)
        );
        FlowSemanticService service = service(store, assistant, true);

        FlowSearchResponse response = service.search(
                "project",
                new FlowSearchRequest("견적을 생성하는 기능", "ko")
        );

        assertThat(response.mode()).isEqualTo("MODEL_ASSISTED");
        assertThat(response.results()).hasSize(2);
        assertThat(response.results()).anySatisfy(result -> {
            assertThat(result.flowId()).isEqualTo("flow:quote");
            assertThat(result.title()).isEqualTo("견적 생성");
        });
        assertThat(response.features()).singleElement().satisfies(feature -> {
            assertThat(feature.title()).isEqualTo("견적 작성");
            assertThat(feature.primaryFlowId()).isEqualTo("flow:quote");
            assertThat(feature.flowIds()).containsExactly("flow:quote", "flow:quote-preview");
            assertThat(feature.reason())
                    .contains("견적 생성 및 견적 미리보기 흐름은")
                    .doesNotContain("F1", "F2");
            assertThat(feature.methods()).extracting(method -> method.name())
                    .contains("QuoteController.createQuote", "QuoteController.previewQuote");
        });
    }

    @Test
    void rejectsUnknownModelReferencesAndFallsBackToGraphCandidates() {
        ProjectStore store = storeWithSnapshot();
        AssistantService assistant = mock(AssistantService.class);
        when(assistant.completeTask(anyString(), anyString())).thenReturn(
                completed("{\"intent\":\"견적 생성\",\"terms\":[\"quote\"]}"),
                completed("""
                        {"intent":"견적 생성","results":[
                          {"ref":"F999","title":"존재하지 않는 기능","summary":"임의 설명","reason":"임의 근거","score":1}
                        ]}
                        """)
        );
        FlowSemanticService service = service(store, assistant, true);

        FlowSearchResponse response = service.search(
                "project",
                new FlowSearchRequest("견적 생성", "ko")
        );

        assertThat(response.results()).isNotEmpty();
        assertThat(response.results()).allMatch(result -> result.flowId().equals("flow:quote"));
        assertThat(response.results()).noneMatch(result -> result.title().equals("존재하지 않는 기능"));
        assertThat(response.features()).singleElement()
                .satisfies(feature -> assertThat(feature.flowIds()).containsExactly("flow:quote"));
    }

    @Test
    void explainsASelectedFlowWithValidatedStructuredOutput() {
        ProjectStore store = storeWithSnapshot();
        AssistantService assistant = mock(AssistantService.class);
        when(assistant.completeTask(anyString(), anyString())).thenReturn(completed("""
                {"title":"견적 생성","summary":"견적 생성 요청이 서비스와 저장 단계를 거칩니다.",
                 "capabilities":["견적 생성 요청 처리","견적 데이터 저장"]}
                """));
        FlowSemanticService service = service(store, assistant, true);

        FlowExplanation explanation = service.explain("project", "flow:quote", "ko");

        assertThat(explanation.source()).isEqualTo("MODEL_ASSISTED");
        assertThat(explanation.title()).isEqualTo("견적 생성");
        assertThat(explanation.capabilities()).containsExactly("견적 생성 요청 처리", "견적 데이터 저장");
    }

    private FlowSemanticService service(
            ProjectStore store,
            AssistantService assistant,
            boolean modelEnabled
    ) {
        return new FlowSemanticService(
                store,
                new FlowProfileFactory(),
                assistant,
                new FlowSemanticProperties(modelEnabled, 500, 500, 24, 12, 24_000, 128),
                new ObjectMapper()
        );
    }

    private ProjectStore storeWithSnapshot() {
        ProjectStore store = new ProjectStore();
        List<GraphNode> nodes = List.of(
                node("endpoint", "endpoint", "POST /api/quotes", "POST /api/quotes", Map.of("httpMethod", "POST")),
                node("controller", "method", "createQuote", "sample.QuoteController#createQuote()", Map.of(
                        "ownerType", "controller", "ownerFqcn", "sample.QuoteController"
                )),
                node("service", "method", "createQuote", "sample.QuoteService#createQuote()", Map.of(
                        "ownerType", "service", "ownerFqcn", "sample.QuoteService"
                )),
                node("table", "table", "QUOTES", "sales.QUOTES", Map.of())
        );
        List<GraphEdge> edges = List.of(
                edge("endpoint", "controller", "routes-to"),
                edge("controller", "service", "calls"),
                edge("service", "table", "writes")
        );
        FlowInfo flow = new FlowInfo(
                "flow:quote", "POST /api/quotes", "POST /api/quotes",
                nodes.stream().map(node -> new FlowStep(node.id(), node.label(), node.type())).toList(),
                1, List.of(), false
        );
        store.saveSnapshot(new AnalysisSnapshot(
                "snapshot", "project", AnalysisStatus.COMPLETED, Instant.now(),
                nodes, edges, List.of(), List.of(flow), List.of(), List.of(),
                new Coverage(1, 1, 0, 0, 1, 1, 1, 0, 100), List.of(), List.of()
        ));
        return store;
    }

    private ProjectStore storeWithRelatedSnapshot() {
        ProjectStore store = storeWithSnapshot();
        AnalysisSnapshot original = store.findSnapshot("project").orElseThrow();
        List<GraphNode> nodes = new ArrayList<>(original.nodes());
        GraphNode previewEndpoint = node(
                "preview-endpoint",
                "endpoint",
                "POST /api/quotes/preview",
                "POST /api/quotes/preview",
                Map.of("httpMethod", "POST")
        );
        GraphNode previewController = node(
                "preview-controller",
                "method",
                "previewQuote",
                "sample.QuoteController#previewQuote()",
                Map.of("ownerType", "controller", "ownerFqcn", "sample.QuoteController")
        );
        nodes.add(previewEndpoint);
        nodes.add(previewController);
        List<GraphEdge> edges = new ArrayList<>(original.edges());
        edges.add(edge("preview-endpoint", "preview-controller", "routes-to"));
        edges.add(edge("preview-controller", "service", "calls"));
        FlowInfo previewFlow = new FlowInfo(
                "flow:quote-preview",
                "POST /api/quotes/preview",
                "POST /api/quotes/preview",
                List.of(previewEndpoint, previewController, original.nodes().stream()
                                .filter(node -> node.id().equals("service"))
                                .findFirst().orElseThrow())
                        .stream()
                        .map(node -> new FlowStep(node.id(), node.label(), node.type()))
                        .toList(),
                1,
                List.of(),
                false
        );
        List<FlowInfo> flows = new ArrayList<>(original.flows());
        flows.add(previewFlow);
        store.saveSnapshot(new AnalysisSnapshot(
                "related-snapshot",
                "project",
                AnalysisStatus.COMPLETED,
                Instant.now(),
                List.copyOf(nodes),
                List.copyOf(edges),
                original.tables(),
                List.copyOf(flows),
                original.features(),
                original.findings(),
                original.coverage(),
                original.diagnostics(),
                original.analyzerRuns()
        ));
        return store;
    }

    private AssistantTaskResult completed(String content) {
        return new AssistantTaskResult(true, true, "local-model", content, "ok");
    }

    private GraphNode node(
            String id,
            String type,
            String label,
            String qualifiedName,
            Map<String, Object> attributes
    ) {
        return new GraphNode(id, type, label, qualifiedName, attributes, List.of());
    }

    private GraphEdge edge(String source, String target, String type) {
        return new GraphEdge(
                source + ":" + type + ":" + target,
                source, target, type, "static-analysis", 1, List.of(), Map.of()
        );
    }
}
