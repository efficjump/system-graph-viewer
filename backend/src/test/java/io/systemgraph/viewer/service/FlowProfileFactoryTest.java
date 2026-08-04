package io.systemgraph.viewer.service;

import io.systemgraph.viewer.domain.GraphModels.FlowInfo;
import io.systemgraph.viewer.domain.GraphModels.FlowStep;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.service.FlowProfileFactory.FlowProfile;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class FlowProfileFactoryTest {
    private final FlowProfileFactory factory = new FlowProfileFactory();

    @Test
    void describesAFlowFromItsHandlerServicesSqlAndTables() {
        List<GraphNode> nodes = List.of(
                node("endpoint", "endpoint", "POST /api/quotes", "POST /api/quotes", Map.of(
                        "httpMethod", "POST"
                )),
                node("controller", "method", "createQuote", "sample.QuoteController#createQuote()", Map.of(
                        "ownerType", "controller", "ownerFqcn", "sample.QuoteController", "module", "quote-api"
                )),
                node("service", "method", "createQuote", "sample.QuoteService#createQuote()", Map.of(
                        "ownerType", "service", "ownerFqcn", "sample.QuoteService"
                )),
                node("mapper", "method", "insert", "sample.QuoteMapper#insert()", Map.of(
                        "ownerType", "mapper", "ownerFqcn", "sample.QuoteMapper"
                )),
                node("sql", "sql-statement", "insert", "sample.QuoteMapper#insert", Map.of(
                        "command", "INSERT"
                )),
                node("table", "table", "QUOTES", "sales.QUOTES", Map.of())
        );
        List<GraphEdge> edges = List.of(
                edge("endpoint", "controller", "routes-to"),
                edge("controller", "service", "calls"),
                edge("service", "mapper", "calls"),
                edge("mapper", "sql", "executes"),
                edge("sql", "table", "writes")
        );
        FlowInfo flow = new FlowInfo(
                "flow:quote",
                "POST /api/quotes",
                "POST /api/quotes",
                nodes.stream().map(node -> new FlowStep(node.id(), node.label(), node.type())).toList(),
                0.96,
                List.of(),
                false
        );

        FlowProfile profile = factory.create(flow, nodes, edges);

        assertThat(profile.title()).isEqualTo("Quote · Create Quote");
        assertThat(profile.handler()).isEqualTo("QuoteController.createQuote");
        assertThat(profile.services()).containsExactly("QuoteService");
        assertThat(profile.persistence()).containsExactly("QuoteMapper");
        assertThat(profile.resources()).containsExactly("sales.QUOTES");
        assertThat(profile.operations()).contains("POST", "INSERT");
        assertThat(profile.summary())
                .contains("QuoteController.createQuote", "QuoteService", "sales.QUOTES", "INSERT");
        assertThat(profile.steps()).extracting(FlowProfileFactory.StepProfile::depth)
                .containsExactly(0, 1, 2, 3, 4, 5);
        assertThat(profile.steps().getLast().relation()).isEqualTo("WRITES");
        assertThat(profile.steps().getLast().detail()).contains("변경");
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
                source,
                target,
                type,
                "static-analysis",
                1,
                List.of(),
                Map.of()
        );
    }
}
