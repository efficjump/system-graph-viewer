package io.systemgraph.viewer.service;

import io.systemgraph.viewer.domain.ProjectModels.CreateProjectRequest;
import io.systemgraph.viewer.domain.ProjectModels.DatabaseInput;
import io.systemgraph.viewer.repository.ProjectStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProjectServiceDatabasePolicyTest {
    @TempDir
    Path sourceRoot;

    @Test
    void appliesTheSameDriverPolicyWhenAProjectIsCreatedWithADatabase() {
        ProjectStore store = new ProjectStore();
        SourcePathPolicy paths = mock(SourcePathPolicy.class);
        when(paths.validateRoot(sourceRoot.toString())).thenReturn(sourceRoot);
        DatabaseConnectionService connections = mock(DatabaseConnectionService.class);
        ProjectService service = new ProjectService(
                store, paths, mock(SourceBrowserService.class), connections
        );
        DatabaseInput database = new DatabaseInput(
                "jdbc:mariadb://127.0.0.1/orders", "reader", "local-secret", "orders"
        );

        var project = service.create(new CreateProjectRequest(
                "Project", "", sourceRoot.toString(), List.of("Auto-detect"),
                null, null, null, null, database, null, null
        ));

        verify(connections).validateConfiguration(database);
        assertThat(store.findRegistration(project.id()).orElseThrow().database()).isEqualTo(database);
    }
}
