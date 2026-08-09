package io.systemgraph.viewer.service;

import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalysisContribution;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalyzerCategory;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalyzerDescriptor;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.Detection;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalysisContext;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalyzer;
import io.systemgraph.viewer.config.AnalysisProperties;
import io.systemgraph.viewer.config.FindingProperties;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.domain.ProjectModels.DatabaseInput;
import io.systemgraph.viewer.finding.FindingEngine;
import io.systemgraph.viewer.repository.ProjectStore;
import io.systemgraph.viewer.service.RuntimeEvidenceService.MergeResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.task.support.TaskExecutorAdapter;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;

class AnalysisServiceOperationsTest {
    @TempDir
    Path root;

    @Test
    void reportsQueuedWorkAndKeepsCancelledRunsTerminal() throws Exception {
        Path firstRoot = root.resolve("first");
        Path secondRoot = root.resolve("second");
        Files.createDirectories(firstRoot);
        Files.createDirectories(secondRoot);
        Files.writeString(firstRoot.resolve("App.java"), "class First {}\n");
        Files.writeString(secondRoot.resolve("App.java"), "class Second {}\n");
        ProjectStore store = new ProjectStore();
        Project first = project("first", firstRoot);
        Project second = project("second", secondRoot);
        store.save(first, null);
        store.save(second, null);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        AnalysisService service = service(
                store,
                new BlockingAnalyzer(entered, release),
                new TaskExecutorAdapter(executor)
        );
        try {
            var firstRun = service.start(first.id());
            assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
            var secondRun = service.start(second.id());

            var queue = service.queue();

            assertThat(queue.activeCount()).isEqualTo(1);
            assertThat(queue.queuedCount()).isEqualTo(1);
            assertThat(queue.items()).extracting(item -> item.runId())
                    .containsExactly(firstRun.id(), secondRun.id());
            assertThat(queue.items().get(1).position()).isEqualTo(1);

            service.cancelRun(secondRun.id());
            service.cancelRun(firstRun.id());
            release.countDown();

            awaitStatus(store, firstRun.id(), "cancelled");
            assertThat(store.findRun(secondRun.id()).orElseThrow().status()).isEqualTo("cancelled");
            assertThat(service.queue().items()).isEmpty();
            assertThat(store.findProject(first.id()).orElseThrow().status()).isEqualTo("not_analyzed");
            assertThat(store.findSnapshot(first.id())).isEmpty();
            assertThat(store.findSnapshot(second.id())).isEmpty();
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void rejectsCancellationWhenTheAtomicCompletionCommitAlreadyOwnsTheRun() throws Exception {
        Files.writeString(root.resolve("App.java"), "class App {}\n");
        BlockingSnapshotStore store = new BlockingSnapshotStore();
        Project project = project("project", root);
        store.save(project, null);
        ExecutorService analysisExecutor = Executors.newSingleThreadExecutor();
        ExecutorService cancellationExecutor = Executors.newSingleThreadExecutor();
        AnalysisService service = service(
                store,
                new ImmediateAnalyzer(),
                new TaskExecutorAdapter(analysisExecutor)
        );
        try {
            var run = service.start(project.id());
            assertThat(store.snapshotCommitEntered.await(2, TimeUnit.SECONDS)).isTrue();

            Future<?> cancellation = cancellationExecutor.submit(() -> service.cancelRun(run.id()));
            assertThatThrownBy(() -> cancellation.get(100, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);

            store.allowSnapshotCommit.countDown();
            assertThatThrownBy(() -> cancellation.get(2, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(IllegalStateException.class);
            awaitStatus(store, run.id(), "completed");
            assertThat(store.findSnapshot(project.id())).isPresent();
        } finally {
            store.allowSnapshotCommit.countDown();
            analysisExecutor.shutdownNow();
            cancellationExecutor.shutdownNow();
        }
    }

    @Test
    void keepsCancellationTerminalWhenLateProgressArrives() throws Exception {
        Files.writeString(root.resolve("App.java"), "class App {}\n");
        ProjectStore store = new ProjectStore();
        Project project = project("project", root);
        store.save(project, null);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        AnalysisService service = service(
                store,
                new BlockingAnalyzer(entered, release),
                new TaskExecutorAdapter(executor)
        );
        try {
            var run = service.start(project.id());
            assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
            assertThat(service.cancelRun(run.id()).status()).isEqualTo("cancelled");

            invokeLateProgressUpdate(service, run.id());

            assertThat(store.findRun(run.id()).orElseThrow().status()).isEqualTo("cancelled");
            assertThat(store.findSnapshot(project.id())).isEmpty();
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void preservesSettingsChangedWhileAnAnalysisIsFinishing() throws Exception {
        Files.writeString(root.resolve("App.java"), "class App {}\n");
        ProjectStore store = new ProjectStore();
        Project project = project("project", root);
        store.save(project, null);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        AnalysisService service = service(
                store,
                new BlockingAnalyzer(entered, release),
                new TaskExecutorAdapter(executor)
        );
        try {
            var run = service.start(project.id());
            assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
            Project running = store.findProject(project.id()).orElseThrow();
            DatabaseInput replacement = new DatabaseInput(
                    "jdbc:mariadb://127.0.0.1/sample", "new-user", "new-secret", "sample"
            );
            store.replaceRegistration(new Project(
                    running.id(),
                    "Renamed",
                    "Updated",
                    running.sourcePath(),
                    List.of("blocking-source"),
                    running.lastAnalyzedAt(),
                    running.status(),
                    running.healthScore(),
                    running.nodeCount(),
                    running.relationCount(),
                    running.tags()
            ), replacement);

            release.countDown();
            awaitStatus(store, run.id(), "completed");

            var registration = store.findRegistration(project.id()).orElseThrow();
            assertThat(registration.project().name()).isEqualTo("Renamed");
            assertThat(registration.project().description()).isEqualTo("Updated");
            assertThat(registration.project().stack()).containsExactly("blocking-source");
            assertThat(registration.database()).isEqualTo(replacement);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    private AnalysisService service(
            ProjectStore store,
            SourceAnalyzer analyzer,
            TaskExecutorAdapter executor
    ) {
        AnalysisProperties properties = new AnalysisProperties(
                List.of(root.toString()), 100, 1_000_000, 20, ""
        );
        RuntimeEvidenceService runtimeEvidence = mock(RuntimeEvidenceService.class);
        when(runtimeEvidence.apply(anyString(), anyMap(), anyMap()))
                .thenReturn(new MergeResult(0, List.of()));
        return new AnalysisService(
                store,
                new SourcePathPolicy(properties),
                new SourceManifestService(),
                runtimeEvidence,
                new FindingEngine(List.of(), FindingProperties.defaults()),
                List.of(analyzer),
                List.of(),
                executor
        );
    }

    private Project project(String id, Path sourceRoot) {
        return new Project(
                id, id, "fixture", sourceRoot.toString(), List.of("Auto-detect"),
                null, "not_analyzed", null, 0, 0, List.of()
        );
    }

    private void awaitStatus(ProjectStore store, String runId, String expected) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (System.nanoTime() < deadline) {
            if (expected.equals(store.findRun(runId).orElseThrow().status())) {
                return;
            }
            Thread.sleep(10);
        }
        assertThat(store.findRun(runId).orElseThrow().status()).isEqualTo(expected);
    }

    private void invokeLateProgressUpdate(AnalysisService service, String runId) throws Exception {
        Method updateRun = AnalysisService.class.getDeclaredMethod(
                "updateRun",
                String.class,
                String.class,
                int.class,
                String.class,
                String.class,
                java.time.Instant.class,
                String.class
        );
        updateRun.setAccessible(true);
        updateRun.invoke(service, runId, "running", 84, "analyze", "Late progress", null, null);
    }

    private static final class BlockingAnalyzer implements SourceAnalyzer {
        private final CountDownLatch entered;
        private final CountDownLatch release;

        private BlockingAnalyzer(CountDownLatch entered, CountDownLatch release) {
            this.entered = entered;
            this.release = release;
        }

        @Override
        public AnalyzerDescriptor descriptor() {
            return new AnalyzerDescriptor(
                    "blocking-source", "Blocking source", "1",
                    AnalyzerCategory.SOURCE, Set.of(), false, 0, Map.of()
            );
        }

        @Override
        public boolean accepts(Path file) {
            return file.getFileName().toString().endsWith(".java");
        }

        @Override
        public Detection detect(SourceAnalysisContext context) {
            return new Detection(true, 1, "fixture");
        }

        @Override
        public AnalysisContribution analyze(SourceAnalysisContext context) {
            entered.countDown();
            try {
                release.await();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new CancellationException("interrupted");
            }
            return new AnalysisContribution(
                    List.of(), List.of(), List.of(), List.of(),
                    Set.of(context.relative(context.files().getFirst())), 0
            );
        }
    }

    private static final class ImmediateAnalyzer implements SourceAnalyzer {
        @Override
        public AnalyzerDescriptor descriptor() {
            return new AnalyzerDescriptor(
                    "immediate-source", "Immediate source", "1",
                    AnalyzerCategory.SOURCE, Set.of(), false, 0, Map.of()
            );
        }

        @Override
        public boolean accepts(Path file) {
            return file.getFileName().toString().endsWith(".java");
        }

        @Override
        public Detection detect(SourceAnalysisContext context) {
            return new Detection(true, 1, "fixture");
        }

        @Override
        public AnalysisContribution analyze(SourceAnalysisContext context) {
            return new AnalysisContribution(
                    List.of(), List.of(), List.of(), List.of(),
                    Set.of(context.relative(context.files().getFirst())), 0
            );
        }
    }

    private static final class BlockingSnapshotStore extends ProjectStore {
        private final CountDownLatch snapshotCommitEntered = new CountDownLatch(1);
        private final CountDownLatch allowSnapshotCommit = new CountDownLatch(1);

        @Override
        public synchronized void saveSnapshot(io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot snapshot) {
            snapshotCommitEntered.countDown();
            try {
                allowSnapshotCommit.await();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new CancellationException("interrupted");
            }
            super.saveSnapshot(snapshot);
        }
    }
}
