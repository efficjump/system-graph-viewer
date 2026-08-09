package io.systemgraph.viewer.finding;

import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.GraphModels.Finding;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class CircularDependencyFindingRule implements FindingRule {
    private static final String ID = "circular-dependency";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public List<Finding> evaluate(Context context) {
        Set<String> allowedTypes = Set.copyOf(context.properties().cycleEdgeTypes());
        Map<String, List<String>> adjacency = new LinkedHashMap<>();
        Map<String, List<String>> reverse = new LinkedHashMap<>();
        List<GraphEdge> relevantEdges = context.edges().stream()
                .filter(edge -> allowedTypes.contains(edge.type()))
                .filter(edge -> context.nodeIndex().containsKey(edge.source()))
                .filter(edge -> context.nodeIndex().containsKey(edge.target()))
                .sorted(Comparator.comparing(GraphEdge::id))
                .toList();
        for (GraphEdge edge : relevantEdges) {
            adjacency.computeIfAbsent(edge.source(), ignored -> new ArrayList<>()).add(edge.target());
            adjacency.computeIfAbsent(edge.target(), ignored -> new ArrayList<>());
            reverse.computeIfAbsent(edge.target(), ignored -> new ArrayList<>()).add(edge.source());
            reverse.computeIfAbsent(edge.source(), ignored -> new ArrayList<>());
        }
        adjacency.values().forEach(values -> values.sort(String::compareTo));
        reverse.values().forEach(values -> values.sort(String::compareTo));

        List<String> finishOrder = finishingOrder(adjacency);
        Set<String> assigned = new HashSet<>();
        List<Finding> findings = new ArrayList<>();
        for (int index = finishOrder.size() - 1; index >= 0; index--) {
            String root = finishOrder.get(index);
            if (!assigned.add(root)) continue;
            List<String> component = collectComponent(root, reverse, assigned);
            component.sort(String::compareTo);
            boolean selfLoop = component.size() == 1 && relevantEdges.stream().anyMatch(edge ->
                    edge.source().equals(component.getFirst())
                            && edge.target().equals(component.getFirst()));
            if (component.size() < context.properties().cycleMinimumNodes()
                    || (component.size() == 1 && !selfLoop)) {
                continue;
            }
            Set<String> componentIds = Set.copyOf(component);
            List<GraphEdge> internalEdges = relevantEdges.stream()
                    .filter(edge -> componentIds.contains(edge.source()))
                    .filter(edge -> componentIds.contains(edge.target()))
                    .toList();
            List<Evidence> evidence = internalEdges.stream()
                    .flatMap(edge -> edge.evidence().stream())
                    .toList();
            String labels = component.stream()
                    .limit(context.properties().maxEvidencePerFinding())
                    .map(nodeId -> FindingRuleSupport.nodeLabel(context, nodeId))
                    .collect(java.util.stream.Collectors.joining(", "));
            findings.add(new Finding(
                    FindingRuleSupport.stableId(ID, component.toArray(String[]::new)),
                    "high",
                    "architecture",
                    "Circular dependency across " + component.size() + " components",
                    "The configured dependency relations form one strongly connected component: "
                            + labels + ".",
                    component,
                    FindingRuleSupport.limitedEvidence(
                            evidence,
                            context.properties().maxEvidencePerFinding()
                    ),
                    "Introduce a directional boundary or invert one dependency so the component "
                            + "has an acyclic ownership direction."
            ));
        }
        return List.copyOf(findings);
    }

    private List<String> finishingOrder(Map<String, List<String>> adjacency) {
        List<String> order = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        List<String> nodes = adjacency.keySet().stream().sorted().toList();
        for (String root : nodes) {
            if (!visited.add(root)) continue;
            Deque<Frame> stack = new ArrayDeque<>();
            stack.push(new Frame(root, 0));
            while (!stack.isEmpty()) {
                Frame frame = stack.pop();
                List<String> targets = adjacency.getOrDefault(frame.node(), List.of());
                if (frame.nextIndex() < targets.size()) {
                    stack.push(new Frame(frame.node(), frame.nextIndex() + 1));
                    String target = targets.get(frame.nextIndex());
                    if (visited.add(target)) {
                        stack.push(new Frame(target, 0));
                    }
                } else {
                    order.add(frame.node());
                }
            }
        }
        return order;
    }

    private List<String> collectComponent(
            String root,
            Map<String, List<String>> reverse,
            Set<String> assigned
    ) {
        List<String> component = new ArrayList<>();
        Deque<String> stack = new ArrayDeque<>();
        stack.push(root);
        while (!stack.isEmpty()) {
            String node = stack.pop();
            component.add(node);
            for (String source : reverse.getOrDefault(node, List.of())) {
                if (assigned.add(source)) {
                    stack.push(source);
                }
            }
        }
        return component;
    }

    private record Frame(String node, int nextIndex) {
    }
}
