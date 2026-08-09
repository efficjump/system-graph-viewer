package io.systemgraph.viewer.finding;

import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.GraphModels.Finding;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class FanOutFindingRule implements FindingRule {
    private static final String ID = "excessive-fan-out";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public List<Finding> evaluate(Context context) {
        Set<String> excludedTypes = Set.copyOf(context.properties().fanOutExcludedEdgeTypes());
        Map<String, LinkedHashSet<String>> targetsBySource = new LinkedHashMap<>();
        Map<String, List<GraphEdge>> edgesBySource = new LinkedHashMap<>();
        for (GraphEdge edge : context.edges().stream().sorted(Comparator.comparing(GraphEdge::id)).toList()) {
            if (excludedTypes.contains(edge.type())
                    || !context.nodeIndex().containsKey(edge.source())
                    || !context.nodeIndex().containsKey(edge.target())) {
                continue;
            }
            targetsBySource.computeIfAbsent(edge.source(), ignored -> new LinkedHashSet<>())
                    .add(edge.target());
            edgesBySource.computeIfAbsent(edge.source(), ignored -> new ArrayList<>()).add(edge);
        }
        if (targetsBySource.isEmpty()) {
            return List.of();
        }

        List<Integer> degrees = targetsBySource.values().stream()
                .map(Set::size)
                .sorted()
                .toList();
        double mean = degrees.stream().mapToInt(Integer::intValue).average().orElse(0);
        double variance = degrees.stream()
                .mapToDouble(value -> Math.pow(value - mean, 2))
                .average()
                .orElse(0);
        double standardDeviation = Math.sqrt(variance);
        int percentileIndex = Math.max(
                0,
                Math.min(
                        degrees.size() - 1,
                        (int) Math.ceil(context.properties().fanOutPercentile() * degrees.size()) - 1
                )
        );
        int percentileThreshold = degrees.get(percentileIndex);
        int distributionThreshold = (int) Math.ceil(
                mean + context.properties().fanOutStandardDeviations() * standardDeviation
        );
        int threshold = Math.max(
                context.properties().fanOutMinimum(),
                Math.min(percentileThreshold, distributionThreshold)
        );

        List<Finding> findings = new ArrayList<>();
        targetsBySource.entrySet().stream()
                .filter(entry -> entry.getValue().size() >= threshold)
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> {
                    String sourceId = entry.getKey();
                    int degree = entry.getValue().size();
                    List<Evidence> evidence = edgesBySource.getOrDefault(sourceId, List.of()).stream()
                            .flatMap(edge -> edge.evidence().stream())
                            .toList();
                    findings.add(new Finding(
                            FindingRuleSupport.stableId(ID, sourceId),
                            "medium",
                            "maintainability",
                            "High fan-out from " + FindingRuleSupport.nodeLabel(context, sourceId),
                            "This component has " + degree + " distinct outgoing dependencies; "
                                    + "the current graph distribution marks " + threshold
                                    + " or more as excessive.",
                            List.of(sourceId),
                            FindingRuleSupport.limitedEvidence(
                                    evidence,
                                    context.properties().maxEvidencePerFinding()
                            ),
                            "Review whether the component combines unrelated responsibilities or can "
                                    + "depend on a narrower abstraction."
                    ));
                });
        return List.copyOf(findings);
    }
}
