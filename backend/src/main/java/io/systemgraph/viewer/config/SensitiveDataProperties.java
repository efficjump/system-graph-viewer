package io.systemgraph.viewer.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "system-graph.sensitive-data")
public record SensitiveDataProperties(
        List<String> namePatterns,
        List<String> descriptionPatterns
) {
    public SensitiveDataProperties {
        namePatterns = normalized(namePatterns);
        descriptionPatterns = normalized(descriptionPatterns);
    }

    private static List<String> normalized(List<String> values) {
        return values == null ? List.of() : values.stream()
                .filter(java.util.Objects::nonNull)
                .map(String::strip)
                .filter(value -> !value.isBlank())
                .toList();
    }
}
