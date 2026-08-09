package io.systemgraph.viewer.finding;

import io.systemgraph.viewer.config.FindingProperties;
import io.systemgraph.viewer.domain.GraphModels.Diagnostic;
import io.systemgraph.viewer.domain.GraphModels.DiagnosticSeverity;
import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.GraphModels.Finding;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class FindingEngineTest {
    private final FindingEngine engine = new FindingEngine(
            List.of(
                    new DiagnosticPromotionFindingRule(),
                    new CircularDependencyFindingRule(),
                    new FanOutFindingRule(),
                    new MissingForeignKeyFindingRule(),
                    new RuntimeOnlyRelationFindingRule()
            ),
            properties(2, 2)
    );

    @Test
    void derivesAllConfiguredPoliciesWithStableIdsAndAffectedNodes() {
        Evidence evidence = new Evidence("src/Service.java", 10, 10, "call()");
        List<GraphNode> nodes = List.of(
                node("service:a", "service", "A", evidence),
                node("service:b", "service", "B", evidence),
                node("service:c", "service", "C", evidence),
                node("table:orders", "table", "orders", evidence),
                node("table:customers", "table", "customers", evidence)
        );
        List<GraphEdge> edges = List.of(
                edge("a-b", "service:a", "service:b", "calls", "static-analysis", evidence),
                edge("b-a", "service:b", "service:a", "calls", "static-analysis", evidence),
                edge("a-c", "service:a", "service:c", "calls", "static-analysis", evidence),
                edge("join", "table:orders", "table:customers", "sql-join", "sql-join-inference", evidence),
                new GraphEdge(
                        "runtime", "service:c", "table:orders", "reads", "runtime-trace", 1,
                        List.of(evidence), Map.of("runtimeObservationCount", 2)
                )
        );
        List<Diagnostic> diagnostics = List.of(new Diagnostic(
                DiagnosticSeverity.WARNING,
                "PARTIAL_PARSE",
                "A source construct could not be resolved.",
                "test-analyzer",
                evidence
        ));

        FindingEngine.Result first = engine.evaluate(nodes, edges, List.of(), diagnostics);
        FindingEngine.Result second = engine.evaluate(nodes, edges, List.of(), diagnostics);

        assertThat(first.diagnostics()).isEmpty();
        assertThat(first.findings())
                .extracting(Finding::category)
                .contains(
                        "analysis-diagnostic",
                        "architecture",
                        "maintainability",
                        "data-integrity",
                        "runtime-divergence"
                );
        assertThat(first.findings()).allSatisfy(finding -> {
            assertThat(finding.id()).startsWith("finding:");
            assertThat(finding.recommendation()).isNotBlank();
        });
        assertThat(first.findings()).extracting(Finding::id)
                .containsExactlyElementsOf(second.findings().stream().map(Finding::id).toList());
        assertThat(first.findings().stream()
                .filter(finding -> finding.category().equals("architecture"))
                .findFirst().orElseThrow().affectedNodeIds())
                .containsExactly("service:a", "service:b");
    }

    @Test
    void declaredForeignKeyAndRuntimeThresholdSuppressCorrespondingFindings() {
        Evidence evidence = new Evidence("schema.sql", 1, 1, "foreign key");
        List<GraphNode> nodes = List.of(
                node("table:orders", "table", "orders", evidence),
                node("table:customers", "table", "customers", evidence)
        );
        List<GraphEdge> edges = List.of(
                edge("join", "table:orders", "table:customers", "sql-join", "sql-join-inference", evidence),
                edge("fk", "table:orders", "table:customers", "foreign-key", "schema-ddl", evidence),
                new GraphEdge(
                        "runtime", "table:orders", "table:customers", "reads", "runtime-trace", 1,
                        List.of(evidence), Map.of("runtimeObservationCount", 1)
                )
        );

        FindingEngine.Result result = engine.evaluate(nodes, edges, List.of(), List.of());

        assertThat(result.findings()).extracting(Finding::category)
                .doesNotContain("data-integrity", "runtime-divergence");
    }

    private FindingProperties properties(int fanOutMinimum, int runtimeMinimum) {
        return new FindingProperties(
                500, 8, "WARNING", 2, List.of(), fanOutMinimum, 0.95, 2.0,
                List.of(), 0.65, runtimeMinimum, 2_000, 10_000
        );
    }

    private GraphNode node(String id, String type, String label, Evidence evidence) {
        return new GraphNode(id, type, label, label, Map.of(), List.of(evidence));
    }

    private GraphEdge edge(
            String id,
            String source,
            String target,
            String type,
            String derivation,
            Evidence evidence
    ) {
        return new GraphEdge(id, source, target, type, derivation, 1, List.of(evidence), Map.of());
    }
}
