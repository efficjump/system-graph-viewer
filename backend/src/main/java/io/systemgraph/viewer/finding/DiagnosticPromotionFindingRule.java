package io.systemgraph.viewer.finding;

import io.systemgraph.viewer.domain.GraphModels.Diagnostic;
import io.systemgraph.viewer.domain.GraphModels.DiagnosticSeverity;
import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.GraphModels.Finding;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

@Component
public class DiagnosticPromotionFindingRule implements FindingRule {
    private static final String ID = "diagnostic-promotion";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public List<Finding> evaluate(Context context) {
        DiagnosticSeverity minimum = DiagnosticSeverity.valueOf(
                context.properties().diagnosticMinimumSeverity()
        );
        List<Finding> findings = new ArrayList<>();
        for (Diagnostic diagnostic : context.diagnostics()) {
            if (diagnostic.severity().ordinal() < minimum.ordinal()) {
                continue;
            }
            Evidence evidence = diagnostic.evidence();
            String evidenceIdentity = evidence == null
                    ? diagnostic.message()
                    : String.join(
                            ":",
                            evidence.relativePath(),
                            Objects.toString(evidence.startLine(), ""),
                            Objects.toString(evidence.endLine(), "")
                    );
            List<String> affectedNodeIds = affectedNodes(context, evidence);
            String analyzer = diagnostic.analyzerId() == null || diagnostic.analyzerId().isBlank()
                    ? "the reporting analyzer"
                    : diagnostic.analyzerId();
            findings.add(new Finding(
                    FindingRuleSupport.stableId(
                            ID,
                            diagnostic.code(),
                            diagnostic.analyzerId(),
                            evidenceIdentity
                    ),
                    diagnostic.severity() == DiagnosticSeverity.ERROR ? "high" : "medium",
                    "analysis-diagnostic",
                    humanize(diagnostic.code()),
                    diagnostic.message(),
                    affectedNodeIds,
                    evidence == null ? List.of() : List.of(evidence),
                    "Review the cited source and resolve or explicitly accept the "
                            + diagnostic.code() + " condition reported by " + analyzer + "."
            ));
        }
        return List.copyOf(findings);
    }

    private List<String> affectedNodes(Context context, Evidence diagnosticEvidence) {
        if (diagnosticEvidence == null || diagnosticEvidence.relativePath().isBlank()) {
            return List.of();
        }
        return context.nodes().stream()
                .filter(node -> node.evidence().stream().anyMatch(nodeEvidence ->
                        sameLocation(diagnosticEvidence, nodeEvidence)))
                .map(GraphNode::id)
                .sorted()
                .toList();
    }

    private boolean sameLocation(Evidence diagnostic, Evidence candidate) {
        if (!diagnostic.relativePath().equals(candidate.relativePath())) {
            return false;
        }
        if (diagnostic.startLine() == null || candidate.startLine() == null) {
            return true;
        }
        int diagnosticEnd = diagnostic.endLine() == null
                ? diagnostic.startLine()
                : diagnostic.endLine();
        int candidateEnd = candidate.endLine() == null
                ? candidate.startLine()
                : candidate.endLine();
        return diagnostic.startLine() <= candidateEnd && candidate.startLine() <= diagnosticEnd;
    }

    private String humanize(String value) {
        String[] parts = Objects.toString(value, "Analysis finding")
                .toLowerCase(Locale.ROOT)
                .replace('_', ' ')
                .split("\\s+");
        StringBuilder result = new StringBuilder();
        for (String part : parts) {
            if (part.isBlank()) continue;
            if (!result.isEmpty()) result.append(' ');
            result.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return result.isEmpty() ? "Analysis finding" : result.toString();
    }
}
