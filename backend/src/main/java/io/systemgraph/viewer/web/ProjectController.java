package io.systemgraph.viewer.web;

import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.ProjectModels.AnalysisRun;
import io.systemgraph.viewer.domain.ProjectModels.CreateProjectRequest;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.repository.ProjectStore;
import io.systemgraph.viewer.service.AnalysisService;
import io.systemgraph.viewer.service.GraphQueryService.Direction;
import io.systemgraph.viewer.service.GraphQueryService.Query;
import io.systemgraph.viewer.service.GraphQueryService.RelationScope;
import io.systemgraph.viewer.service.ProjectService;
import io.systemgraph.viewer.service.RuntimeEvidenceService;
import io.systemgraph.viewer.domain.RuntimeEvidenceModels.RuntimeEvidenceBatch;
import io.systemgraph.viewer.domain.RuntimeEvidenceModels.RuntimeIngestResult;
import io.systemgraph.viewer.web.WorkspaceViewFactory.GraphQueryView;
import io.systemgraph.viewer.web.WorkspaceViewFactory.WorkspaceSnapshotView;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api")
public class ProjectController {
    private final ProjectService projectService;
    private final AnalysisService analysisService;
    private final ProjectStore store;
    private final WorkspaceViewFactory viewFactory;
    private final RuntimeEvidenceService runtimeEvidenceService;

    public ProjectController(
            ProjectService projectService,
            AnalysisService analysisService,
            ProjectStore store,
            WorkspaceViewFactory viewFactory,
            RuntimeEvidenceService runtimeEvidenceService
    ) {
        this.projectService = projectService;
        this.analysisService = analysisService;
        this.store = store;
        this.viewFactory = viewFactory;
        this.runtimeEvidenceService = runtimeEvidenceService;
    }

    @GetMapping("/projects")
    public List<Project> projects() {
        return projectService.findAll();
    }

    @PostMapping("/projects")
    @ResponseStatus(HttpStatus.CREATED)
    public Project create(@Valid @RequestBody CreateProjectRequest request) {
        Project project = projectService.create(request);
        analysisService.start(project.id());
        return project;
    }

    @GetMapping("/projects/{projectId}")
    public Project project(@PathVariable String projectId) {
        return projectService.find(projectId);
    }

    @DeleteMapping("/projects/{projectId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String projectId) {
        projectService.delete(projectId);
        analysisService.cancel(projectId);
    }

    @GetMapping("/projects/{projectId}/snapshot")
    public WorkspaceSnapshotView snapshot(@PathVariable String projectId) {
        Project project = projectService.find(projectId);
        AnalysisSnapshot snapshot = requiredSnapshot(projectId);
        return viewFactory.create(project, snapshot, store.findRunsForProject(projectId));
    }

    @GetMapping("/projects/{projectId}/graph")
    public GraphQueryView graph(
            @PathVariable String projectId,
            @RequestParam(defaultValue = "") String query,
            @RequestParam(defaultValue = "") String layers,
            @RequestParam(defaultValue = "ALL") String derivation,
            @RequestParam(defaultValue = "0") double minimumConfidence,
            @RequestParam(defaultValue = "6") int depth,
            @RequestParam(defaultValue = "72") int limit,
            @RequestParam(defaultValue = "") String rootId,
            @RequestParam(defaultValue = "AUTO") String direction,
            @RequestParam(defaultValue = "FLOW") String relationScope
    ) {
        Set<String> layerSet = Arrays.stream(layers.split(","))
                .map(String::strip)
                .filter(value -> !value.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        return viewFactory.graph(
                requiredSnapshot(projectId),
                new Query(
                        query,
                        layerSet,
                        derivation,
                        minimumConfidence,
                        depth,
                        limit,
                        rootId,
                        Direction.parse(direction),
                        RelationScope.parse(relationScope)
                )
        );
    }

    @PostMapping({"/projects/{projectId}/analyses", "/projects/{projectId}/analyze"})
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Object> analyze(@PathVariable String projectId) {
        AnalysisRun run = analysisService.start(projectId);
        return Map.of(
                "runId", run.id(),
                "status", run.status(),
                "statusUrl", "/api/analysis-runs/" + run.id()
        );
    }

    @PostMapping("/projects/{projectId}/runtime-evidence")
    public RuntimeIngestResult runtimeEvidence(
            @PathVariable String projectId,
            @RequestBody RuntimeEvidenceBatch batch
    ) {
        RuntimeEvidenceService.IngestOutcome outcome = runtimeEvidenceService.ingest(projectId, batch);
        AnalysisSnapshot snapshot = outcome.duplicate()
                ? requiredSnapshot(projectId)
                : analysisService.applyRuntimeEvidence(projectId);
        return new RuntimeIngestResult(
                outcome.batchId(),
                outcome.duplicate(),
                outcome.acceptedRelations(),
                outcome.storedRelations(),
                snapshot.id()
        );
    }

    @GetMapping("/analysis-runs/{runId}")
    public AnalysisRun run(@PathVariable String runId) {
        return store.findRun(runId)
                .orElseThrow(() -> new IllegalArgumentException("Analysis run not found."));
    }

    private AnalysisSnapshot requiredSnapshot(String projectId) {
        return store.findSnapshot(projectId)
                .orElseThrow(() -> new IllegalStateException(
                        "Analysis snapshot is not ready. Wait for the active analysis to finish."
                ));
    }
}
