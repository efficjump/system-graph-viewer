package io.systemgraph.viewer.service;

import io.systemgraph.viewer.domain.AssistantModels.AssistantStatus;
import io.systemgraph.viewer.domain.OperationsModels.AnalysisQueueView;
import io.systemgraph.viewer.domain.OperationsModels.DatabaseConfigurationView;
import io.systemgraph.viewer.domain.ProjectModels.DatabaseInput;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.repository.ProjectStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OperationsHealthServiceTest {
    @Test
    void degradesOnlyConfiguredComponentsThatAreUnavailable() {
        ProjectStore store = new ProjectStore();
        DatabaseInput database = new DatabaseInput(
                "jdbc:fixture://localhost/sample", "local-user", "local-secret", "sample"
        );
        Project project = new Project(
                "project", "Project", "", "/workspace/project", List.of(),
                null, "completed", 100, 1, 0, List.of()
        );
        store.save(project, database);
        DatabaseConnectionService connections = mock(DatabaseConnectionService.class);
        when(connections.describe(database)).thenReturn(
                new DatabaseConfigurationView(true, "fixture", "sample")
        );
        when(connections.test(database)).thenThrow(new IllegalArgumentException("secret detail"));
        AssistantService assistant = mock(AssistantService.class);
        when(assistant.status()).thenReturn(new AssistantStatus(
                false, false, "Local provider", "", "Not configured", "Assistant is optional."
        ));
        AnalysisService analyses = mock(AnalysisService.class);
        when(analyses.queue()).thenReturn(new AnalysisQueueView(
                Instant.now(), 1, 0, 0, List.of()
        ));
        OperationsHealthService service = new OperationsHealthService(
                store, connections, assistant, analyses
        );

        var health = service.health(project.id());

        assertThat(health.status()).isEqualTo("degraded");
        assertThat(health.api().status()).isEqualTo("healthy");
        assertThat(health.database().status()).isEqualTo("unavailable");
        assertThat(health.database().message()).doesNotContain("secret detail");
        assertThat(health.database().details().toString())
                .doesNotContain("local-user", "local-secret", "jdbc:fixture");
        assertThat(health.assistant().status()).isEqualTo("not_configured");
        assertThat(health.analysis().status()).isEqualTo("ready");
    }
}
