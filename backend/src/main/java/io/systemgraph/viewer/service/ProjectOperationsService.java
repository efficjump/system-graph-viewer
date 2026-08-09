package io.systemgraph.viewer.service;

import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalyzerDescriptor;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.DatabaseIntrospector;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalysisContext;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalyzer;
import io.systemgraph.viewer.domain.AnalysisCacheModels.AnalysisCacheState;
import io.systemgraph.viewer.domain.AnalysisCacheModels.SourceDelta;
import io.systemgraph.viewer.domain.AnalysisCacheModels.SourceManifest;
import io.systemgraph.viewer.domain.OperationsModels.AnalyzerOption;
import io.systemgraph.viewer.domain.OperationsModels.ConnectionTestResult;
import io.systemgraph.viewer.domain.OperationsModels.PatchProjectSettingsRequest;
import io.systemgraph.viewer.domain.OperationsModels.ProjectSettingsView;
import io.systemgraph.viewer.domain.OperationsModels.SourceFreshnessView;
import io.systemgraph.viewer.domain.ProjectModels.DatabaseInput;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.repository.ProjectStore;
import io.systemgraph.viewer.repository.ProjectStore.Registration;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class ProjectOperationsService {
    private static final String AUTO_DETECT = "Auto-detect";

    private final ProjectStore store;
    private final SourcePathPolicy pathPolicy;
    private final SourceManifestService manifestService;
    private final DatabaseConnectionService connectionService;
    private final List<SourceAnalyzer> sourceAnalyzers;
    private final List<DatabaseIntrospector> databaseIntrospectors;

    public ProjectOperationsService(
            ProjectStore store,
            SourcePathPolicy pathPolicy,
            SourceManifestService manifestService,
            DatabaseConnectionService connectionService,
            List<SourceAnalyzer> sourceAnalyzers,
            List<DatabaseIntrospector> databaseIntrospectors
    ) {
        this.store = store;
        this.pathPolicy = pathPolicy;
        this.manifestService = manifestService;
        this.connectionService = connectionService;
        this.sourceAnalyzers = List.copyOf(sourceAnalyzers);
        this.databaseIntrospectors = List.copyOf(databaseIntrospectors);
    }

    public ProjectSettingsView settings(String projectId) {
        Registration registration = registration(projectId);
        return view(registration.project(), registration.database());
    }

    public ProjectSettingsView update(
            String projectId,
            PatchProjectSettingsRequest request
    ) {
        Registration current = registration(projectId);
        if (Boolean.TRUE.equals(request.removeDatabase()) && request.database() != null) {
            throw new IllegalArgumentException(
                    "A database connection cannot be replaced and removed in the same request."
            );
        }
        String name = request.name() == null ? current.project().name() : request.name().strip();
        if (name.isBlank()) {
            throw new IllegalArgumentException("Project name must not be blank.");
        }
        String description = request.description() == null
                ? current.project().description()
                : request.description().strip();
        List<String> analyzers = request.analyzers() == null
                ? current.project().stack()
                : normalizeAnalyzers(request.analyzers());
        DatabaseInput database = current.database();
        if (Boolean.TRUE.equals(request.removeDatabase())) {
            database = null;
        } else if (request.database() != null) {
            database = request.database().toInput();
            connectionService.test(database);
        }
        Project project = new Project(
                current.project().id(),
                name,
                description,
                current.project().sourcePath(),
                analyzers,
                current.project().lastAnalyzedAt(),
                current.project().status(),
                current.project().healthScore(),
                current.project().nodeCount(),
                current.project().relationCount(),
                current.project().tags()
        );
        store.replaceRegistration(project, database);
        return view(project, database);
    }

    public ConnectionTestResult testDatabase(String projectId) {
        return connectionService.test(registration(projectId).database());
    }

    public SourceFreshnessView freshness(String projectId) {
        Registration registration = registration(projectId);
        Path root = pathPolicy.validateRoot(registration.project().sourcePath());
        SourceAnalysisContext context = pathPolicy.createContext(root);
        SourceManifest current = manifestService.create(context);
        AnalysisCacheState cache = store.findAnalysisCache(projectId)
                .filter(state -> root.toString().equals(state.sourcePath()))
                .orElse(null);
        SourceManifest analyzed = cache == null ? null : cache.manifest();
        SourceDelta delta = manifestService.diff(analyzed, current);
        boolean hasBaseline = analyzed != null;
        boolean changed = !hasBaseline || delta.changedCount() > 0;
        String status;
        if (!hasBaseline) {
            status = registration.project().lastAnalyzedAt() == null ? "not_analyzed" : "unknown";
        } else {
            status = changed ? "stale" : "current";
        }
        return new SourceFreshnessView(
                status,
                Instant.now(),
                registration.project().lastAnalyzedAt(),
                analyzed == null ? null : analyzed.fingerprint(),
                current.fingerprint(),
                current.files().size(),
                delta.changedCount(),
                sorted(delta.added()),
                sorted(delta.modified()),
                sorted(delta.deleted()),
                changed
        );
    }

    private ProjectSettingsView view(Project project, DatabaseInput database) {
        List<AnalyzerOption> analyzers = descriptors().stream()
                .map(descriptor -> new AnalyzerOption(
                        descriptor.id(),
                        descriptor.name(),
                        descriptor.category().name().toLowerCase(Locale.ROOT),
                        enabled(project, descriptor)
                ))
                .toList();
        return new ProjectSettingsView(project, analyzers, connectionService.describe(database));
    }

    private List<AnalyzerDescriptor> descriptors() {
        Map<String, AnalyzerDescriptor> descriptors = new LinkedHashMap<>();
        sourceAnalyzers.forEach(analyzer -> descriptors.put(
                analyzer.descriptor().id(),
                analyzer.descriptor()
        ));
        databaseIntrospectors.forEach(analyzer -> descriptors.putIfAbsent(
                analyzer.descriptor().id(),
                analyzer.descriptor()
        ));
        return descriptors.values().stream()
                .sorted(Comparator.comparing(AnalyzerDescriptor::category)
                        .thenComparing(AnalyzerDescriptor::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    private List<String> normalizeAnalyzers(List<String> requested) {
        if (requested.isEmpty()) {
            return List.of(AUTO_DETECT);
        }
        List<String> values = requested.stream()
                .map(String::strip)
                .distinct()
                .toList();
        if (values.stream().anyMatch(value -> AUTO_DETECT.equalsIgnoreCase(value))) {
            if (values.size() > 1) {
                throw new IllegalArgumentException(
                        "Auto-detect cannot be combined with explicit analyzer selections."
                );
            }
            return List.of(AUTO_DETECT);
        }
        Map<String, String> available = new LinkedHashMap<>();
        descriptors().forEach(descriptor -> {
            available.put(descriptor.id().toLowerCase(Locale.ROOT), descriptor.id());
            available.put(descriptor.name().toLowerCase(Locale.ROOT), descriptor.id());
        });
        List<String> normalized = new ArrayList<>();
        for (String value : values) {
            String analyzerId = available.get(value.toLowerCase(Locale.ROOT));
            if (analyzerId == null) {
                throw new IllegalArgumentException("Unknown analyzer selection: " + value);
            }
            if (!normalized.contains(analyzerId)) {
                normalized.add(analyzerId);
            }
        }
        return List.copyOf(normalized);
    }

    private boolean enabled(Project project, AnalyzerDescriptor descriptor) {
        return project.stack().isEmpty()
                || project.stack().stream().anyMatch(value -> AUTO_DETECT.equalsIgnoreCase(value))
                || project.stack().stream().anyMatch(value ->
                        descriptor.id().equalsIgnoreCase(value)
                                || descriptor.name().equalsIgnoreCase(value)
                );
    }

    private Registration registration(String projectId) {
        return store.findRegistration(projectId)
                .orElseThrow(() -> new IllegalArgumentException("Project not found."));
    }

    private List<String> sorted(Set<String> paths) {
        return paths.stream().sorted().toList();
    }
}
