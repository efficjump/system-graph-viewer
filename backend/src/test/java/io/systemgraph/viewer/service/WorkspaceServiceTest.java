package io.systemgraph.viewer.service;

import io.systemgraph.viewer.config.AnalysisProperties;
import io.systemgraph.viewer.domain.ProjectModels.CreateProjectRequest;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.domain.WorkspaceModels.WorkspaceEntryType;
import io.systemgraph.viewer.repository.ProjectStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class WorkspaceServiceTest {
    @TempDir
    Path root;

    private WorkspaceService workspaceService;
    private Project project;

    @BeforeEach
    void setUp() throws IOException {
        Files.createDirectories(root.resolve("src"));
        Files.createDirectories(root.resolve("build"));
        Files.writeString(root.resolve("README.md"), "# Workspace");
        Files.writeString(root.resolve("src/App.java"), "class App {\n  void run() {}\n}\n");
        Files.writeString(root.resolve("src/SecretService.java"), "class SecretService {}");
        Files.writeString(root.resolve("src/.env"), "PASSWORD=hidden");
        Files.writeString(root.resolve("build/generated.java"), "class Generated {}");

        SourcePathPolicy pathPolicy = new SourcePathPolicy(new AnalysisProperties(
                List.of(root.toString()), 100, 24, 12, ""
        ));
        ProjectStore store = new ProjectStore();
        ProjectService projectService = new ProjectService(
                store,
                pathPolicy,
                new SourceBrowserService(pathPolicy),
                mock(DatabaseConnectionService.class)
        );
        project = projectService.create(new CreateProjectRequest(
                "workspace",
                "workspace fixture",
                root.toString(),
                List.of("Auto-detect"),
                null,
                null,
                null,
                null,
                null,
                null,
                null
        ));
        workspaceService = new WorkspaceService(projectService, pathPolicy);
    }

    @Test
    void lazilyListsDirectoriesBeforeFilesAndHidesExcludedEntries() {
        var rootEntries = workspaceService.list(project.id(), "");
        var sourceEntries = workspaceService.list(project.id(), "src");

        assertThat(rootEntries)
                .extracting(entry -> entry.name() + ":" + entry.type())
                .containsExactly("src:DIRECTORY", "README.md:FILE");
        assertThat(sourceEntries)
                .extracting(entry -> entry.name())
                .containsExactly("App.java", "SecretService.java");
        assertThat(sourceEntries)
                .allMatch(entry -> entry.type() == WorkspaceEntryType.FILE);
    }

    @Test
    void returnsUtf8ContentWithLanguageAndTruncationMetadata() {
        var content = workspaceService.content(project.id(), "src/App.java");

        assertThat(content.language()).isEqualTo("java");
        assertThat(content.content()).startsWith("class App");
        assertThat(content.size()).isGreaterThan(content.content().getBytes().length);
        assertThat(content.truncated()).isTrue();
        assertThat(content.path()).isEqualTo("src/App.java");
    }

    @Test
    void rejectsTraversalSensitiveAndBinaryFiles() throws IOException {
        Files.write(root.resolve("src/Binary.java"), new byte[]{0, 1, 2, 3});

        assertThatThrownBy(() -> workspaceService.content(project.id(), "../../outside.txt"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> workspaceService.content(project.id(), "src/.env"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> workspaceService.content(project.id(), "src/Binary.java"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Binary");
    }
}
