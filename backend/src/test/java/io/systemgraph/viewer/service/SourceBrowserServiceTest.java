package io.systemgraph.viewer.service;

import io.systemgraph.viewer.config.AnalysisProperties;
import io.systemgraph.viewer.domain.ProjectModels.CreateProjectRequest;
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

class SourceBrowserServiceTest {
    @TempDir
    Path root;

    @TempDir
    Path outside;

    private SourceBrowserService sourceBrowserService;

    @BeforeEach
    void setUp() throws IOException {
        Files.createDirectories(root.resolve("apps/order-service"));
        Files.createDirectories(root.resolve("apps/customer-service"));
        Files.createDirectories(root.resolve(".hidden-project"));
        Files.createDirectories(root.resolve("build/generated"));
        Files.writeString(root.resolve("README.md"), "# source root");
        Files.createSymbolicLink(root.resolve("outside-link"), outside);
        SourcePathPolicy pathPolicy = new SourcePathPolicy(new AnalysisProperties(
                List.of(root.toString()), 100, 4096, 10, ""
        ));
        sourceBrowserService = new SourceBrowserService(pathPolicy);
    }

    @Test
    void browsesOnlyVisibleDirectoriesWithinAnOpaqueAllowedRoot() throws IOException {
        var sourceRoot = sourceBrowserService.roots().getFirst();
        var rootListing = sourceBrowserService.browse(sourceRoot.id(), "");
        var appsListing = sourceBrowserService.browse(sourceRoot.id(), "apps");

        assertThat(sourceRoot.name()).isEqualTo(root.getFileName().toString());
        assertThat(sourceRoot.id()).doesNotContain(root.toString());
        assertThat(rootListing.entries())
                .extracting(SourceBrowserService.SourceDirectoryEntry::name)
                .containsExactly("apps");
        assertThat(appsListing.entries())
                .extracting(SourceBrowserService.SourceDirectoryEntry::name)
                .containsExactly("customer-service", "order-service");
        assertThat(appsListing.path()).isEqualTo("apps");
        assertThat(sourceBrowserService.resolveDirectory(sourceRoot.id(), "apps"))
                .isEqualTo(root.resolve("apps").toRealPath());
    }

    @Test
    void rejectsUnknownRootsAndPathTraversal() {
        var sourceRoot = sourceBrowserService.roots().getFirst();

        assertThatThrownBy(() -> sourceBrowserService.browse("unknown", ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not available");
        assertThatThrownBy(() -> sourceBrowserService.browse(sourceRoot.id(), "../outside"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("traversal");
    }

    @Test
    void createsAProjectFromAnOpaqueRootSelection() throws IOException {
        var sourceRoot = sourceBrowserService.roots().getFirst();
        var projectService = new ProjectService(
                new ProjectStore(),
                new SourcePathPolicy(new AnalysisProperties(
                        List.of(root.toString()), 100, 4096, 10, ""
                )),
                sourceBrowserService,
                mock(DatabaseConnectionService.class)
        );

        var project = projectService.create(new CreateProjectRequest(
                "selected project",
                "selected through the source browser",
                null,
                List.of("Auto-detect"),
                null,
                null,
                null,
                null,
                null,
                sourceRoot.id(),
                "apps/order-service"
        ));

        assertThat(project.sourcePath())
                .isEqualTo(root.resolve("apps/order-service").toRealPath().toString());
    }
}
