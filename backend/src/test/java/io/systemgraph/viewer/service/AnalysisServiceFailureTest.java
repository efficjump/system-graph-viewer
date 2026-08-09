package io.systemgraph.viewer.service;

import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalysisContribution;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalyzerCategory;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalyzerDescriptor;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.Detection;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalysisContext;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalyzer;
import io.systemgraph.viewer.config.AnalysisProperties;
import io.systemgraph.viewer.domain.ProjectModels.AnalysisRun;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.repository.ProjectStore;
import io.systemgraph.viewer.finding.FindingEngine;
import io.systemgraph.viewer.config.FindingProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.core.task.support.TaskExecutorAdapter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AnalysisServiceFailureTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void recordsFatalAnalyzerFailuresInsteadOfLeavingARunActive() throws Exception {
        Files.writeString(temporaryDirectory.resolve("Broken.java"), "class Broken {}");
        ProjectStore store = new ProjectStore();
        Project project = new Project(
                "project",
                "failure fixture",
                "",
                temporaryDirectory.toString(),
                List.of(),
                null,
                "idle",
                null,
                0,
                0,
                List.of()
        );
        store.save(project, null);
        AnalysisProperties properties = new AnalysisProperties(
                List.of(temporaryDirectory.toString()),
                100,
                2_097_152,
                40,
                ""
        );
        SourceAnalyzer failingAnalyzer = new SourceAnalyzer() {
            @Override
            public AnalyzerDescriptor descriptor() {
                return new AnalyzerDescriptor(
                        "fatal-source",
                        "Fatal source fixture",
                        "1.0.0",
                        AnalyzerCategory.SOURCE,
                        Set.of("failure-test"),
                        false,
                        0,
                        Map.of()
                );
            }

            @Override
            public boolean accepts(Path file) {
                return file.getFileName().toString().endsWith(".java");
            }

            @Override
            public Detection detect(SourceAnalysisContext context) {
                return new Detection(true, 1, "test fixture");
            }

            @Override
            public AnalysisContribution analyze(SourceAnalysisContext context) {
                throw new StackOverflowError("recursive parser fixture");
            }
        };
        AnalysisService service = new AnalysisService(
                store,
                new SourcePathPolicy(properties),
                new SourceManifestService(),
                mock(RuntimeEvidenceService.class),
                new FindingEngine(List.of(), FindingProperties.defaults()),
                List.of(failingAnalyzer),
                List.of(),
                new TaskExecutorAdapter(new SyncTaskExecutor())
        );

        AnalysisRun started = service.start(project.id());
        AnalysisRun finished = store.findRun(started.id()).orElseThrow();

        assertThat(finished.status()).isEqualTo("failed");
        assertThat(finished.progress()).isEqualTo(100);
        assertThat(finished.completedAt()).isNotNull();
        assertThat(finished.message()).contains("recursive parser fixture");
        assertThat(store.findProject(project.id()).orElseThrow().status()).isEqualTo("failed");
    }
}
