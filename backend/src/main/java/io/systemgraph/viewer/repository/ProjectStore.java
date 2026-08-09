package io.systemgraph.viewer.repository;

import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.AnalysisCacheModels.AnalysisCacheState;
import io.systemgraph.viewer.domain.ProjectModels.AnalysisRun;
import io.systemgraph.viewer.domain.ProjectModels.DatabaseInput;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.domain.FindingReviewModels.FindingReviewState;
import io.systemgraph.viewer.domain.RelationReviewModels.RelationReviewState;
import io.systemgraph.viewer.repository.PersistentStateStore.StateIndex;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Repository
public class ProjectStore {
    private final Map<String, Registration> projects = new ConcurrentHashMap<>();
    private final Map<String, AnalysisSnapshot> latestSnapshots = new ConcurrentHashMap<>();
    /** Only used by the non-persistent test/development store. */
    private final Map<String, AnalysisSnapshot> snapshotsById = new ConcurrentHashMap<>();
    private final Map<String, String> snapshotProjectIds = new ConcurrentHashMap<>();
    private final Map<String, AnalysisRun> runs = new ConcurrentHashMap<>();
    private final Map<String, AnalysisCacheState> analysisCaches = new ConcurrentHashMap<>();
    private final Map<String, FindingReviewState> findingReviews = new ConcurrentHashMap<>();
    private final Map<String, RelationReviewState> relationReviews = new ConcurrentHashMap<>();
    private final Set<String> deletedProjectIds = ConcurrentHashMap.newKeySet();
    private final PersistentStateStore persistentState;

    public ProjectStore() {
        this.persistentState = null;
    }

    @Autowired
    public ProjectStore(PersistentStateStore persistentState) {
        this.persistentState = persistentState;
        restore();
    }

    public synchronized void save(Project project, DatabaseInput database) {
        if (deletedProjectIds.contains(project.id())) {
            return;
        }
        projects.compute(project.id(), (ignored, current) ->
                new Registration(project, database != null ? database : current == null ? null : current.database())
        );
        persistIndex();
    }

    /** Replaces mutable project settings, including an intentional database disconnection. */
    public synchronized void replaceRegistration(Project project, DatabaseInput database) {
        if (deletedProjectIds.contains(project.id()) || !projects.containsKey(project.id())) {
            return;
        }
        projects.put(project.id(), new Registration(project, database));
        persistIndex();
    }

