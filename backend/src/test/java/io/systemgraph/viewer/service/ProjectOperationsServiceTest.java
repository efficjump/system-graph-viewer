package io.systemgraph.viewer.service;

import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalysisContribution;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalyzerCategory;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalyzerDescriptor;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.Detection;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalysisContext;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalyzer;
import io.systemgraph.viewer.domain.AnalysisCacheModels.AnalysisCacheState;
import io.systemgraph.viewer.domain.AnalysisCacheModels.SourceManifest;
import io.systemgraph.viewer.domain.OperationsModels.DatabaseConfigurationView;
import io.systemgraph.viewer.domain.OperationsModels.DatabaseSettingsRequest;
import io.systemgraph.viewer.domain.OperationsModels.PatchProjectSettingsRequest;
import io.systemgraph.viewer.domain.ProjectModels.DatabaseInput;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.repository.ProjectStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProjectOperationsServiceTest {
    @TempDir
    Path sourceRoot;

    private ProjectStore store;
    private SourcePathPolicy pathPolicy;
    private DatabaseConnectionService connections;
    private SourceManifestService manifests;
    private ProjectOperationsService service;

    @BeforeEach
    void setUp() {
        store = new ProjectStore();
        pathPolicy = mock(SourcePathPolicy.class);
        connections = mock(DatabaseConnectionService.class);
        manifests = new SourceManifestService();
        service = new ProjectOperationsService(
                store,
                pathPolicy,
                manifests,
                connections,
                List.of(sourceAnalyzer()),
                List.of()
        );
        store.save(project(), null);
        when(connections.describe(null)).thenReturn(DatabaseConfigurationView.unconfigured());
    }

    @Test
    void returnsAvailableAnalyzersAndPersistsNormalizedProjectSettings() {
        assertThat(service.settings("project-1").analyzers())
                .singleElement()
                .satisfies(option -> {
                    assertThat(option.id()).isEqualTo("spring-web");
                    assertThat(option.category()).isEqualTo("source");
                    assertThat(option.enabled()).isTrue();
                });

        var updated = service.update("project-1", new PatchProjectSettingsRequest(
                " Renamed project ",
                " Updated description ",
                List.of("Spring Web"),
                null,
                false
        ));

        assertThat(updated.project().name()).isEqualTo("Renamed project");
        assertThat(updated.project().description()).isEqualTo("Updated description");
        assertThat(updated.project().stack()).containsExactly("spring-web");
        assertThat(store.findProject("project-1").orElseThrow()).isEqualTo(updated.project());
    }

    @Test
    void testsAndStoresAReplacementDatabaseWithoutEchoingItsSecret() {
        DatabaseSettingsRequest request = new DatabaseSettingsRequest(
                "jdbc:mariadb://127.0.0.1:3306/orders",
                "application",
                "secret",
                "sales"
        );
        DatabaseInput input = request.toInput();
        when(connections.describe(input))
                .thenReturn(new DatabaseConfigurationView(true, "mariadb", "sales"));

        var updated = service.update("project-1", new PatchProjectSettingsRequest(
                null,
                null,
                null,
                request,
                false
        ));

        verify(connections).test(input);
        assertThat(store.findRegistration("project-1").orElseThrow().database()).isEqualTo(input);
        assertThat(updated.database())
                .isEqualTo(new DatabaseConfigurationView(true, "mariadb", "sales"));
        assertThat(updated.toString()).doesNotContain("secret", "127.0.0.1");
    }

    @Test
    void retainsTheExistingRegistrationWhenAReplacementConnectionTestFails() {
        DatabaseInput existing = new DatabaseInput(
                "jdbc:mariadb://127.0.0.1:3306/current",
                "current-user",
                "current-secret",
                "current"
        );
        store.replaceRegistration(project(), existing);
        DatabaseSettingsRequest replacement = new DatabaseSettingsRequest(
                "jdbc:mariadb://127.0.0.1:3306/replacement",
                "new-user",
                "new-secret",
                "replacement"
        );
        DatabaseInput replacementInput = replacement.toInput();
        doThrow(new IllegalArgumentException("The database connection could not be established."))
                .when(connections).test(replacementInput);

        assertThatThrownBy(() -> service.update("project-1", new PatchProjectSettingsRequest(
                "Should not be stored",
                null,
                null,
                replacement,
                false
        ))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("could not be established");

        assertThat(store.findRegistration("project-1").orElseThrow()).satisfies(registration -> {
            assertThat(registration.project()).isEqualTo(project());
            assertThat(registration.database()).isEqualTo(existing);
        });
        verify(connections).test(replacementInput);
    }

    @Test
    void reportsCurrentAndStaleSourceManifestsAgainstTheLastAnalysis() throws Exception {
        Path sourceFile = sourceRoot.resolve("OrderService.java");
        Files.writeString(sourceFile, "class OrderService {}");
        SourceAnalysisContext context = new SourceAnalysisContext(
                sourceRoot,
                List.of(sourceFile),
                100,
                1_048_576
        );
        when(pathPolicy.validateRoot(sourceRoot.toString())).thenReturn(sourceRoot);
        when(pathPolicy.createContext(sourceRoot)).thenReturn(context);
        SourceManifest baseline = manifests.create(context);
        store.saveAnalysisCache(new AnalysisCacheState(
                1,
                "project-1",
                sourceRoot.toString(),
                baseline,
                Map.of(),
                Instant.parse("2026-08-09T10:00:00Z")
        ));

        var current = service.freshness("project-1");
        assertThat(current.status()).isEqualTo("current");
        assertThat(current.analysisRequired()).isFalse();
        assertThat(current.changedCount()).isZero();

        Files.writeString(sourceFile, "class OrderService { void changed() {} }");

        var stale = service.freshness("project-1");
        assertThat(stale.status()).isEqualTo("stale");
        assertThat(stale.analysisRequired()).isTrue();
        assertThat(stale.modifiedPaths()).containsExactly("OrderService.java");
    }

    private Project project() {
        return new Project(
                "project-1",
                "Project",
                "Description",
                sourceRoot.toString(),
                List.of("Auto-detect"),
                Instant.parse("2026-08-09T09:00:00Z"),
                "completed",
                100,
                12,
                8,
                List.of("local")
        );
    }

    private SourceAnalyzer sourceAnalyzer() {
        return new SourceAnalyzer() {
            @Override
            public AnalyzerDescriptor descriptor() {
                return new AnalyzerDescriptor(
                        "spring-web",
                        "Spring Web",
                        "1.0.0",
                        AnalyzerCategory.SOURCE,
                        Set.of("routes"),
                        true,
                        1.0,
                        Map.of()
                );
            }

            @Override
            public Detection detect(SourceAnalysisContext context) {
                return new Detection(true, 1.0, "test");
            }

            @Override
            public AnalysisContribution analyze(SourceAnalysisContext context) {
                return AnalysisContribution.empty();
            }
        };
    }
}
