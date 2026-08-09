package io.systemgraph.viewer.service;

import io.systemgraph.viewer.config.DatabaseConnectionProperties;
import io.systemgraph.viewer.domain.ProjectModels.DatabaseInput;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DatabaseConnectionProbeSafetyTest {
    private ProbeDriver driver;
    private DatabaseConnectionService service;

    @AfterEach
    void cleanUp() throws SQLException {
        if (driver != null) {
            DriverManager.deregisterDriver(driver);
        }
        if (service != null) {
            service.close();
        }
    }

    @Test
    void appliesServerTimeoutsAndVerifiesReadOnlyBeforeReturningMetadata() throws Exception {
        Connection connection = mock(Connection.class);
        DatabaseMetaData metadata = mock(DatabaseMetaData.class);
        when(connection.isReadOnly()).thenReturn(true);
        when(connection.isValid(1)).thenReturn(true);
        when(connection.getMetaData()).thenReturn(metadata);
        when(metadata.getDatabaseProductName()).thenReturn("Fixture DB");
        when(metadata.getDatabaseProductVersion()).thenReturn("1.0");
        AtomicReference<Properties> received = new AtomicReference<>();
        driver = new ProbeDriver((url, properties) -> {
            Properties copy = new Properties();
            copy.putAll(properties);
            received.set(copy);
            return connection;
        });
        DriverManager.registerDriver(driver);
        service = service(Duration.ofMillis(80), Duration.ofMillis(500));

        var result = service.test(new DatabaseInput(
                "jdbc:probe://localhost/sample", "local-user", "local-secret", "sample"
        ));

        assertThat(result.connected()).isTrue();
        assertThat(result.readOnly()).isTrue();
        assertThat(result.product()).isEqualTo("Fixture DB");
        assertThat(result.toString()).doesNotContain("local-user", "local-secret");
        assertThat(received.get().getProperty("connectTimeout")).isEqualTo("80");
        assertThat(received.get().getProperty("socketTimeout")).isEqualTo("80");
        verify(connection).setReadOnly(true);
        verify(connection).isReadOnly();
        verify(connection).close();
    }

    @Test
    void stopsWaitingWhenAnAllowedDriverStalls() throws Exception {
        driver = new ProbeDriver((url, properties) -> {
            try {
                Thread.sleep(5_000);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new SQLException("interrupted", exception);
            }
            return mock(Connection.class);
        });
        DriverManager.registerDriver(driver);
        service = service(Duration.ofMillis(20), Duration.ofMillis(90));
        long started = System.nanoTime();

        assertThatThrownBy(() -> service.test(new DatabaseInput(
                "jdbc:probe://localhost/sample", null, "local-secret", null
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("The database connection test timed out.");

        assertThat((System.nanoTime() - started) / 1_000_000).isLessThan(1_000);
    }

    private DatabaseConnectionService service(Duration connect, Duration operation) {
        return new DatabaseConnectionService(new DatabaseConnectionProperties(
                java.util.List.of("jdbc:probe:"),
                java.util.List.of(ProbeDriver.class.getName()),
                connect,
                Duration.ofMillis(20),
                operation,
                2_048
        ));
    }

    @FunctionalInterface
    private interface Connector {
        Connection connect(String url, Properties properties) throws SQLException;
    }

    private static final class ProbeDriver implements Driver {
        private final Connector connector;

        private ProbeDriver(Connector connector) {
            this.connector = connector;
        }

        @Override
        public Connection connect(String url, Properties info) throws SQLException {
            return acceptsURL(url) ? connector.connect(url, info) : null;
        }

        @Override
        public boolean acceptsURL(String url) {
            return url != null && url.startsWith("jdbc:probe:");
        }

        @Override
        public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) {
            return new DriverPropertyInfo[0];
        }

        @Override
        public int getMajorVersion() {
            return 1;
        }

        @Override
        public int getMinorVersion() {
            return 0;
        }

        @Override
        public boolean jdbcCompliant() {
            return false;
        }

        @Override
        public Logger getParentLogger() {
            return Logger.getGlobal();
        }
    }
}
