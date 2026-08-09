package io.systemgraph.viewer.service;

import io.systemgraph.viewer.config.DatabaseConnectionProperties;
import io.systemgraph.viewer.domain.OperationsModels.ConnectionTestResult;
import io.systemgraph.viewer.domain.OperationsModels.DatabaseConfigurationView;
import io.systemgraph.viewer.domain.ProjectModels.DatabaseInput;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Service;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Arrays;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

@Service
public class DatabaseConnectionService {
    private static final Set<String> FORBIDDEN_URL_PARAMETERS = Set.of(
            "user", "username", "password", "passwd", "pwd", "credential",
            "secret", "token", "apikey", "api_key", "connecttimeout", "sockettimeout"
    );

    private final DatabaseConnectionProperties properties;
    private final ExecutorService connectorExecutor;

    public DatabaseConnectionService(DatabaseConnectionProperties properties) {
        this.properties = properties;
        AtomicInteger sequence = new AtomicInteger();
        ThreadFactory factory = runnable -> Thread.ofPlatform()
                .daemon(true)
                .name("database-connection-probe-" + sequence.incrementAndGet())
                .unstarted(runnable);
        this.connectorExecutor = Executors.newCachedThreadPool(factory);
    }

    public ConnectionTestResult test(DatabaseInput input) {
        if (input == null || !input.configured()) {
            throw new IllegalArgumentException("A database connection is not configured.");
        }
        String jdbcUrl = validateJdbcUrl(input.jdbcUrl());
        Driver driver = allowedDriver(jdbcUrl);
        long started = System.nanoTime();
        Future<ConnectionTestResult> probe = connectorExecutor.submit(
                () -> connect(driver, jdbcUrl, input, started)
        );
        try {
            return probe.get(properties.operationTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException exception) {
            probe.cancel(true);
            throw new IllegalArgumentException("The database connection test timed out.");
        } catch (InterruptedException exception) {
            probe.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("The database connection test was interrupted.");
        } catch (ExecutionException exception) {
            throw new IllegalArgumentException("The database connection could not be established.");
        }
    }

    public void validateConfiguration(DatabaseInput input) {
        String jdbcUrl = validateJdbcUrl(input == null ? null : input.jdbcUrl());
        allowedDriver(jdbcUrl);
    }

    public DatabaseConfigurationView describe(DatabaseInput input) {
        if (input == null || !input.configured()) {
            return DatabaseConfigurationView.unconfigured();
        }
        return new DatabaseConfigurationView(
                true,
                driverLabel(input.jdbcUrl()),
                clean(input.schema())
        );
    }

    private ConnectionTestResult connect(
            Driver driver,
            String jdbcUrl,
            DatabaseInput input,
            long started
    ) throws SQLException {
        Properties connectionProperties = new Properties();
        if (input.username() != null && !input.username().isBlank()) {
            connectionProperties.setProperty("user", input.username());
        }
        if (input.password() != null) {
            connectionProperties.setProperty("password", input.password());
        }
        int connectTimeoutMillis = boundedMillis(properties.connectTimeout());
        connectionProperties.setProperty("connectTimeout", Integer.toString(connectTimeoutMillis));
        connectionProperties.setProperty("socketTimeout", Integer.toString(connectTimeoutMillis));
        try (Connection connection = driver.connect(jdbcUrl, connectionProperties)) {
            if (connection == null) {
                throw new SQLException("The selected driver rejected the JDBC URL.");
            }
            connection.setReadOnly(true);
            if (!connection.isReadOnly()) {
                throw new SQLException("The database connection did not enter read-only mode.");
            }
            int validationSeconds = (int) Math.max(
                    1,
                    Math.min(30, properties.validationTimeout().toSeconds())
            );
            if (!connection.isValid(validationSeconds)) {
                throw new SQLException("The database connection failed validation.");
            }
            DatabaseMetaData metadata = connection.getMetaData();
            return new ConnectionTestResult(
                    true,
                    driver.getClass().getName(),
                    safeMetadata(metadata.getDatabaseProductName()),
                    safeMetadata(metadata.getDatabaseProductVersion()),
                    true,
                    clean(input.schema()),
                    Math.max(0, (System.nanoTime() - started) / 1_000_000)
            );
        } finally {
            connectionProperties.remove("password");
        }
    }

    private String validateJdbcUrl(String rawJdbcUrl) {
        String jdbcUrl = clean(rawJdbcUrl);
        if (jdbcUrl.isBlank() || jdbcUrl.length() > properties.maxJdbcUrlChars()) {
            throw new IllegalArgumentException("The JDBC URL is missing or too long.");
        }
        if (jdbcUrl.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("The JDBC URL contains invalid characters.");
        }
        String lower = jdbcUrl.toLowerCase(Locale.ROOT);
        boolean prefixAllowed = properties.allowedUrlPrefixes().stream().anyMatch(lower::startsWith);
        if (!prefixAllowed) {
            throw new IllegalArgumentException("The JDBC URL uses a driver that is not allowed.");
        }
        rejectEmbeddedCredentialsOrTimeouts(jdbcUrl);
        return jdbcUrl;
    }

    private void rejectEmbeddedCredentialsOrTimeouts(String jdbcUrl) {
        int authorityStart = jdbcUrl.indexOf("//");
        if (authorityStart >= 0) {
            int authorityEnd = jdbcUrl.indexOf('/', authorityStart + 2);
            String authority = authorityEnd < 0
                    ? jdbcUrl.substring(authorityStart + 2)
                    : jdbcUrl.substring(authorityStart + 2, authorityEnd);
            int query = authority.indexOf('?');
            if (query >= 0) {
                authority = authority.substring(0, query);
            }
            if (authority.contains("@")) {
                throw new IllegalArgumentException("Credentials must not be embedded in the JDBC URL.");
            }
        }
        int queryStart = jdbcUrl.indexOf('?');
        if (queryStart < 0 || queryStart == jdbcUrl.length() - 1) {
            return;
        }
        boolean forbidden = Arrays.stream(jdbcUrl.substring(queryStart + 1).split("[&;]"))
                .map(parameter -> parameter.split("=", 2)[0])
                .map(String::strip)
                .map(value -> value.toLowerCase(Locale.ROOT))
                .anyMatch(FORBIDDEN_URL_PARAMETERS::contains);
        if (forbidden) {
            throw new IllegalArgumentException(
                    "Credentials and timeout overrides must not be embedded in the JDBC URL."
            );
        }
    }

    private Driver allowedDriver(String jdbcUrl) {
        try {
            Driver driver = DriverManager.getDriver(jdbcUrl);
            if (!properties.allowedDriverClasses().contains(driver.getClass().getName())) {
                throw new IllegalArgumentException("The JDBC driver is not allowed.");
            }
            return driver;
        } catch (SQLException exception) {
            throw new IllegalArgumentException("No allowed JDBC driver accepts the connection URL.");
        }
    }

    private String driverLabel(String jdbcUrl) {
        String lower = clean(jdbcUrl).toLowerCase(Locale.ROOT);
        return properties.allowedUrlPrefixes().stream()
                .filter(lower::startsWith)
                .findFirst()
                .map(prefix -> prefix.substring("jdbc:".length(), prefix.length() - 1))
                .orElse("configured");
    }

    private static int boundedMillis(Duration duration) {
        return (int) Math.max(1, Math.min(Integer.MAX_VALUE, duration.toMillis()));
    }

    private static String clean(String value) {
        return value == null ? "" : value.strip();
    }

    private static String safeMetadata(String value) {
        String clean = clean(value).replaceAll("[\\r\\n\\t]", " ");
        return clean.length() > 240 ? clean.substring(0, 240) : clean;
    }

    @PreDestroy
    void close() {
        connectorExecutor.shutdownNow();
    }
}
