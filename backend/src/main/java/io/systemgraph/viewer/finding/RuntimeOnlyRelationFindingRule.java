package io.systemgraph.viewer.finding;

import io.systemgraph.viewer.domain.GraphModels.Finding;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static io.systemgraph.viewer.domain.GraphModels.Derivations.RUNTIME_TRACE;

@Component
public class RuntimeOnlyRelationFindingRule implements FindingRule {
    private static final String ID = "runtime-only-relation";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public List<Finding> evaluate(Context context) {
        List<Finding> findings = new ArrayList<>();
        context.edges().stream()
                .filter(edge -> RUNTIME_TRACE.equals(edge.derivation()))
                .filter(edge -> context.nodeIndex().containsKey(edge.source()))
                .filter(edge -> context.nodeIndex().containsKey(edge.target()))
                .filter(edge -> observationCount(edge)
                        >= context.properties().runtimeOnlyMinimumObservations())
                .sorted(Comparator.comparing(GraphEdge::id))
                .forEach(edge -> findings.add(new Finding(
                        FindingRuleSupport.stableId(
                                ID,
                                edge.source(),
                                edge.target(),
                                edge.type()
                        ),
                        "medium",
                        "runtime-divergence",
                        "Runtime-only " + edge.type() + " relation",
                        "Runtime evidence connects "
                                + FindingRuleSupport.nodeLabel(context, edge.source()) + " to "
                                + FindingRuleSupport.nodeLabel(context, edge.target())
                                + ", but no matching static relation was found.",
                        List.of(edge.source(), edge.target()),
                        FindingRuleSupport.limitedEvidence(
                                edge.evidence(),
                                context.properties().maxEvidencePerFinding()
                        ),
                        "Inspect dynamic dispatch, reflection, generated code, or analyzer coverage "
                                + "and confirm whether the observed dependency is expected."
                )));
        return List.copyOf(findings);
    }

    private long observationCount(GraphEdge edge) {
        Object value = edge.attributes().get("runtimeObservationCount");
        return value instanceof Number number ? Math.max(0, number.longValue()) : 1;
    }
}
