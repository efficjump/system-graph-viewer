package io.systemgraph.viewer.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

@ConfigurationProperties(prefix = "system-graph.state")
public record StateProperties(
        boolean enabled,
        String directory,
        boolean incrementalEnabled,
        int snapshotRetention,
        long maxStateFileBytes
) {
    public StateProperties {
        directory = directory == null ? "" : directory.strip();
        snapshotRetention = snapshotRetention <= 0 ? 5 : Math.min(snapshotRetention, 50);
        maxStateFileBytes = maxStateFileBytes <= 0 ? 268_435_456L : maxStateFileBytes;
        if (enabled && directory.isBlank()) {
            throw new IllegalArgumentException("A state directory is required when persistence is enabled.");
        }
    }

    public Path directoryPath() {
        return Path.of(directory).toAbsolutePath().normalize();
    }

    public static StateProperties disabled() {
        return new StateProperties(false, "", true, 5, 268_435_456L);
    }
}
