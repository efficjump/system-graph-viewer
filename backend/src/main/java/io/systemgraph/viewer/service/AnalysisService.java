package io.systemgraph.viewer.service;

import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalysisContribution;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalyzerDescriptor;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.DatabaseIntrospector;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.Detection;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalysisContext;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalyzer;
import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.GraphModels.AnalysisStatus;
import io.systemgraph.viewer.domain.GraphModels.AnalyzerRun;
import io.systemgraph.viewer.domain.GraphModels.ColumnInfo;
import io.systemgraph.viewer.domain.GraphModels.Coverage;
import io.systemgraph.viewer.domain.GraphModels.Diagnostic;
import io.systemgraph.viewer.domain.GraphModels.DiagnosticSeverity;
import io.systemgraph.viewer.domain.GraphModels.FeatureInfo;
import io.systemgraph.viewer.domain.GraphModels.Finding;
import io.systemgraph.viewer.domain.GraphModels.FlowInfo;
import io.systemgraph.viewer.domain.GraphModels.FlowStep;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.domain.GraphModels.RelationInfo;
import io.systemgraph.viewer.domain.GraphModels.TableInfo;
import io.systemgraph.viewer.domain.AnalysisCacheModels.AnalysisCacheState;
import io.systemgraph.viewer.domain.AnalysisCacheModels.CachedAnalyzerResult;
import io.systemgraph.viewer.domain.AnalysisCacheModels.SourceDelta;
import io.systemgraph.viewer.domain.AnalysisCacheModels.SourceManifest;
import io.systemgraph.viewer.domain.OperationsModels.AnalysisCommandView;
import io.systemgraph.viewer.domain.OperationsModels.AnalysisQueueItem;
import io.systemgraph.viewer.domain.OperationsModels.AnalysisQueueView;
import io.systemgraph.viewer.service.RuntimeEvidenceService.MergeResult;
import io.systemgraph.viewer.domain.ProjectModels.AnalysisRun;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.repository.ProjectStore;
import io.systemgraph.viewer.repository.ProjectStore.Registration;
import io.systemgraph.viewer.repository.PersistentStateStore;
import io.systemgraph.viewer.finding.FindingEngine;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.stream.Collectors;

import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.CALLS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.CALLS_API;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.EXECUTES;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.READS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.ROUTES_TO;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.WRITES;
import static io.systemgraph.viewer.domain.GraphModels.Derivations.STATIC_ANALYSIS;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.ENDPOINT;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.CLIENT_REQUEST;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.TABLE;

@Service
public class AnalysisService {
    private static final Set<String> ACTIVE_RUN_STATUSES = Set.of("queued", "running");

    private static final Set<String> FLOW_EDGE_TYPES = Set.of(
            ROUTES_TO,
            CALLS_API,
            CALLS,
            EXECUTES,
            READS,
            WRITES
    );

    private final ProjectStore store;
    private final SourcePathPolicy pathPolicy;
    private final SourceManifestService manifestService;
    private final RuntimeEvidenceService runtimeEvidenceService;
    private final FindingEngine findingEngine;
    private final List<SourceAnalyzer> sourceAnalyzers;
    private final List<DatabaseIntrospector> databaseIntrospectors;
    private final AsyncTaskExecutor executor;
    private final Map<String, ActiveAnalysis> activeAnalyses = new HashMap<>();

    public AnalysisService(
            ProjectStore store,
            SourcePathPolicy pathPolicy,
            SourceManifestService manifestService,
            RuntimeEvidenceService runtimeEvidenceService,
            FindingEngine findingEngine,
            List<SourceAnalyzer> sourceAnalyzers,
            List<DatabaseIntrospector> databaseIntrospectors,
            AsyncTaskExecutor analysisTaskExecutor
    ) {
        this.store = store;
        this.pathPolicy = pathPolicy;
        this.manifestService = manifestService;
        this.runtimeEvidenceService = runtimeEvidenceService;
        this.findingEngine = findingEngine;
        this.sourceAnalyzers = List.copyOf(sourceAnalyzers);
        this.databaseIntrospectors = List.copyOf(databaseIntrospectors);
        this.executor = analysisTaskExecutor;
    }

    public AnalysisRun start(String projectId) {
        Registration registration = store.findRegistration(projectId)
                .orElseThrow(() -> new IllegalArgumentException("Project not found."));
        AnalysisRun queued;
        ActiveAnalysis active;
        synchronized (activeAnalyses) {
            ActiveAnalysis current = activeAnalyses.get(projectId);
            if (current != null && !current.future().isDone()) {
                return store.findRun(current.runId())
                        .orElseThrow(() -> new IllegalStateException("Active analysis run disappeared."));
            }
            if (current != null) {
                activeAnalyses.remove(projectId, current);
            }
            queued = newRun(projectId, "queued", 0, "queued", "Analysis is queued.");
            store.saveRun(queued);
            markProjectRunning(registration);
            active = new ActiveAnalysis(
                    projectId,
                    queued.id(),
                    new CompletableFuture<>()
            );
            activeAnalyses.put(projectId, active);
        }
        try {
            Future<?> task = executor.submit(() -> {
                try {
                    executeActive(active, registration);
                } catch (Throwable ignored) {
                    // The run and shared future already contain the failure state.
                }
            });
            active.attachTask(task);
        } catch (RuntimeException exception) {
            synchronized (activeAnalyses) {
                activeAnalyses.remove(projectId, active);
            }
            updateRun(
                    queued.id(), "failed", 100, "failed",
                    safeMessage(exception), Instant.now(), null
            );
            active.future().completeExceptionally(exception);
            throw exception;
        }
        return queued;
    }

    public void cancel(String projectId) {
        ActiveAnalysis active;
        synchronized (activeAnalyses) {
            active = activeAnalyses.remove(projectId);
        }
        if (active != null) {
            active.requestCancellation("The project was deleted.");
            try {
                markCancelled(active.runId(), "Analysis was cancelled because the project was deleted.");
            } catch (IllegalStateException ignored) {
                // A run that crossed the completion boundary no longer needs cancellation.
            }
        }
    }

    public AnalysisCommandView cancelRun(String runId) {
        AnalysisRun run = store.findRun(runId)
                .orElseThrow(() -> new IllegalArgumentException("Analysis run not found."));
        synchronized (activeAnalyses) {
            ActiveAnalysis active = activeAnalyses.get(run.projectId());
            AnalysisRun current = store.findRun(runId)
                    .orElseThrow(() -> new IllegalArgumentException("Analysis run not found."));
            if (active == null
                    || !active.runId().equals(runId)
                    || active.future().isDone()
                    || !isActiveRunStatus(current.status())) {
                throw new IllegalStateException("The analysis run is no longer active.");
            }
            active.requestCancellation("Analysis cancellation was requested.");
            try {
                AnalysisRun cancelled = markCancelled(runId, "Analysis was cancelled by the user.");
                return command(cancelled);
            } finally {
                activeAnalyses.remove(run.projectId(), active);
            }
        }
    }

    public AnalysisCommandView retry(String runId) {
        AnalysisRun previous = store.findRun(runId)
                .orElseThrow(() -> new IllegalArgumentException("Analysis run not found."));
        if (isActiveRunStatus(previous.status())) {
            throw new IllegalStateException("An active analysis run cannot be retried.");
        }
        return command(start(previous.projectId()));
    }

