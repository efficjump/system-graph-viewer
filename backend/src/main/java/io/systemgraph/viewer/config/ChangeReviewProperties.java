package io.systemgraph.viewer.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "system-graph.change-review")
public record ChangeReviewProperties(
        int maxAffectedNodes,
        int maxAffectedDepth,
        int maxEvidencePerSide,
        int maxSummaryCollectionItems,
        int maxSummaryObjectFields,
        int maxSummaryDepth,
        int maxSummaryTextChars
) {
    public ChangeReviewProperties {
        maxAffectedNodes = bounded(maxAffectedNodes, 256, 1, 10_000);
        maxAffectedDepth = bounded(maxAffectedDepth, 3, 1, 32);
        maxEvidencePerSide = bounded(maxEvidencePerSide, 24, 1, 1_000);
        maxSummaryCollectionItems = bounded(maxSummaryCollectionItems, 12, 1, 1_000);
        maxSummaryObjectFields = bounded(maxSummaryObjectFields, 24, 1, 2_000);
        maxSummaryDepth = bounded(maxSummaryDepth, 4, 1, 32);
        maxSummaryTextChars = bounded(maxSummaryTextChars, 1_000, 4, 100_000);
    }

    public static ChangeReviewProperties defaults() {
        return new ChangeReviewProperties(256, 3, 24, 12, 24, 4, 1_000);
    }

    private static int bounded(int value, int fallback, int minimum, int maximum) {
        return value < minimum ? fallback : Math.min(value, maximum);
    }
}
