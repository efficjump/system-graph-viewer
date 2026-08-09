package io.systemgraph.viewer.finding;

import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

final class FindingRuleSupport {
    private FindingRuleSupport() {
    }

    static String stableId(String ruleId, String... identityParts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(ruleId.getBytes(StandardCharsets.UTF_8));
            for (String part : identityParts) {
                digest.update((byte) 0);
                digest.update(Objects.toString(part, "").getBytes(StandardCharsets.UTF_8));
            }
            String fingerprint = HexFormat.of().formatHex(digest.digest()).substring(0, 24);
            return "finding:" + ruleId + ":" + fingerprint;
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
    }

    static List<Evidence> limitedEvidence(List<Evidence> evidence, int maximum) {
        return evidence.stream()
                .filter(Objects::nonNull)
                .distinct()
                .sorted(Comparator
                        .comparing(Evidence::relativePath)
                        .thenComparing(item -> item.startLine() == null ? 0 : item.startLine())
                        .thenComparing(item -> Objects.toString(item.detector(), "")))
                .limit(maximum)
                .toList();
    }

    static String nodeLabel(FindingRule.Context context, String nodeId) {
        GraphNode node = context.nodeIndex().get(nodeId);
        if (node == null) {
            return nodeId;
        }
        if (node.qualifiedName() != null && !node.qualifiedName().isBlank()) {
            return node.qualifiedName();
        }
        return node.label();
    }

    record NodePair(String first, String second) implements Comparable<NodePair> {
        static NodePair of(String left, String right) {
            return left.compareTo(right) <= 0
                    ? new NodePair(left, right)
                    : new NodePair(right, left);
        }

        @Override
        public int compareTo(NodePair other) {
            int firstComparison = first.compareTo(other.first);
            return firstComparison != 0 ? firstComparison : second.compareTo(other.second);
        }
    }
}