    public AnalysisQueueView queue() {
        List<AnalysisRun> runs;
        synchronized (activeAnalyses) {
            runs = activeAnalyses.values().stream()
                    .map(active -> store.findRun(active.runId()).orElse(null))
                    .filter(java.util.Objects::nonNull)
                    .filter(run -> isActiveRunStatus(run.status()))
                    .sorted(Comparator.comparing(AnalysisRun::startedAt))
                    .toList();
        }
        int queuedPosition = 0;
        List<AnalysisQueueItem> items = new ArrayList<>();
        for (AnalysisRun run : runs) {
            int position = "queued".equals(run.status()) ? ++queuedPosition : 0;
            String projectName = store.findProject(run.projectId())
                    .map(Project::name)
                    .orElse("Deleted project");
            items.add(new AnalysisQueueItem(
                    run.id(),
                    run.projectId(),
                    projectName,
                    run.status(),
                    run.progress(),
                    run.stage(),
                    run.startedAt(),
                    position,
                    true
            ));
        }
        int activeCount = (int) runs.stream().filter(run -> "running".equals(run.status())).count();
        return new AnalysisQueueView(
                Instant.now(),
                executorCapacity(),
                activeCount,
                queuedPosition,
                items
        );
    }

    public AnalysisSnapshot analyzeNow(String projectId) {
        Registration registration = store.findRegistration(projectId)
                .orElseThrow(() -> new IllegalArgumentException("Project not found."));
        AnalysisSnapshot available = store.findSnapshot(projectId).orElse(null);
        if (available != null) {
            return available;
        }

        ActiveAnalysis active;
        boolean executeHere = false;
        synchronized (activeAnalyses) {
            available = store.findSnapshot(projectId).orElse(null);
            if (available != null) {
                return available;
            }
            active = activeAnalyses.get(projectId);
            if (active == null || active.future().isDone()) {
                AnalysisRun running = newRun(
                        projectId, "running", 1, "scan", "Analysis started."
                );
                store.saveRun(running);
                markProjectRunning(registration);
                active = new ActiveAnalysis(
                        projectId,
                        running.id(),
                        new CompletableFuture<>()
                );
                activeAnalyses.put(projectId, active);
                executeHere = true;
            }
        }
        return executeHere
                ? executeActive(active, registration)
                : await(active);
    }

    /** Runs a new synchronous analysis even when a previous snapshot is already available. */
    public AnalysisSnapshot refreshNow(String projectId) {
        Registration registration = store.findRegistration(projectId)
                .orElseThrow(() -> new IllegalArgumentException("Project not found."));
        ActiveAnalysis active;
        boolean executeHere = false;
        synchronized (activeAnalyses) {
            active = activeAnalyses.get(projectId);
            if (active == null || active.future().isDone()) {
                AnalysisRun running = newRun(
                        projectId, "running", 1, "scan", "Analysis refresh started."
                );
                store.saveRun(running);
                markProjectRunning(registration);
                active = new ActiveAnalysis(projectId, running.id(), new CompletableFuture<>());
                activeAnalyses.put(projectId, active);
                executeHere = true;
            }
        }
        return executeHere ? executeActive(active, registration) : await(active);
    }

    public AnalysisSnapshot applyRuntimeEvidence(String projectId) {
        Registration registration = store.findRegistration(projectId)
                .orElseThrow(() -> new IllegalArgumentException("Project not found."));
        synchronized (activeAnalyses) {
            ActiveAnalysis active = activeAnalyses.get(projectId);
            if (active != null && !active.future().isDone()) {
                throw new IllegalStateException(
                        "Wait for the active source analysis before applying runtime evidence."
                );
            }
        }
        AnalysisSnapshot current = store.findSnapshot(projectId)
                .orElseThrow(() -> new IllegalStateException("Analysis snapshot is not ready."));
        Map<String, GraphNode> nodes = new LinkedHashMap<>();
        current.nodes().forEach(node -> nodes.put(node.id(), node));
        Map<String, GraphEdge> edges = new LinkedHashMap<>();
        current.edges().forEach(edge -> edges.put(edge.id(), edge));
        List<Diagnostic> diagnostics = current.diagnostics().stream()
                .filter(item -> !"RUNTIME_EVIDENCE_STALE".equals(item.code()))
                .collect(Collectors.toCollection(ArrayList::new));
        MergeResult runtimeMerge = runtimeEvidenceService.apply(projectId, nodes, edges);
        diagnostics.addAll(runtimeMerge.diagnostics());
        List<FlowInfo> flows = buildFlows(nodes, edges);
        List<FeatureInfo> features = buildFeatures(flows, nodes, edges);
        FindingEngine.Result findingResult = findingEngine.evaluate(
                List.copyOf(nodes.values()),
                List.copyOf(edges.values()),
                current.tables(),
                diagnostics
        );
        diagnostics.addAll(findingResult.diagnostics());
        List<AnalyzerRun> analyzerRuns = current.analyzerRuns().stream()
                .filter(run -> !runtimeEvidenceService.descriptor().id().equals(run.analyzerId()))
                .collect(Collectors.toCollection(ArrayList::new));
        boolean previouslyObserved = current.analyzerRuns().stream()
                .anyMatch(run -> runtimeEvidenceService.descriptor().id().equals(run.analyzerId()));
        if (runtimeMerge.appliedRelations() > 0) {
            analyzerRuns.add(new AnalyzerRun(
                    runtimeEvidenceService.descriptor().id(),
                    "completed",
                    true,
                    1,
                    0,
                    runtimeMerge.appliedRelations(),
                    0
            ));
        }
        Coverage previousCoverage = current.coverage();
        Coverage coverage = runtimeMerge.appliedRelations() > 0 && !previouslyObserved
                ? new Coverage(
                        previousCoverage.filesDiscovered(),
                        previousCoverage.filesAnalyzed(),
                        previousCoverage.endpointsDetected(),
                        previousCoverage.sqlStatementsDetected(),
                        previousCoverage.tablesDetected(),
                        previousCoverage.analyzersDetected() + 1,
                        previousCoverage.analyzersSucceeded() + 1,
                        previousCoverage.analyzersFailed(),
                        previousCoverage.percentage(),
                        previousCoverage.filesUnsupported(),
                        previousCoverage.analyzersAvailable() + 1,
                        previousCoverage.sourceKinds()
                )
                : previousCoverage;
        AnalysisSnapshot updated = new AnalysisSnapshot(
                UUID.randomUUID().toString(),
                projectId,
                current.status(),
                Instant.now(),
                List.copyOf(nodes.values()),
                List.copyOf(edges.values()),
                current.tables(),
                flows,
                features,
                findingResult.findings(),
                coverage,
                List.copyOf(diagnostics),
                List.copyOf(analyzerRuns),
                current.timingsMillis()
        );
        store.saveSnapshot(updated);
        Project project = registration.project();
        store.save(project.withAnalysis(
                updated.status().name().toLowerCase(Locale.ROOT),
                updated.generatedAt(),
                project.healthScore(),
                updated.nodes().size(),
                updated.edges().size()
        ), registration.database());
        return updated;
    }

    private AnalysisRun newRun(
            String projectId,
            String status,
            int progress,
            String stage,
            String message
    ) {
        return new AnalysisRun(
                UUID.randomUUID().toString(),
                projectId,
                status,
                progress,
                stage,
                Instant.now(),
                null,
                message,
                null
        );
    }

    private void markProjectRunning(Registration registration) {
        Project project = registration.project();
        store.save(
                project.withAnalysis(
                        "running",
                        project.lastAnalyzedAt(),
                        project.healthScore(),
                        project.nodeCount(),
                        project.relationCount()
                ),
                registration.database()
        );
    }

