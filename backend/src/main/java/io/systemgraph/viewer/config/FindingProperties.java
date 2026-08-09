package io.systemgraph.viewer.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;
import java.util.Locale;

@ConfigurationProperties(prefix = "system-graph.findings")
public record FindingProperties(
        int maxFindings,
        int maxEvidencePerFinding,
        String diagnosticMinimumSeverity,
        int cycleMinimumNodes,
        List<String> cycleEdgeTypes,
        int fanOutMinimum,
        double fanOutPercentile,
        double fanOutStandardDeviations,
        List<String> fanOutExcludedEdgeTypes,
        double missingForeignKeyMinimumConfidence,
        int runtimeOnlyMinimumObservations,
        int maxReviewNoteChars,
        int maxStoredReviews
) {
    private static final List<String> DEFAULT_CYCLE_EDGE_TYPES = List.of(
            "calls", "calls-api", "depends-on", "executes"
    );
    private static final List<String> DEFAULT_FAN_OUT_EXCLUDED_EDGE_TYPES = List.of(
            "declares", "contains", "foreign-key", "sql-join"
    );

    public FindingProperties {
        maxFindings = bounded(maxFindings, 500, 5_000);
        maxEvidencePerFinding = bounded(maxEvidencePerFinding, 8, 100);
        diagnosticMinimumSeverity = normalizeSeverity(diagnosticMinimumSeverity);
        cycleMinimumNodes = bounded(cycleMinimumNodes, 2, 100);
        cycleEdgeTypes = normalizeTypes(cycleEdgeTypes, DEFAULT_CYCLE_EDGE_TYPES);
        fanOutMinimum = bounded(fanOutMinimum, 8, 10_000);
        fanOutPercentile = boundedRatio(fanOutPercentile, 0.95);
        fanOutStandardDeviations = boundedDouble(fanOutStandardDeviations, 2.0, 0.0, 10.0);
        fanOutExcludedEdgeTypes = normalizeTypes(
                fanOutExcludedEdgeTypes,
                DEFAULT_FAN_OUT_EXCLUDED_EDGE_TYPES
        );
        missingForeignKeyMinimumConfidence = boundedRatio(
                missingForeignKeyMinimumConfidence,
                0.65
        );
        runtimeOnlyMinimumObservations = bounded(
                runtimeOnlyMinimumObservations,
                1,
                1_000_000_000
        );
        maxReviewNoteChars = bounded(maxReviewNoteChars, 2_000, 20_000);
        maxStoredReviews = bounded(maxStoredReviews, 10_000, 100_000);
    }

    public static FindingProperties defaults() {
        return new FindingProperties(
                500,
                8,
                "WARNING",
                2,
                List.of(),
                8,
                0.95,
                2.0,
                List.of(),
                0.65,
                1,
                2_000,
                10_000
        );
    }

    private static int bounded(int value, int fallback, int maximum) {
        return Math.min(value <= 0 ? fallback : value, maximum);
    }

    private static double boundedRatio(double value, double fallback) {
        return value <= 0 || value > 1 ? fallback : value;
    }

    private static double boundedDouble(double value, double fallback, double minimum, double maximum) {
        return Double.isFinite(value) && value >= minimum && value <= maximum ? value : fallback;
    }

    private static String normalizeSeverity(String value) {
        String normalized = value == null ? "" : value.strip().toUpperCase(Locale.ROOT);
        return List.of("INFO", "WARNING", "ERROR").contains(normalized) ? normalized : "WARNING";
    }

    private static List<String> normalizeTypes(List<String> configured, List<String> defaults) {
        List<String> values = configured == null || configured.isEmpty() ? defaults : configured;
        return values.stream()
                .filter(java.util.Objects::nonNull)
                .map(String::strip)
                .map(value -> value.toLowerCase(Locale.ROOT).replace('_', '-'))
                .filter(value -> !value.isBlank())
                .distinct()
                .toList();
    }
}
