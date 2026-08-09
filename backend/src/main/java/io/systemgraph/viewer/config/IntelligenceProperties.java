package io.systemgraph.viewer.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Safety and response budgets for graph intelligence projections. */
@ConfigurationProperties(prefix = "system-graph.intelligence")
public record IntelligenceProperties(
        int maxRuntimeRelations,
        int maxLandscapeConnections,
        int maxLineageColumns,
        int maxLineageTraversalNodes,
        int maxLineageDepth,
        int maxReviewNodes,
        int maxReviewTestFiles,
        int maxReviewTestCandidates,
        long maxReviewFileBytes,
        int maxEvidencePerResult
) {
    public IntelligenceProperties {
        maxRuntimeRelations = bounded(maxRuntimeRelations, 500, 1, 50_000);
        maxLandscapeConnections = bounded(maxLandscapeConnections, 1_000, 1, 100_000);
        maxLineageColumns = bounded(maxLineageColumns, 5_000, 1, 100_000);
        maxLineageTraversalNodes = bounded(maxLineageTraversalNodes, 5_000, 10, 250_000);
        maxLineageDepth = bounded(maxLineageDepth, 12, 1, 64);
        maxReviewNodes = bounded(maxReviewNodes, 100, 1, 1_000);
        maxReviewTestFiles = bounded(maxReviewTestFiles, 2_000, 1, 50_000);
        maxReviewTestCandidates = bounded(maxReviewTestCandidates, 100, 1, 5_000);
        maxReviewFileBytes = bounded(maxReviewFileBytes, 262_144L, 1_024L, 16_777_216L);
        maxEvidencePerResult = bounded(maxEvidencePerResult, 12, 1, 1_000);
    }

    public static IntelligenceProperties defaults() {
        return new IntelligenceProperties(500, 1_000, 5_000, 5_000, 12,
                100, 2_000, 100, 262_144, 12);
    }

    private static int bounded(int value, int fallback, int minimum, int maximum) {
        return value < minimum ? fallback : Math.min(value, maximum);
    }

    private static long bounded(long value, long fallback, long minimum, long maximum) {
        return value < minimum ? fallback : Math.min(value, maximum);
    }
}