    private AnalysisSnapshot executeActive(
            ActiveAnalysis active,
            Registration registration
    ) {
        try {
            AnalysisSnapshot snapshot = analyze(active, registration);
            active.future().complete(snapshot);
            return snapshot;
        } catch (Throwable failure) {
            active.future().completeExceptionally(failure);
            if (failure instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            if (failure instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("Analysis failed.", failure);
        } finally {
            synchronized (activeAnalyses) {
                activeAnalyses.remove(active.projectId(), active);
            }
        }
    }

    private AnalysisSnapshot await(ActiveAnalysis active) {
        try {
            return active.future().join();
        } catch (CompletionException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new IllegalStateException("Analysis failed.", cause);
        }
    }

    private AnalysisSnapshot analyze(ActiveAnalysis active, Registration registration) {
        String runId = active.runId();
        long overallStart = System.nanoTime();
        Instant started = store.findRun(runId).map(AnalysisRun::startedAt).orElseGet(Instant::now);
        checkCancellation(active);
        updateRun(runId, "running", 5, "scan", "Discovering source artifacts.", null, null);
        Map<String, Long> timings = new LinkedHashMap<>();
        List<Diagnostic> diagnostics = new ArrayList<>();
        List<AnalyzerRun> analyzerRuns = new ArrayList<>();
        Map<String, GraphNode> nodes = new LinkedHashMap<>();
        Map<String, GraphEdge> edges = new LinkedHashMap<>();
        Map<String, TableInfo> tables = new LinkedHashMap<>();
        Set<String> analyzedFiles = new LinkedHashSet<>();
        int sqlStatements = 0;
        int succeeded = 0;
        int failed = 0;
        int detected = 0;
        int sourceDetected = 0;

        try {
            checkCancellation(active);
            long scanStart = System.nanoTime();
            addPersistenceDiagnostics(diagnostics);
            Path root = pathPolicy.validateRoot(registration.project().sourcePath());
            SourceAnalysisContext context = pathPolicy.createContext(root);
            SourceManifest manifest = manifestService.create(context);
            checkCancellation(active);
            AnalysisCacheState previousCache = store.findAnalysisCache(registration.project().id())
                    .filter(cache -> root.toString().equals(cache.sourcePath()))
                    .orElse(null);
            SourceDelta sourceDelta = manifestService.diff(
                    previousCache == null ? null : previousCache.manifest(),
                    manifest
            );
            Map<String, CachedAnalyzerResult> previousAnalyzerResults = previousCache == null
                    ? Map.of()
                    : previousCache.analyzers();
            Map<String, CachedAnalyzerResult> nextAnalyzerResults = new LinkedHashMap<>();
            int reusedSourceAnalyzers = 0;
            Set<String> codePaths = context.files().stream()
                    .filter(pathPolicy::isCodeFile)
                    .map(context::relative)
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            Map<String, Integer> sourceKinds = context.files().stream()
                    .filter(pathPolicy::isCodeFile)
                    .collect(Collectors.groupingBy(
                            pathPolicy::extension,
                            LinkedHashMap::new,
                            Collectors.summingInt(ignored -> 1)
                    ));
            Set<String> supportedCodePaths = new LinkedHashSet<>();
            List<SourceAnalyzer> enabledSourceAnalyzers = sourceAnalyzers.stream()
                    .filter(analyzer -> analyzerEnabled(registration.project(), analyzer.descriptor()))
                    .toList();
            List<DatabaseIntrospector> enabledDatabaseIntrospectors = databaseIntrospectors.stream()
                    .filter(analyzer -> analyzerEnabled(registration.project(), analyzer.descriptor()))
                    .toList();
            int workItems = Math.max(
                    1,
                    enabledSourceAnalyzers.size() + (registration.database() == null ? 0 : 1)
            );
            int completedItems = 0;
            timings.put("sourceDiscovery", elapsedMillis(scanStart));
            if (enabledSourceAnalyzers.isEmpty()
                    && (registration.database() == null || enabledDatabaseIntrospectors.isEmpty())) {
                diagnostics.add(diagnostic(
                        DiagnosticSeverity.WARNING,
                        "ANALYZER_SELECTION_EMPTY",
                        "No installed analyzer matches the project selection.",
                        "analysis-orchestrator"
                ));
            }

            long sourceAnalysisStart = System.nanoTime();
            for (SourceAnalyzer analyzer : enabledSourceAnalyzers) {
                checkCancellation(active);
                long analyzerStart = System.nanoTime();
                AnalyzerDescriptor descriptor = analyzer.descriptor();
                SourceAnalysisContext analyzerContext = manifestService.select(context, analyzer::accepts);
                Set<String> analyzerInputPaths = analyzerContext.files().stream()
                        .map(analyzerContext::relative)
                        .collect(Collectors.toUnmodifiableSet());
                String inputFingerprint = manifestService.inputFingerprint(
                        manifest,
                        descriptor.id(),
                        descriptor.version(),
                        analyzerInputPaths::contains
                );
                CachedAnalyzerResult cached = previousAnalyzerResults.get(descriptor.id());
                if (store.incrementalAnalysisEnabled()
                        && cached != null
                        && descriptor.version().equals(cached.analyzerVersion())
                        && inputFingerprint.equals(cached.inputFingerprint())) {
                    AnalysisContribution contribution = cached.contribution();
                    merge(contribution, nodes, edges, tables, diagnostics);
                    analyzedFiles.addAll(contribution.analyzedFiles());
                    sqlStatements += contribution.sqlStatements();
                    if (cached.detected()) {
                        sourceDetected++;
                        detected++;
                        succeeded++;
                        supportedCodePaths.addAll(analyzerInputPaths.stream()
                                .filter(codePaths::contains)
                                .toList());
                        reusedSourceAnalyzers++;
                    }
                    nextAnalyzerResults.put(descriptor.id(), cached);
                    analyzerRuns.add(new AnalyzerRun(
                            descriptor.id(), cached.detected() ? "reused" : "skipped",
                            cached.detected(), cached.confidence(),
                            contribution.nodes().size(), contribution.edges().size(), elapsedMillis(analyzerStart)
                    ));
                    completedItems++;
                    checkCancellation(active);
                    updateRun(runId, "running", progress(completedItems, workItems), "analyze",
                            cached.detected()
                                    ? "Reused unchanged " + descriptor.name() + " analysis."
                                    : "Checked unchanged " + descriptor.name() + " inputs.",
                            null, null);
                    continue;
                }

                Detection detection;
                boolean detectionSucceeded = true;
                try {
                    detection = analyzer.detect(analyzerContext);
                } catch (RuntimeException exception) {
                    detectionSucceeded = false;
                    detection = new Detection(false, 0, "Detection failed.");
                    diagnostics.add(diagnostic(
                            DiagnosticSeverity.ERROR,
                            "ANALYZER_DETECTION_FAILED",
                            descriptor.id() + " detection failed: " + safeMessage(exception),
                            descriptor.id()
                    ));
                }
                if (!detection.detected()) {
                    analyzerRuns.add(new AnalyzerRun(
                            descriptor.id(), "skipped", false, detection.confidence(),
                            0, 0, elapsedMillis(analyzerStart)
                    ));
                    if (detectionSucceeded) {
                        nextAnalyzerResults.put(descriptor.id(), new CachedAnalyzerResult(
                                descriptor.id(),
                                descriptor.version(),
                                inputFingerprint,
                                false,
                                detection.confidence(),
                                detection.reason(),
                                AnalysisContribution.empty(),
                                Instant.now()
                        ));
                    }
                    completedItems++;
                    checkCancellation(active);
                    updateRun(runId, "running", progress(completedItems, workItems), "analyze",
                            "Checked " + descriptor.name() + ".", null, null);
                    continue;
                }
                sourceDetected++;
                detected++;
                supportedCodePaths.addAll(analyzerInputPaths.stream()
                        .filter(codePaths::contains)
                        .toList());
                try {
                    AnalysisContribution contribution = analyzer.analyze(analyzerContext);
                    merge(contribution, nodes, edges, tables, diagnostics);
                    analyzedFiles.addAll(contribution.analyzedFiles());
                    sqlStatements += contribution.sqlStatements();
                    succeeded++;
                    nextAnalyzerResults.put(descriptor.id(), new CachedAnalyzerResult(
                            descriptor.id(),
                            descriptor.version(),
                            inputFingerprint,
                            true,
                            detection.confidence(),
                            detection.reason(),
                            contribution,
                            Instant.now()
                    ));
                    analyzerRuns.add(new AnalyzerRun(
                            descriptor.id(), "completed", true, detection.confidence(),
                            contribution.nodes().size(), contribution.edges().size(), elapsedMillis(analyzerStart)
                    ));
                } catch (RuntimeException exception) {
                    failed++;
                    diagnostics.add(diagnostic(
                            DiagnosticSeverity.ERROR,
                            "ANALYZER_FAILED",
                            descriptor.id() + " failed: " + safeMessage(exception),
                            descriptor.id()
                    ));
                    analyzerRuns.add(new AnalyzerRun(
                            descriptor.id(), "failed", true, detection.confidence(),
                            0, 0, elapsedMillis(analyzerStart)
                    ));
                }
                completedItems++;
                checkCancellation(active);
                updateRun(runId, "running", progress(completedItems, workItems), "analyze",
                        "Analyzed with " + descriptor.name() + ".", null, null);
            }
            timings.put("sourceAnalysis", elapsedMillis(sourceAnalysisStart));
            checkCancellation(active);

            long databaseAnalysisStart = System.nanoTime();
            if (registration.database() != null) {
                boolean providerFound = false;
                for (DatabaseIntrospector introspector : enabledDatabaseIntrospectors) {
                    checkCancellation(active);
                    if (!introspector.supports(registration.database().toConnection())) {
                        continue;
                    }
                    providerFound = true;
                    long analyzerStart = System.nanoTime();
                    detected++;
                    try {
                        AnalysisContribution contribution = introspector.introspect(registration.database().toConnection());
                        merge(contribution, nodes, edges, tables, diagnostics);
                        succeeded++;
                        analyzerRuns.add(new AnalyzerRun(
                                introspector.descriptor().id(), "completed", true, 1,
                                contribution.nodes().size(), contribution.edges().size(), elapsedMillis(analyzerStart)
                        ));
                    } catch (RuntimeException exception) {
                        failed++;
                        diagnostics.add(diagnostic(
                                DiagnosticSeverity.ERROR,
                                "DATABASE_METADATA_FAILED",
                                "Database metadata analysis failed: " + safeMessage(exception),
                                introspector.descriptor().id()
                        ));
                        analyzerRuns.add(new AnalyzerRun(
                                introspector.descriptor().id(), "failed", true, 1,
                                0, 0, elapsedMillis(analyzerStart)
                        ));
                    }
                    checkCancellation(active);
                    break;
                }
                if (!providerFound) {
                    boolean installedProviderSupports = databaseIntrospectors.stream()
                            .anyMatch(provider -> provider.supports(registration.database().toConnection()));
                    diagnostics.add(diagnostic(
                            DiagnosticSeverity.WARNING,
                            "DATABASE_PROVIDER_NOT_FOUND",
                            installedProviderSupports
                                    ? "A database metadata provider supports the JDBC URL but is not selected."
                                    : "No installed database metadata provider supports the configured JDBC URL.",
                            "analysis-orchestrator"
                    ));
                }
            }
            timings.put("databaseAnalysis", elapsedMillis(databaseAnalysisStart));
            checkCancellation(active);

            long runtimeStart = System.nanoTime();
            MergeResult runtimeMerge = runtimeEvidenceService.apply(
                    registration.project().id(),
                    nodes,
                    edges
            );
            diagnostics.addAll(runtimeMerge.diagnostics());
            if (runtimeMerge.appliedRelations() > 0) {
                detected++;
                succeeded++;
                analyzerRuns.add(new AnalyzerRun(
                        runtimeEvidenceService.descriptor().id(),
                        "completed",
                        true,
                        1,
                        0,
                        runtimeMerge.appliedRelations(),
                        elapsedMillis(runtimeStart)
                ));
            }
            timings.put("runtimeEvidence", elapsedMillis(runtimeStart));

            checkCancellation(active);
            updateRun(runId, "running", 88, "resolve", "Resolving graph paths and features.", null, null);
            long reconciliationStart = System.nanoTime();
            reconcileMethodBindings(nodes, edges, diagnostics);
            reconcileQualifiedTables(nodes, edges, tables);
            connectClientRequests(nodes, edges);
            List<FlowInfo> flows = buildFlows(nodes, edges);
            List<FeatureInfo> features = buildFeatures(flows, nodes, edges);
            int discovered = codePaths.size();
            int analyzedCodeFiles = (int) analyzedFiles.stream().filter(codePaths::contains).count();
            Set<String> unsupportedPaths = new LinkedHashSet<>(codePaths);
            unsupportedPaths.removeAll(supportedCodePaths);
            addUnsupportedDiagnostics(unsupportedPaths, context, diagnostics);
            long findingStart = System.nanoTime();
            FindingEngine.Result findingResult = findingEngine.evaluate(
                    List.copyOf(nodes.values()),
                    List.copyOf(edges.values()),
                    List.copyOf(tables.values()),
                    diagnostics
            );
            diagnostics.addAll(findingResult.diagnostics());
            List<Finding> findings = findingResult.findings();
            checkCancellation(active);
            timings.put("findingPolicies", elapsedMillis(findingStart));
            double coveragePercent = discovered == 0
                    ? 0
                    : Math.min(100, (analyzedCodeFiles * 100.0) / discovered);
            Coverage coverage = new Coverage(
                    discovered,
                    Math.min(analyzedCodeFiles, discovered),
                    (int) nodes.values().stream().filter(node -> ENDPOINT.equals(node.type())).count(),
                    sqlStatements,
                    tables.size(),
                    detected,
                    succeeded,
                    failed,
                    coveragePercent,
                    unsupportedPaths.size(),
                    enabledSourceAnalyzers.size()
                            + (registration.database() == null ? 0 : enabledDatabaseIntrospectors.size())
                            + 1,
                    sourceKinds
            );
            AnalysisStatus snapshotStatus;
            if (!codePaths.isEmpty() && sourceDetected == 0) {
                snapshotStatus = AnalysisStatus.UNSUPPORTED;
            } else if (failed > 0
                    || !unsupportedPaths.isEmpty()
                    || diagnostics.stream().anyMatch(item -> item.severity() == DiagnosticSeverity.ERROR)) {
                snapshotStatus = AnalysisStatus.PARTIAL;
            } else {
                snapshotStatus = AnalysisStatus.COMPLETED;
            }
            timings.put("reconciliation", elapsedMillis(reconciliationStart));
            timings.put("total", elapsedMillis(overallStart));
            AnalysisSnapshot snapshot = new AnalysisSnapshot(
                    UUID.randomUUID().toString(),
                    registration.project().id(),
                    snapshotStatus,
                    Instant.now(),
                    List.copyOf(nodes.values()),
                    List.copyOf(edges.values()),
                    List.copyOf(tables.values()),
                    flows,
                    features,
                    findings,
                    coverage,
                    List.copyOf(diagnostics),
                    List.copyOf(analyzerRuns),
                    Map.copyOf(timings)
            );
            int warningPenalty = (int) diagnostics.stream()
                    .filter(item -> item.severity() == DiagnosticSeverity.WARNING)
                    .count() * 2;
            int errorPenalty = (int) diagnostics.stream()
                    .filter(item -> item.severity() == DiagnosticSeverity.ERROR)
                    .count() * 10;
            int score = Math.max(0, (int) Math.round(coveragePercent)
                    - failed * 15 - warningPenalty - errorPenalty);
            synchronized (activeAnalyses) {
                checkCompletionOwnership(active);
                store.saveSnapshot(snapshot);
                store.saveAnalysisCache(new AnalysisCacheState(
                        PersistentStateStore.SCHEMA_VERSION,
                        registration.project().id(),
                        root.toString(),
                        manifest,
                        Map.copyOf(nextAnalyzerResults),
                        Instant.now()
                ));
                Registration latestRegistration = store.findRegistration(registration.project().id())
                        .orElse(registration);
                Project completedProject = latestRegistration.project().withAnalysis(
                        snapshotStatus.name().toLowerCase(Locale.ROOT),
                        snapshot.generatedAt(),
                        score,
                        snapshot.nodes().size(),
                        snapshot.edges().size()
                );
                store.save(completedProject, latestRegistration.database());
                updateRun(
                        runId,
                        snapshotStatus.name().toLowerCase(Locale.ROOT),
                        100,
                        "completed",
                        "Analysis completed in " + (Instant.now().toEpochMilli() - started.toEpochMilli())
                                + " ms; " + sourceDelta.changedCount() + " source file(s) changed; "
                                + reusedSourceAnalyzers + "/" + enabledSourceAnalyzers.size()
                                + " detected source analyzer result(s) reused; "
                                + unsupportedPaths.size() + " code file(s) unsupported.",
                        Instant.now(),
                        snapshot.id(),
                        snapshot
                );
                active.future().complete(snapshot);
            }
            return snapshot;
        } catch (Throwable failure) {
            if (active.cancellationRequested()
                    || failure instanceof CancellationException
                    || Thread.currentThread().isInterrupted()) {
                markCancelled(runId, "Analysis was cancelled by the user.");
                throw failure instanceof CancellationException cancellation
                        ? cancellation
                        : new CancellationException("Analysis was cancelled.");
            }
            Registration latestRegistration = store.findRegistration(registration.project().id())
                    .orElse(registration);
            store.save(latestRegistration.project().withAnalysis(
                    "failed",
                    latestRegistration.project().lastAnalyzedAt(),
                    latestRegistration.project().healthScore(),
                    latestRegistration.project().nodeCount(),
                    latestRegistration.project().relationCount()
            ), latestRegistration.database());
            updateRun(runId, "failed", 100, "failed", safeMessage(failure), Instant.now(), null);
            if (failure instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            if (failure instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("Analysis failed.", failure);
        }
    }

    private void merge(
            AnalysisContribution contribution,
            Map<String, GraphNode> nodes,
            Map<String, GraphEdge> edges,
            Map<String, TableInfo> tables,
            List<Diagnostic> diagnostics
    ) {
        contribution.nodes().forEach(node -> nodes.merge(node.id(), node, this::preferRicherNode));
        contribution.edges().forEach(edge -> edges.putIfAbsent(edge.id(), edge));
        contribution.tables().forEach(table ->
                tables.merge(tableKey(table), table, this::preferRicherTable)
        );
        diagnostics.addAll(contribution.diagnostics());
    }

    private GraphNode preferRicherNode(GraphNode first, GraphNode second) {
        boolean firstDeclaration = Boolean.TRUE.equals(first.attributes().get("declaration"));
        boolean secondDeclaration = Boolean.TRUE.equals(second.attributes().get("declaration"));
        GraphNode primary = secondDeclaration && !firstDeclaration ? second : first;
        GraphNode secondary = primary == first ? second : first;
        Map<String, Object> attributes = new LinkedHashMap<>(primary.attributes());
        secondary.attributes().forEach(attributes::putIfAbsent);
        List<io.systemgraph.viewer.domain.GraphModels.Evidence> evidence =
                new ArrayList<>(primary.evidence());
        secondary.evidence().stream()
                .filter(item -> !evidence.contains(item))
                .forEach(evidence::add);
        return new GraphNode(
                primary.id(),
                primary.type(),
                richerText(primary.label(), secondary.label()),
                richerText(primary.qualifiedName(), secondary.qualifiedName()),
                Map.copyOf(attributes),
                List.copyOf(evidence)
        );
    }

    private void reconcileMethodBindings(
            Map<String, GraphNode> nodes,
            Map<String, GraphEdge> edges,
            List<Diagnostic> diagnostics
    ) {
        Map<String, List<GraphNode>> declarations = nodes.values().stream()
                .filter(node -> Boolean.TRUE.equals(node.attributes().get("declaration")))
                .filter(node -> node.attributes().get("bindingKey") != null)
                .collect(Collectors.groupingBy(
                        node -> String.valueOf(node.attributes().get("bindingKey")),
                        LinkedHashMap::new,
                        Collectors.toList()
                ));
        Map<String, String> remap = new LinkedHashMap<>();
        List<GraphNode> bindings = nodes.values().stream()
                .filter(node -> Boolean.TRUE.equals(node.attributes().get("bindingOnly")))
                .toList();
        for (GraphNode binding : bindings) {
            String key = String.valueOf(binding.attributes().get("bindingKey"));
            List<GraphNode> candidates = declarations.getOrDefault(key, List.of());
            if (candidates.size() == 1) {
                GraphNode declaration = candidates.getFirst();
                remap.put(binding.id(), declaration.id());
                nodes.put(declaration.id(), preferRicherNode(declaration, binding));
                nodes.remove(binding.id());
            } else if (candidates.size() > 1) {
                diagnostics.add(new Diagnostic(
                        DiagnosticSeverity.WARNING,
                        "MYBATIS_METHOD_BINDING_AMBIGUOUS",
                        "MyBatis statement " + binding.qualifiedName()
                                + " matches " + candidates.size()
                                + " overloaded mapper methods; the SQL remains attached to a method group",
                        "analysis-orchestrator",
                        binding.evidence().isEmpty() ? null : binding.evidence().getFirst()
                ));
            }
        }
        if (remap.isEmpty()) {
            return;
        }
        Map<String, GraphEdge> rewritten = new LinkedHashMap<>();
        for (GraphEdge edge : edges.values()) {
            String source = remap.getOrDefault(edge.source(), edge.source());
            String target = remap.getOrDefault(edge.target(), edge.target());
            String id = "edge:" + edge.type() + ":" + source + "->" + target;
            GraphEdge updated = new GraphEdge(
                    id,
                    source,
                    target,
                    edge.type(),
                    edge.derivation(),
                    edge.confidence(),
                    edge.evidence(),
                    edge.attributes()
            );
            rewritten.merge(id, updated, this::mergeEdge);
        }
        edges.clear();
        edges.putAll(rewritten);
    }

    private GraphEdge mergeEdge(GraphEdge first, GraphEdge second) {
        List<io.systemgraph.viewer.domain.GraphModels.Evidence> evidence =
                new ArrayList<>(first.evidence());
        second.evidence().stream()
                .filter(item -> !evidence.contains(item))
                .forEach(evidence::add);
        Map<String, Object> attributes = new LinkedHashMap<>(first.attributes());
        second.attributes().forEach(attributes::putIfAbsent);
        return new GraphEdge(
                first.id(),
                first.source(),
                first.target(),
                first.type(),
                preferredDerivation(first.derivation(), second.derivation()),
                Math.max(first.confidence(), second.confidence()),
                List.copyOf(evidence),
                Map.copyOf(attributes)
        );
    }

    private TableInfo preferRicherTable(TableInfo first, TableInfo second) {
        Map<String, ColumnInfo> columns = new LinkedHashMap<>();
        first.columns().forEach(column ->
                columns.put(column.name().toLowerCase(Locale.ROOT), column)
        );
        second.columns().forEach(column ->
                columns.merge(
                        column.name().toLowerCase(Locale.ROOT),
                        column,
                        this::mergeColumn
                )
        );
        Map<String, RelationInfo> relations = new LinkedHashMap<>();
        first.relations().forEach(relation ->
                relations.put(relationKey(relation), relation)
        );
        second.relations().forEach(relation ->
                relations.merge(relationKey(relation), relation, this::mergeRelation)
        );
        return new TableInfo(
                firstNonBlank(first.schema(), second.schema()),
                richerText(first.name(), second.name()),
                firstNonBlank(first.type(), second.type()),
                richerText(first.remarks(), second.remarks()),
                List.copyOf(columns.values()),
                List.copyOf(relations.values())
        );
    }

    private ColumnInfo mergeColumn(ColumnInfo first, ColumnInfo second) {
        Integer ordinal = first.ordinalPosition() == null
                ? second.ordinalPosition()
                : second.ordinalPosition() == null
                ? first.ordinalPosition()
                : Math.min(first.ordinalPosition(), second.ordinalPosition());
        return new ColumnInfo(
                richerText(first.name(), second.name()),
                richerText(first.dataType(), second.dataType()),
                first.nullable() && second.nullable(),
                first.primaryKey() || second.primaryKey(),
                ordinal,
                firstNonBlank(first.defaultValue(), second.defaultValue()),
                richerText(first.remarks(), second.remarks())
        );
    }

    private RelationInfo mergeRelation(RelationInfo first, RelationInfo second) {
        List<io.systemgraph.viewer.domain.GraphModels.Evidence> evidence =
                new ArrayList<>(first.evidence());
        second.evidence().stream()
                .filter(item -> !evidence.contains(item))
                .forEach(evidence::add);
        return new RelationInfo(
                first.sourceTable(),
                firstNonBlank(first.sourceColumn(), second.sourceColumn()),
                first.targetTable(),
                firstNonBlank(first.targetColumn(), second.targetColumn()),
                first.type(),
                preferredDerivation(first.derivation(), second.derivation()),
                Math.max(first.confidence(), second.confidence()),
                List.copyOf(evidence),
                firstNonBlank(first.constraintName(), second.constraintName())
        );
    }

    private String relationKey(RelationInfo relation) {
        return String.join(
                "\u001f",
                normalize(relation.sourceTable()),
                normalize(relation.sourceColumn()),
                normalize(relation.targetTable()),
                normalize(relation.targetColumn()),
                normalize(relation.type()),
                normalize(relation.constraintName())
        );
    }

    private String preferredDerivation(String first, String second) {
        if (first != null && (first.contains("jdbc") || first.contains("ddl"))) {
            return first;
        }
        if (second != null && (second.contains("jdbc") || second.contains("ddl"))) {
            return second;
        }
        return firstNonBlank(first, second);
    }

    private String normalize(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }

    private String richerText(String first, String second) {
        if (first == null || first.isBlank()) {
            return second;
        }
        if (second == null || second.isBlank()) {
            return first;
        }
        return second.length() > first.length() ? second : first;
    }

    private String firstNonBlank(String first, String second) {
        return first == null || first.isBlank() ? second : first;
    }

    private String tableKey(TableInfo table) {
        String tableName = table.name().toLowerCase(Locale.ROOT);
        if (table.schema() == null || table.schema().isBlank()) {
            return tableName;
        }
        return table.schema().toLowerCase(Locale.ROOT) + "." + tableName;
    }

    private void reconcileQualifiedTables(
            Map<String, GraphNode> nodes,
            Map<String, GraphEdge> edges,
            Map<String, TableInfo> tables
    ) {
        Map<String, List<String>> qualifiedKeysByName = new HashMap<>();
        tables.forEach((key, table) -> {
            if (table.schema() != null && !table.schema().isBlank()) {
                qualifiedKeysByName.computeIfAbsent(
                        table.name().toLowerCase(Locale.ROOT),
                        ignored -> new ArrayList<>()
                ).add(key);
            }
        });
        Map<String, String> nodeRemap = new LinkedHashMap<>();
        for (Map.Entry<String, TableInfo> entry : List.copyOf(tables.entrySet())) {
            TableInfo sourceTable = entry.getValue();
            if (sourceTable.schema() != null && !sourceTable.schema().isBlank()) {
                continue;
            }
            List<String> candidates = qualifiedKeysByName.getOrDefault(
                    sourceTable.name().toLowerCase(Locale.ROOT),
                    List.of()
            );
            if (candidates.size() != 1) {
                continue;
            }
            String qualifiedKey = candidates.getFirst();
            TableInfo qualifiedTable = tables.get(qualifiedKey);
            if (qualifiedTable == null) {
                continue;
            }
            String sourceNodeId = findTableNodeId(nodes, sourceTable.name());
            String qualifiedNodeId = findTableNodeId(
                    nodes,
                    qualifiedTable.schema() + "." + qualifiedTable.name()
            );
            if (sourceNodeId != null && qualifiedNodeId != null && !sourceNodeId.equals(qualifiedNodeId)) {
                nodeRemap.put(sourceNodeId, qualifiedNodeId);
                GraphNode sourceNode = nodes.get(sourceNodeId);
                GraphNode qualifiedNode = nodes.get(qualifiedNodeId);
                nodes.put(qualifiedNodeId, preferRicherNode(qualifiedNode, sourceNode));
                nodes.remove(sourceNodeId);
            }
            tables.put(qualifiedKey, preferRicherTable(qualifiedTable, sourceTable));
            tables.remove(entry.getKey());
        }
        if (nodeRemap.isEmpty()) {
            return;
        }
        Map<String, GraphEdge> resolved = new LinkedHashMap<>();
        for (GraphEdge edge : edges.values()) {
            String source = nodeRemap.getOrDefault(edge.source(), edge.source());
            String target = nodeRemap.getOrDefault(edge.target(), edge.target());
            GraphEdge value = source.equals(edge.source()) && target.equals(edge.target())
                    ? edge
                    : new GraphEdge(
                            edge.id() + ":resolved",
                            source,
                            target,
                            edge.type(),
                            edge.derivation(),
                            edge.confidence(),
                            edge.evidence(),
                            edge.attributes()
                    );
            resolved.putIfAbsent(value.id(), value);
        }
        edges.clear();
        edges.putAll(resolved);
    }

    private String findTableNodeId(Map<String, GraphNode> nodes, String qualifiedName) {
        return nodes.values().stream()
                .filter(node -> TABLE.equals(node.type()))
                .filter(node -> qualifiedName.equalsIgnoreCase(node.qualifiedName()))
                .map(GraphNode::id)
                .findFirst()
                .orElse(null);
    }

    private List<FlowInfo> buildFlows(Map<String, GraphNode> nodes, Map<String, GraphEdge> edges) {
        Map<String, List<String>> adjacency = flowAdjacency(edges);
        List<FlowInfo> flows = new ArrayList<>();
        nodes.values().stream()
                .filter(node -> ENDPOINT.equals(node.type()))
                .sorted(Comparator.comparing(GraphNode::label))
                .forEach(endpoint -> {
                    List<FlowStep> steps = new ArrayList<>();
                    edges.values().stream()
                            .filter(edge -> CALLS_API.equals(edge.type()) && endpoint.id().equals(edge.target()))
                            .map(GraphEdge::source)
                            .distinct()
                            .map(nodes::get)
                            .filter(java.util.Objects::nonNull)
                            .sorted(Comparator.comparing(GraphNode::qualifiedName, Comparator.nullsLast(String::compareTo)))
                            .map(node -> new FlowStep(node.id(), node.label(), node.type()))
                            .forEach(steps::add);
                    traverse(endpoint, nodes, adjacency).stream()
                            .filter(step -> steps.stream().noneMatch(existing -> existing.nodeId().equals(step.nodeId())))
                            .forEach(steps::add);
                    double confidence = steps.isEmpty() ? 0 : 1;
                    Set<String> stepIds = steps.stream()
                            .map(FlowStep::nodeId)
                            .collect(Collectors.toSet());
                    boolean executionObserved = edges.values().stream()
                            .filter(edge -> Boolean.TRUE.equals(edge.attributes().get("runtimeObserved")))
                            .anyMatch(edge -> stepIds.contains(edge.source())
                                    && stepIds.contains(edge.target()));
                    flows.add(new FlowInfo(
                            "flow:" + endpoint.id(),
                            endpoint.label(),
                            endpoint.label(),
                            List.copyOf(steps),
                            confidence,
                            endpoint.evidence(),
                            executionObserved
                    ));
                });
        return List.copyOf(flows);
    }

    private void connectClientRequests(
            Map<String, GraphNode> nodes,
            Map<String, GraphEdge> edges
    ) {
        List<GraphNode> endpoints = nodes.values().stream()
                .filter(node -> ENDPOINT.equals(node.type()))
                .toList();
        for (GraphNode client : nodes.values().stream()
                .filter(node -> CLIENT_REQUEST.equals(node.type()))
                .toList()) {
            String method = String.valueOf(client.attributes().getOrDefault("httpMethod", "ANY"));
            String path = String.valueOf(client.attributes().getOrDefault("path", ""));
            if (path.isBlank()) {
                continue;
            }
            List<GraphNode> matches = endpoints.stream()
                    .filter(endpoint -> methodMatches(
                            method,
                            String.valueOf(endpoint.attributes().getOrDefault("httpMethod", "ANY"))
                    ))
                    .filter(endpoint -> routeMatches(
                            path,
                            String.valueOf(endpoint.attributes().getOrDefault("path", ""))
                    ))
                    .toList();
            for (GraphNode endpoint : matches) {
                String id = "edge:" + CALLS_API + ":" + client.id() + "->" + endpoint.id();
                edges.putIfAbsent(id, new GraphEdge(
                        id,
                        client.id(),
                        endpoint.id(),
                        CALLS_API,
                        STATIC_ANALYSIS,
                        matches.size() == 1 ? 0.96 : 0.82,
                        client.evidence(),
                        Map.of(
                                "httpMethod", method,
                                "path", path,
                                "matchedEndpoints", matches.size()
                        )
                ));
            }
        }
    }

    private boolean methodMatches(String clientMethod, String endpointMethod) {
        return "ANY".equalsIgnoreCase(clientMethod)
                || "ANY".equalsIgnoreCase(endpointMethod)
                || clientMethod.equalsIgnoreCase(endpointMethod);
    }

    private boolean routeMatches(String clientPath, String endpointPath) {
        List<String> clientSegments = routeSegments(clientPath);
        List<String> endpointSegments = routeSegments(endpointPath);
        if (clientSegments.size() != endpointSegments.size()) {
            return false;
        }
        for (int index = 0; index < clientSegments.size(); index++) {
            String client = clientSegments.get(index);
            String endpoint = endpointSegments.get(index);
            if (routeParameter(client) && routeParameter(endpoint)) {
                continue;
            }
            if (!client.equalsIgnoreCase(endpoint)) {
                return false;
            }
        }
        return true;
    }

    private List<String> routeSegments(String path) {
        String normalized = path == null ? "" : path.strip().replaceAll("[?#].*$", "");
        return java.util.Arrays.stream(normalized.split("/"))
                .filter(segment -> !segment.isBlank())
                .toList();
    }

    private boolean routeParameter(String segment) {
        return segment.startsWith("{") && segment.endsWith("}") && segment.length() > 2;
    }

    private List<FlowStep> traverse(
            GraphNode start,
            Map<String, GraphNode> nodes,
            Map<String, List<String>> adjacency
    ) {
        Queue<String> queue = new ArrayDeque<>();
        Set<String> visited = new LinkedHashSet<>();
        queue.add(start.id());
        while (!queue.isEmpty() && visited.size() < 80) {
            String id = queue.remove();
            if (!visited.add(id)) {
                continue;
            }
            adjacency.getOrDefault(id, List.of()).forEach(queue::add);
        }
        return visited.stream()
                .map(nodes::get)
                .filter(java.util.Objects::nonNull)
                .map(node -> new FlowStep(node.id(), node.label(), node.type()))
                .toList();
    }

    private List<FeatureInfo> buildFeatures(
            List<FlowInfo> flows,
            Map<String, GraphNode> nodes,
            Map<String, GraphEdge> edges
    ) {
        Map<String, List<FlowInfo>> grouped = flows.stream()
                .collect(Collectors.groupingBy(flow -> featureName(flow.trigger()), LinkedHashMap::new, Collectors.toList()));
        Map<String, Set<String>> downstreamTables = new HashMap<>();
        Map<String, List<String>> adjacency = flowAdjacency(edges);
        for (FlowInfo flow : flows) {
            Set<String> tableIds = new LinkedHashSet<>();
            Queue<String> queue = new ArrayDeque<>();
            Set<String> visited = new LinkedHashSet<>();
            if (!flow.steps().isEmpty()) {
                queue.add(flow.steps().getFirst().nodeId());
            }
            while (!queue.isEmpty() && visited.size() < 250) {
                String id = queue.remove();
                if (!visited.add(id)) {
                    continue;
                }
                GraphNode node = nodes.get(id);
                if (node != null && TABLE.equals(node.type())) {
                    tableIds.add(id);
                }
                adjacency.getOrDefault(id, List.of()).forEach(queue::add);
            }
            downstreamTables.put(flow.id(), tableIds);
        }
        List<FeatureInfo> features = new ArrayList<>();
        grouped.forEach((name, group) -> features.add(new FeatureInfo(
                "feature:" + slug(name),
                name,
                name + " endpoints and their downstream data dependencies.",
                group.stream().map(flow -> flow.steps().isEmpty() ? "" : flow.steps().getFirst().nodeId())
                        .filter(id -> !id.isBlank()).toList(),
                group.stream().flatMap(flow -> downstreamTables.getOrDefault(flow.id(), Set.of()).stream())
                        .distinct().toList(),
                0.85
        )));
        return List.copyOf(features);
    }

    private Map<String, List<String>> flowAdjacency(Map<String, GraphEdge> edges) {
        Map<String, List<String>> adjacency = new HashMap<>();
        edges.values().stream()
                .filter(edge -> FLOW_EDGE_TYPES.contains(edge.type()))
                .forEach(edge ->
                        adjacency.computeIfAbsent(
                                edge.source(),
                                ignored -> new ArrayList<>()
                        ).add(edge.target())
                );
        return adjacency;
    }

    private String featureName(String trigger) {
        String path = trigger == null ? "" : trigger.replaceFirst("^[A-Z]+\\s+", "");
        List<String> segments = java.util.Arrays.stream(path.split("/"))
                .filter(segment -> !segment.isBlank() && !"api".equalsIgnoreCase(segment))
                .toList();
        if (segments.isEmpty()) {
            return "General";
        }
        String value = segments.getFirst().replaceAll("[{}]", "");
        return Character.toUpperCase(value.charAt(0)) + value.substring(1);
    }

    private String slug(String value) {
        return value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
    }

    private void addUnsupportedDiagnostics(
            Set<String> unsupportedPaths,
            SourceAnalysisContext context,
            List<Diagnostic> diagnostics
    ) {
        if (unsupportedPaths.isEmpty()) {
            return;
        }
        Map<String, List<String>> byExtension = unsupportedPaths.stream()
                .collect(Collectors.groupingBy(
                        path -> pathPolicy.extension(Path.of(path)),
                        LinkedHashMap::new,
                        Collectors.toList()
                ));
        byExtension.forEach((extension, paths) -> diagnostics.add(new Diagnostic(
                DiagnosticSeverity.WARNING,
                "UNSUPPORTED_SOURCE_KIND",
                paths.size() + " ." + extension
                        + " code file(s) are present, but no detected analyzer can interpret them.",
                "analysis-orchestrator",
                new io.systemgraph.viewer.domain.GraphModels.Evidence(
                        paths.getFirst(), null, null, null, "capability-check"
                )
        )));
        long allCodeFiles = context.files().stream().filter(pathPolicy::isCodeFile).count();
        if (unsupportedPaths.size() == allCodeFiles) {
            diagnostics.add(diagnostic(
                    DiagnosticSeverity.WARNING,
                    "NO_SUPPORTED_ANALYZER",
                    "The project contains code, but none of the selected analyzers detected a supported framework or language.",
                    "analysis-orchestrator"
            ));
        }
    }

    private Diagnostic diagnostic(
            DiagnosticSeverity severity,
            String code,
            String message,
            String analyzer
    ) {
        return new Diagnostic(severity, code, message, analyzer, null);
    }

    private void addPersistenceDiagnostics(List<Diagnostic> diagnostics) {
        store.drainPersistenceWarnings().forEach(message -> diagnostics.add(diagnostic(
                DiagnosticSeverity.WARNING,
                "LOCAL_STATE_WARNING",
                message,
                "local-state-store"
        )));
    }

    private boolean analyzerEnabled(Project project, AnalyzerDescriptor descriptor) {
        if (project.stack().isEmpty()
                || project.stack().stream().anyMatch(value -> "auto-detect".equalsIgnoreCase(value))) {
            return true;
        }
        return project.stack().stream().anyMatch(value ->
                descriptor.id().equalsIgnoreCase(value)
                        || descriptor.name().equalsIgnoreCase(value)
        );
    }

    private int progress(int completed, int total) {
        return Math.min(85, 10 + (int) Math.round((completed * 75.0) / Math.max(1, total)));
    }

    private void checkCancellation(ActiveAnalysis active) {
        if (active.cancellationRequested() || Thread.currentThread().isInterrupted()) {
            throw new CancellationException("Analysis was cancelled.");
        }
    }

    private void checkCompletionOwnership(ActiveAnalysis active) {
        if (activeAnalyses.get(active.projectId()) != active || active.future().isDone()) {
            throw new CancellationException("Analysis completion no longer owns the active run.");
        }
        checkCancellation(active);
    }

    private AnalysisRun markCancelled(String runId, String message) {
        synchronized (activeAnalyses) {
            AnalysisRun current = store.findRun(runId).orElse(null);
            if (current == null) {
                return null;
            }
            if ("cancelled".equals(current.status())) {
                return current;
            }
            if (!isActiveRunStatus(current.status())) {
                throw new IllegalStateException("The analysis run is no longer active.");
            }
            AnalysisRun cancelled = current.update(
                    "cancelled",
                    current.progress(),
                    "cancelled",
                    message,
                    Instant.now(),
                    current.snapshotId()
            );
            store.saveRun(cancelled);
            store.findRegistration(current.projectId()).ifPresent(registration -> {
                Project project = registration.project();
                AnalysisSnapshot snapshot = store.findSnapshot(project.id()).orElse(null);
                Project restored = snapshot == null
                        ? project.withAnalysis(
                                "not_analyzed",
                                project.lastAnalyzedAt(),
                                project.healthScore(),
                                project.nodeCount(),
                                project.relationCount()
                        )
                        : project.withAnalysis(
                                snapshot.status().name().toLowerCase(Locale.ROOT),
                                snapshot.generatedAt(),
                                project.healthScore(),
                                snapshot.nodes().size(),
                                snapshot.edges().size()
                        );
                store.save(restored, registration.database());
            });
            return cancelled;
        }
    }

    private AnalysisCommandView command(AnalysisRun run) {
        return new AnalysisCommandView(
                run.id(),
                run.projectId(),
                run.status(),
                "/api/analysis-runs/" + run.id()
        );
    }

    private int executorCapacity() {
        if (executor instanceof org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor pool) {
            return Math.max(1, pool.getMaxPoolSize());
        }
        return 1;
    }

    private long elapsedMillis(long startNano) {
        return Math.max(0, (System.nanoTime() - startNano) / 1_000_000);
    }

    private String safeMessage(Throwable exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) {
            return exception.getClass().getSimpleName();
        }
        String sanitized = message.replaceAll("(?i)(password|passwd|pwd)=([^\\s;&]+)", "$1=[redacted]");
        return sanitized.length() > 320 ? sanitized.substring(0, 317) + "..." : sanitized;
    }

    private void updateRun(
            String runId,
            String status,
            int progress,
            String stage,
            String message,
            Instant completedAt,
            String snapshotId
    ) {
        updateRun(runId, status, progress, stage, message, completedAt, snapshotId, null);
    }

    private void updateRun(
            String runId,
            String status,
            int progress,
            String stage,
            String message,
            Instant completedAt,
            String snapshotId,
            AnalysisSnapshot snapshot
    ) {
        synchronized (activeAnalyses) {
            AnalysisRun current = store.findRun(runId)
                    .orElseThrow(() -> new IllegalStateException("Analysis run disappeared."));
            if (!isActiveRunStatus(current.status())) {
                return;
            }
            AnalysisRun updated = current.update(
                    status, progress, stage, message, completedAt, snapshotId
            );
            store.saveRun(snapshot == null ? updated : updated.withResult(snapshot));
        }
    }

    private static boolean isActiveRunStatus(String status) {
        return ACTIVE_RUN_STATUSES.contains(status);
    }

    private static final class ActiveAnalysis {
        private final String projectId;
        private final String runId;
        private final CompletableFuture<AnalysisSnapshot> future;
        private final AtomicBoolean cancellationRequested = new AtomicBoolean();
        private volatile Future<?> task;

        private ActiveAnalysis(
                String projectId,
                String runId,
                CompletableFuture<AnalysisSnapshot> future
        ) {
            this.projectId = projectId;
            this.runId = runId;
            this.future = future;
        }

        private String projectId() {
            return projectId;
        }

        private String runId() {
            return runId;
        }

        private CompletableFuture<AnalysisSnapshot> future() {
            return future;
        }

        private boolean cancellationRequested() {
            return cancellationRequested.get();
        }

        private void attachTask(Future<?> submitted) {
            task = submitted;
            if (cancellationRequested()) {
                submitted.cancel(true);
            }
        }

        private void requestCancellation(String message) {
            cancellationRequested.set(true);
            Future<?> submitted = task;
            if (submitted != null) {
                submitted.cancel(true);
            }
            future.completeExceptionally(new CancellationException(message));
        }
    }
}
