package io.systemgraph.viewer.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalysisContribution;
import io.systemgraph.viewer.config.StateProperties;
import io.systemgraph.viewer.domain.AnalysisCacheModels.AnalysisCacheState;
import io.systemgraph.viewer.domain.AnalysisCacheModels.CachedAnalyzerResult;
import io.systemgraph.viewer.domain.AnalysisCacheModels.SourceFileFingerprint;
import io.systemgraph.viewer.domain.AnalysisCacheModels.SourceManifest;
import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.GraphModels.AnalysisStatus;
import io.systemgraph.viewer.domain.GraphModels.Coverage;
import io.systemgraph.viewer.domain.FindingReviewModels.FindingReview;
import io.systemgraph.viewer.domain.FindingReviewModels.FindingReviewState;
import io.systemgraph.viewer.domain.FindingReviewModels.FindingReviewStatus;
import io.systemgraph.viewer.domain.ProjectModels.AnalysisRun;
import io.systemgraph.viewer.domain.ProjectModels.DatabaseInput;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.domain.RelationReviewModels.RelationReview;
import io.systemgraph.viewer.domain.RelationReviewModels.RelationReviewDecision;
import io.systemgraph.viewer.domain.RelationReviewModels.RelationReviewState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PersistentStateStoreTest {
    @TempDir
    Path stateDirectory;

    @Test
    void restoresProjectsRunsSnapshotsAndAnalyzerCacheWithoutPersistingCredentials() throws Exception {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        StateProperties properties = new StateProperties(
                true,
                stateDirectory.toString(),
                true,
                2,
                8_000_000
        );
        PersistentStateStore files = new PersistentStateStore(mapper, properties);
        ProjectStore first = new ProjectStore(files);
        Project project = project("project-1");
        first.save(project, new DatabaseInput(
                "jdbc:mariadb://127.0.0.1/example",
                "reader",
                "do-not-persist",
                "example"
        ));
        AnalysisSnapshot snapshot = snapshot("snapshot-1", project.id());
        first.saveSnapshot(snapshot);
        first.saveRun(new AnalysisRun(
                "run-1",
                project.id(),
                "completed",
                100,
                "completed",
                Instant.parse("2026-08-01T00:00:00Z"),
                Instant.parse("2026-08-01T00:00:01Z"),
                "done",
                snapshot.id()
        ).withResult(snapshot));
        AnalysisCacheState cache = cache(project.id(), project.sourcePath());
        first.saveAnalysisCache(cache);

        ProjectStore restored = new ProjectStore(new PersistentStateStore(mapper, properties));

        assertThat(restored.findProject(project.id())).contains(project);
        assertThat(restored.findSnapshot(project.id())).contains(snapshot);
        assertThat(restored.findRunsForProject(project.id()))
                .extracting(AnalysisRun::id)
                .containsExactly("run-1");
        assertThat(restored.findRunsForProject(project.id()).getFirst().coverage())
                .isEqualTo(snapshot.coverage());
        assertThat(restored.findAnalysisCache(project.id()))
                .map(AnalysisCacheState::manifest)
                .contains(cache.manifest());
        assertThat(Files.readString(stateDirectory.resolve("state-index.json")))
                .doesNotContain("do-not-persist")
                .doesNotContain("jdbc:mariadb");
    }

    @Test
    void retainsOnlyTheConfiguredNumberOfSnapshotFiles() {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        StateProperties properties = new StateProperties(
                true,
                stateDirectory.toString(),
                true,
                2,
                8_000_000
        );
        PersistentStateStore files = new PersistentStateStore(mapper, properties);
        ProjectStore store = new ProjectStore(files);
        Project project = project("project-2");
        store.save(project, null);
        AnalysisSnapshot first = snapshot("snapshot-a", project.id());
        store.saveSnapshot(first);
        AnalysisSnapshot second = snapshot("snapshot-b", project.id());
        AnalysisSnapshot latest = snapshot("snapshot-c", project.id());
        store.saveSnapshot(second);
        store.saveSnapshot(latest);

        assertThat(files.loadSnapshot(project.id(), first.id())).isEmpty();
        assertThat(store.findSnapshotById(first.id())).isEmpty();
        assertThat(store.findSnapshotById(second.id())).contains(second);
        assertThat(store.findSnapshot(project.id())).contains(latest);

        ProjectStore restored = new ProjectStore(new PersistentStateStore(mapper, properties));
        assertThat(restored.findSnapshotById(second.id())).contains(second);
        assertThat(restored.findSnapshot(project.id())).contains(latest);
    }

    @Test
    void marksPersistedActiveRunsAsInterruptedAfterRestart() {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        StateProperties properties = new StateProperties(
                true,
                stateDirectory.toString(),
                true,
                2,
                8_000_000
        );
        ProjectStore first = new ProjectStore(new PersistentStateStore(mapper, properties));
        Project project = project("interrupted-project").withAnalysis(
                "running",
                null,
                null,
                0,
                0
        );
        first.save(project, null);
        first.saveRun(new AnalysisRun(
                "interrupted-run",
                project.id(),
                "running",
                70,
                "analyze",
                Instant.parse("2026-08-04T00:00:00Z"),
                null,
                "Analyzing source files.",
                null
        ));

        ProjectStore restored = new ProjectStore(new PersistentStateStore(mapper, properties));
        AnalysisRun recovered = restored.findRun("interrupted-run").orElseThrow();

        assertThat(recovered.status()).isEqualTo("failed");
        assertThat(recovered.progress()).isEqualTo(100);
        assertThat(recovered.stage()).isEqualTo("failed");
        assertThat(recovered.completedAt()).isNotNull();
        assertThat(recovered.message()).contains("interrupted by application restart");
        assertThat(restored.findProject(project.id()).orElseThrow().status()).isEqualTo("failed");

        ProjectStore restoredAgain = new ProjectStore(new PersistentStateStore(mapper, properties));
        assertThat(restoredAgain.findRun("interrupted-run").orElseThrow().completedAt())
                .isEqualTo(recovered.completedAt());
    }

    @Test
    void persistentProjectStoreDoesNotRetainASecondAnalyzerCacheCopy() {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        StateProperties properties = new StateProperties(
                true,
                stateDirectory.toString(),
                true,
                2,
                8_000_000
        );
        PersistentStateStore files = new PersistentStateStore(mapper, properties);
        ProjectStore store = new ProjectStore(files);
        Project project = project("cache-boundary");
        store.save(project, null);
        AnalysisCacheState first = cache(project.id(), project.sourcePath());
        store.saveAnalysisCache(first);
        assertThat(store.findAnalysisCache(project.id())).contains(first);

        AnalysisCacheState refreshed = new AnalysisCacheState(
                PersistentStateStore.SCHEMA_VERSION,
                project.id(),
                project.sourcePath(),
                new SourceManifest("refreshed-manifest", Map.of()),
                Map.of(),
                Instant.parse("2026-08-02T00:00:00Z")
        );
        files.saveAnalysisCache(refreshed);

        assertThat(store.findAnalysisCache(project.id())).contains(refreshed);
    }

    @Test
    void restoresFindingAndRelationReviewDecisionsFromLocalState() {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        StateProperties properties = new StateProperties(
                true,
                stateDirectory.toString(),
                true,
                2,
                8_000_000
        );
        ProjectStore first = new ProjectStore(new PersistentStateStore(mapper, properties));
        Project project = project("review-project");
        first.save(project, null);
        Instant updatedAt = Instant.parse("2026-08-09T12:00:00Z");
        Instant expiresAt = updatedAt.plusSeconds(86_400);
        first.saveFindingReviews(new FindingReviewState(
                PersistentStateStore.SCHEMA_VERSION,
                project.id(),
                Map.of("finding:cycle", new FindingReview(
                        "finding:cycle",
                        FindingReviewStatus.SUPPRESSED,
                        "Accepted during migration.",
                        updatedAt,
                        expiresAt
                ))
        ));
        first.saveRelationReviews(new RelationReviewState(
                PersistentStateStore.SCHEMA_VERSION,
                project.id(),
                Map.of("edge:inferred", new RelationReview(
                        "edge:inferred",
                        RelationReviewDecision.CONFIRMED,
                        "Verified against the schema owner.",
                        updatedAt,
                        null
                ))
        ));

        ProjectStore restored = new ProjectStore(new PersistentStateStore(mapper, properties));

        assertThat(restored.findFindingReviews(project.id()).orElseThrow().reviews())
                .containsEntry("finding:cycle", new FindingReview(
                        "finding:cycle",
                        FindingReviewStatus.SUPPRESSED,
                        "Accepted during migration.",
                        updatedAt,
                        expiresAt
                ));
        assertThat(restored.findRelationReviews(project.id()).orElseThrow().reviews())
                .containsEntry("edge:inferred", new RelationReview(
                        "edge:inferred",
                        RelationReviewDecision.CONFIRMED,
                        "Verified against the schema owner.",
                        updatedAt,
                        null
                ));
    }

    private Project project(String id) {
        return new Project(
                id,
                "project",
                "local fixture",
                stateDirectory.resolve("source").toString(),
                List.of("Auto-detect"),
                null,
                "not_analyzed",
                null,
                0,
                0,
                List.of("local")
        );
    }

    private AnalysisSnapshot snapshot(String id, String projectId) {
        return new AnalysisSnapshot(
                id,
                projectId,
                AnalysisStatus.COMPLETED,
                Instant.parse("2026-08-01T00:00:00Z"),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                new Coverage(1, 1, 0, 0, 0, 1, 1, 0, 100),
                List.of(),
                List.of()
        );
    }

    private AnalysisCacheState cache(String projectId, String sourcePath) {
        SourceManifest manifest = new SourceManifest(
                "manifest",
                Map.of("src/App.java", new SourceFileFingerprint("hash", 10, 1))
        );
        CachedAnalyzerResult analyzer = new CachedAnalyzerResult(
                "analyzer",
                "1",
                "input",
                true,
                1,
                "detected",
                AnalysisContribution.empty(),
                Instant.parse("2026-08-01T00:00:00Z")
        );
        return new AnalysisCacheState(
                PersistentStateStore.SCHEMA_VERSION,
                projectId,
                sourcePath,
                manifest,
                Map.of(analyzer.analyzerId(), analyzer),
                Instant.parse("2026-08-01T00:00:00Z")
        );
    }
}
