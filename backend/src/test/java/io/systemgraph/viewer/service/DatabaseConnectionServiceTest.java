package io.systemgraph.viewer.service;

import io.systemgraph.viewer.config.DatabaseConnectionProperties;
import io.systemgraph.viewer.domain.OperationsModels.DatabaseConfigurationView;
import io.systemgraph.viewer.domain.ProjectModels.DatabaseInput;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DatabaseConnectionServiceTest {
    private final DatabaseConnectionService service = new DatabaseConnectionService(properties());

    @AfterEach
    void closeService() {
        service.close();
    }

    @Test
    void validatesTheConfiguredDriverWithoutOpeningAConnection() {
        DatabaseInput input = new DatabaseInput(
                "jdbc:mariadb://127.0.0.1:3306/orders",
                "application",
                "secret",
                "sales"
        );

        assertThatCode(() -> service.validateConfiguration(input)).doesNotThrowAnyException();
    }

    @Test
    void rejectsDriversCredentialsAndTimeoutOverridesOutsideTheServerPolicy() {
        assertThatThrownBy(() -> service.validateConfiguration(new DatabaseInput(
                "jdbc:postgresql://127.0.0.1/orders", "user", "secret", null
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not allowed");
        assertThatThrownBy(() -> service.validateConfiguration(new DatabaseInput(
                "jdbc:mariadb://user:secret@127.0.0.1/orders", null, null, null
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("must not be embedded");
        assertThatThrownBy(() -> service.validateConfiguration(new DatabaseInput(
                "jdbc:mariadb://127.0.0.1/orders?socketTimeout=60000", null, null, null
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("timeout overrides");
    }

    @Test
    void describesAStoredConfigurationWithoutReturningCredentialsOrTheJdbcUrl() {
        DatabaseConfigurationView view = service.describe(new DatabaseInput(
                "jdbc:mariadb://database.internal:3306/orders",
                "application",
                "secret",
                " sales "
        ));

        assertThat(view).isEqualTo(new DatabaseConfigurationView(true, "mariadb", "sales"));
        assertThat(view.toString()).doesNotContain("database.internal", "application", "secret");
    }

    @Test
    void rejectsAnEmptyDriverPrefixConfiguration() {
        assertThatThrownBy(() -> new DatabaseConnectionProperties(
                List.of("jdbc:"),
                List.of("org.mariadb.jdbc.Driver"),
                Duration.ofSeconds(1),
                Duration.ofSeconds(1),
                Duration.ofSeconds(1),
                2_048
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("JDBC URL prefix");
    }

    private DatabaseConnectionProperties properties() {
        return new DatabaseConnectionProperties(
                List.of("jdbc:mariadb:"),
                List.of("org.mariadb.jdbc.Driver"),
                Duration.ofSeconds(1),
                Duration.ofSeconds(1),
                Duration.ofSeconds(2),
                2_048
        );
    }
}
