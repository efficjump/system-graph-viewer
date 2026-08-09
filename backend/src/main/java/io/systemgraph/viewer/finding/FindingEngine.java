package io.systemgraph.viewer.finding;

import io.systemgraph.viewer.config.FindingProperties;
import io.systemgraph.viewer.domain.GraphModels.Diagnostic;
import io.systemgraph.viewer.domain.GraphModels.DiagnosticSeverity;
import io.systemgraph.viewer.domain.GraphModels.Finding;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.domain.GraphModels.TableInfo;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class FindingEngine {
    private final List<FindingRule> rules;
    private final FindingProperties properties;

    public FindingEngine(List<FindingRule> rules, FindingProperties properties) {
        this.rules = rules == null
                ? List.of()
                : rules.stream().sorted(Comparator.comparing(FindingRule::id)).toList();
        this.properties = properties == null ? FindingProperties.defaults() : properties;
        Set<String> ids = this.rules.stream().map(FindingRule::id).collect(Collectors.toSet());
        if (ids.size() != this.rules.size()) {
            throw new IllegalStateException("Finding rule ids must be unique.");
        }
    }

    public Result evaluate(
            List<GraphNode> nodes,
            List<GraphEdge> edges,
            List<TableInfo> tables,
            List<Diagnostic> diagnostics
    ) {
        List<GraphNode> safeNodes = nodes == null ? List.of() : List.copyOf(nodes);
        Map<String, GraphNode> nodeIndex = safeNodes.stream().collect(Collectors.toMap(
                GraphNode::id,
                Function.identity(),
                (first, ignored) -> first,
                LinkedHashMap::new
        ));
        FindingRule.Context context = new FindingRule.Context(
                safeNodes,
                edges,
                tables,
                diagnostics,
                nodeIndex,
                properties
        );
        Map<String, Finding> findings = new LinkedHashMap<>();
        List<Diagnostic> engineDiagnostics = new ArrayList<>();
        for (FindingRule rule : rules) {
            try {
                for (Finding finding : rule.evaluate(context)) {
                    if (finding != null && finding.id() != null && !finding.id().isBlank()) {
                        findings.putIfAbsent(finding.id(), finding);
                    }
                }
            } catch (RuntimeException exception) {
                engineDiagnostics.add(new Diagnostic(
                        DiagnosticSeverity.WARNING,
                        "FINDING_RULE_FAILED",
                        "Finding rule " + rule.id() + " could not evaluate the current graph.",
                        "finding-engine/" + rule.id(),
                        null
                ));
            }
        }
        List<Finding> ordered = findings.values().stream()
                .sorted(Comparator
                        .comparingInt((Finding finding) -> severityRank(finding.severity())).reversed()
                        .thenComparing(Finding::id))
                .limit(properties.maxFindings())
                .toList();
        return new Result(ordered, List.copyOf(engineDiagnostics));
    }

    private int severityRank(String severity) {
        if (severity == null) return 0;
        return switch (severity.toLowerCase(java.util.Locale.ROOT)) {
            case "critical" -> 5;
            case "high", "error" -> 4;
            case "medium", "warning" -> 3;
            case "low" -> 2;
            default -> 1;
        };
    }

    public record Result(List<Finding> findings, List<Diagnostic> diagnostics) {
        public Result {
            findings = findings == null ? List.of() : List.copyOf(findings);
            diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
        }
    }
}