    public List<Project> findProjects() {
        return projects.values().stream()
                .map(Registration::project)
                .sorted(Comparator.comparing(Project::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    public Optional<Registration> findRegistration(String projectId) {
        return Optional.ofNullable(projects.get(projectId));
    }

    public Optional<Project> findProject(String projectId) {
        return findRegistration(projectId).map(Registration::project);
    }

    public Optional<Registration> findRegistrationBySourcePath(String sourcePath) {
        return projects.values().stream()
                .filter(registration -> registration.project().sourcePath().equals(sourcePath))
                .findFirst();
    }

    public synchronized void saveSnapshot(AnalysisSnapshot snapshot) {
        if (deletedProjectIds.contains(snapshot.projectId())) {
            return;
        }
        latestSnapshots.put(snapshot.projectId(), snapshot);
        snapshotProjectIds.put(snapshot.id(), snapshot.projectId());
        if (persistentState == null) {
            snapshotsById.put(snapshot.id(), snapshot);
        }
        if (persistentState != null) {
            persistentState.saveSnapshot(snapshot);
            persistentState.retainedSnapshotIds(snapshot.projectId())
                    .ifPresent(retained -> snapshotProjectIds.entrySet().removeIf(entry ->
                            entry.getValue().equals(snapshot.projectId())
                                    && !retained.contains(entry.getKey())
                    ));
        }
        persistIndex();
    }

    public Optional<AnalysisSnapshot> findSnapshot(String projectId) {
        return Optional.ofNullable(latestSnapshots.get(projectId));
    }

    public Optional<AnalysisSnapshot> findSnapshotById(String snapshotId) {
        Optional<AnalysisSnapshot> latest = latestSnapshots.values().stream()
                .filter(snapshot -> snapshot.id().equals(snapshotId))
                .findFirst();
        if (latest.isPresent()) {
            return latest;
        }
        AnalysisSnapshot inMemory = snapshotsById.get(snapshotId);
        if (inMemory != null || persistentState == null) {
            return Optional.ofNullable(inMemory);
        }
        String projectId = snapshotProjectIds.get(snapshotId);
        return projectId == null
                ? Optional.empty()
                : persistentState.loadSnapshot(projectId, snapshotId);
    }

    public synchronized void saveRun(AnalysisRun run) {
        if (deletedProjectIds.contains(run.projectId())) {
            return;
        }
        runs.put(run.id(), run);
        persistIndex();
    }

    public Optional<AnalysisRun> findRun(String runId) {
        return Optional.ofNullable(runs.get(runId));
    }

    public List<AnalysisRun> findRunsForProject(String projectId) {
        return runs.values().stream()
                .filter(run -> run.projectId().equals(projectId))
                .sorted(Comparator.comparing(AnalysisRun::startedAt).reversed())
                .toList();
    }

    public Optional<FindingReviewState> findFindingReviews(String projectId) {
        FindingReviewState cached = findingReviews.get(projectId);
        if (cached != null || persistentState == null) {
            return Optional.ofNullable(cached);
        }
        Optional<FindingReviewState> loaded = persistentState.loadFindingReviews(projectId);
        loaded.ifPresent(state -> findingReviews.put(projectId, state));
        return loaded;
    }

    public synchronized void saveFindingReviews(FindingReviewState state) {
        if (deletedProjectIds.contains(state.projectId())) {
            return;
        }
        findingReviews.put(state.projectId(), state);
        if (persistentState != null) {
            persistentState.saveFindingReviews(state);
        }
    }

    public Optional<RelationReviewState> findRelationReviews(String projectId) {
        RelationReviewState cached = relationReviews.get(projectId);
        if (cached != null || persistentState == null) {
            return Optional.ofNullable(cached);
        }
        Optional<RelationReviewState> loaded = persistentState.loadRelationReviews(projectId);
        loaded.ifPresent(state -> relationReviews.put(projectId, state));
        return loaded;
    }

    public synchronized void saveRelationReviews(RelationReviewState state) {
        if (deletedProjectIds.contains(state.projectId())) {
            return;
        }
        relationReviews.put(state.projectId(), state);
        if (persistentState != null) {
            persistentState.saveRelationReviews(state);
        }
    }

    public synchronized boolean deleteProject(String projectId) {
        Registration removed = projects.remove(projectId);
        if (removed == null) {
            return false;
        }
        deletedProjectIds.add(projectId);
        latestSnapshots.remove(projectId);
        snapshotsById.entrySet().removeIf(entry -> entry.getValue().projectId().equals(projectId));
        snapshotProjectIds.entrySet().removeIf(entry -> entry.getValue().equals(projectId));
        runs.entrySet().removeIf(entry -> entry.getValue().projectId().equals(projectId));
        analysisCaches.remove(projectId);
        findingReviews.remove(projectId);
        relationReviews.remove(projectId);
        if (persistentState != null) {
            persistentState.deleteProject(projectId);
        }
        persistIndex();
        return true;
    }

    public Optional<AnalysisCacheState> findAnalysisCache(String projectId) {
        return persistentState == null
                ? Optional.ofNullable(analysisCaches.get(projectId))
                : persistentState.loadAnalysisCache(projectId);
    }

    public void saveAnalysisCache(AnalysisCacheState state) {
        if (deletedProjectIds.contains(state.projectId())) {
            return;
        }
        if (persistentState == null) {
            analysisCaches.put(state.projectId(), state);
        } else {
            persistentState.saveAnalysisCache(state);
        }
    }

    public boolean incrementalAnalysisEnabled() {
        return persistentState != null && persistentState.incrementalEnabled();
    }

    public List<String> drainPersistenceWarnings() {
        return persistentState == null ? List.of() : persistentState.drainWarnings();
    }

    private void restore() {
        StateIndex state = persistentState.loadIndex().orElseGet(StateIndex::empty);
        state.projects().forEach(project -> projects.put(project.id(), new Registration(project, null)));
        state.runs().forEach(run -> runs.put(run.id(), run));
        snapshotProjectIds.putAll(state.snapshotProjectIds());
        state.latestSnapshotIds().forEach((projectId, snapshotId) -> {
            persistentState.loadSnapshot(projectId, snapshotId)
                    .ifPresent(snapshot -> latestSnapshots.put(projectId, snapshot));
        });
        recoverInterruptedAnalyses();
    }

    private void recoverInterruptedAnalyses() {
        Instant recoveredAt = Instant.now();
        Set<String> interruptedProjectIds = new LinkedHashSet<>();
        runs.replaceAll((runId, run) -> {
            if (!Set.of("queued", "running").contains(run.status())) {
                return run;
            }
            interruptedProjectIds.add(run.projectId());
            return run.update(
                    "failed",
                    100,
                    "failed",
                    "Analysis was interrupted by application restart.",
                    recoveredAt,
                    run.snapshotId()
            );
        });
        interruptedProjectIds.forEach(projectId ->
                projects.computeIfPresent(projectId, (ignored, registration) -> {
                    Project project = registration.project();
                    return new Registration(project.withAnalysis(
                            "failed",
                            project.lastAnalyzedAt(),
                            project.healthScore(),
                            project.nodeCount(),
                            project.relationCount()
                    ), registration.database());
                })
        );
        if (!interruptedProjectIds.isEmpty()) {
            persistIndex();
        }
    }

    private void persistIndex() {
        if (persistentState == null) {
            return;
        }
        Map<String, String> latest = new ConcurrentHashMap<>();
        latestSnapshots.forEach((projectId, snapshot) -> latest.put(projectId, snapshot.id()));
        persistentState.saveIndex(new StateIndex(
                PersistentStateStore.SCHEMA_VERSION,
                findProjects(),
                runs.values().stream()
                        .sorted(Comparator.comparing(AnalysisRun::startedAt))
                        .toList(),
                Map.copyOf(latest),
                Map.copyOf(snapshotProjectIds)
        ));
    }

    public record Registration(Project project, DatabaseInput database) {
    }
}
