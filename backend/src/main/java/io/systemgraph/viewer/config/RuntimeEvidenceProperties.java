package io.systemgraph.viewer.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "system-graph.runtime-evidence")
public record RuntimeEvidenceProperties(
        boolean enabled,
        int maxBatchSize,
        int maxRetainedBatchIds
) {
    public RuntimeEvidenceProperties {
        maxBatchSize = maxBatchSize <= 0 ? 5_000 : Math.min(maxBatchSize, 50_000);
        maxRetainedBatchIds = maxRetainedBatchIds <= 0
                ? 10_000
                : Math.min(maxRetainedBatchIds, 100_000);
    }
}
