package io.systemgraph.viewer.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

@ConfigurationProperties(prefix = "system-graph.database")
public record DatabaseConnectionProperties(
        List<String> allowedUrlPrefixes,
        List<String> allowedDriverClasses,
        Duration connectTimeout,
        Duration validationTimeout,
        Duration operationTimeout,
        int maxJdbcUrlChars
) {
    private static final List<String> DEFAULT_URL_PREFIXES = List.of("jdbc:mariadb:");
    private static final List<String> DEFAULT_DRIVER_CLASSES = List.of("org.mariadb.jdbc.Driver");

    public DatabaseConnectionProperties {
        allowedUrlPrefixes = normalizePrefixes(allowedUrlPrefixes);
        allowedDriverClasses = normalizeDrivers(allowedDriverClasses);
        connectTimeout = positive(connectTimeout, Duration.ofSeconds(5));
        validationTimeout = positive(validationTimeout, Duration.ofSeconds(3));
        operationTimeout = positive(operationTimeout, Duration.ofSeconds(8));
        if (operationTimeout.compareTo(connectTimeout) < 0) {
            operationTimeout = connectTimeout;
        }
        maxJdbcUrlChars = Math.max(128, Math.min(maxJdbcUrlChars <= 0 ? 2_048 : maxJdbcUrlChars, 8_192));
    }

    private static List<String> normalizePrefixes(List<String> configured) {
        List<String> values = configured == null || configured.isEmpty()
                ? DEFAULT_URL_PREFIXES
                : configured;
        List<String> normalized = values.stream()
                .filter(java.util.Objects::nonNull)
                .map(String::strip)
                .map(value -> value.toLowerCase(Locale.ROOT))
                .filter(value -> value.startsWith("jdbc:")
                        && value.endsWith(":")
                        && value.length() > "jdbc:".length())
                .distinct()
                .toList();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("At least one JDBC URL prefix must be allowed.");
        }
        return normalized;
    }

    private static List<String> normalizeDrivers(List<String> configured) {
        List<String> values = configured == null || configured.isEmpty()
                ? DEFAULT_DRIVER_CLASSES
                : configured;
        List<String> normalized = values.stream()
                .filter(java.util.Objects::nonNull)
                .map(String::strip)
                .filter(value -> !value.isBlank())
                .distinct()
                .toList();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("At least one JDBC driver class must be allowed.");
        }
        return normalized;
    }

    private static Duration positive(Duration value, Duration fallback) {
        return value == null || value.isZero() || value.isNegative() ? fallback : value;
    }
}
