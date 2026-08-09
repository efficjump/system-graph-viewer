package io.systemgraph.viewer.service;

import io.systemgraph.viewer.domain.ProjectModels.CreateProjectRequest;
import io.systemgraph.viewer.domain.ProjectModels.DatabaseInput;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.repository.ProjectStore;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

@Service
public class ProjectService {
    private final ProjectStore store;
    private final SourcePathPolicy pathPolicy;
    private final SourceBrowserService sourceBrowserService;
    private final DatabaseConnectionService connectionService;

    public ProjectService(
            ProjectStore store,
            SourcePathPolicy pathPolicy,
            SourceBrowserService sourceBrowserService,
            DatabaseConnectionService connectionService
    ) {
        this.store = store;
        this.pathPolicy = pathPolicy;
        this.sourceBrowserService = sourceBrowserService;
        this.connectionService = connectionService;
    }

    public Project create(CreateProjectRequest request) {
        Path root = resolveSourceRoot(request);
        DatabaseInput database = request.resolvedDatabase();
        validateDatabase(database);
        Project project = new Project(
                UUID.randomUUID().toString(),
                request.name().strip(),
                request.description() == null || request.description().isBlank()
                        ? "Local source analysis project"
                        : request.description().strip(),
                root.toString(),
                request.stack() == null || request.stack().isEmpty()
                        ? List.of("Auto-detect")
                        : request.stack(),
                null,
                "not_analyzed",
                null,
                0,
                0,
                List.of("local")
        );
        store.save(project, database);
        return project;
    }

    public Project createOrReuseBootstrap(CreateProjectRequest request) {
        Path root = resolveSourceRoot(request);
        DatabaseInput database = request.resolvedDatabase();
        validateDatabase(database);
        Project existing = store.findRegistrationBySourcePath(root.toString())
                .map(ProjectStore.Registration::project)
                .orElse(null);
        if (existing == null) {
            return create(request);
        }
        Project refreshed = new Project(
                existing.id(),
                request.name().strip(),
                request.description() == null || request.description().isBlank()
                        ? existing.description()
                        : request.description().strip(),
                root.toString(),
                request.stack() == null || request.stack().isEmpty()
                        ? existing.stack()
                        : request.stack(),
                existing.lastAnalyzedAt(),
                existing.status(),
                existing.healthScore(),
                existing.nodeCount(),
                existing.relationCount(),
                existing.tags()
        );
        store.save(refreshed, database);
        return refreshed;
    }

    private Path resolveSourceRoot(CreateProjectRequest request) {
        if (request.sourceRootId() != null && !request.sourceRootId().isBlank()) {
            return sourceBrowserService.resolveDirectory(
                    request.sourceRootId(),
                    request.sourceRelativePath()
            );
        }
        if (request.sourcePath() != null && !request.sourcePath().isBlank()) {
            return pathPolicy.validateRoot(request.sourcePath());
        }
        throw new IllegalArgumentException("A source directory selection is required.");
    }

    public List<Project> findAll() {
        return store.findProjects();
    }

    public Project find(String projectId) {
        return store.findProject(projectId)
                .orElseThrow(() -> new IllegalArgumentException("Project not found."));
    }

    public void delete(String projectId) {
        if (!store.deleteProject(projectId)) {
            throw new IllegalArgumentException("Project not found.");
        }
    }

    private void validateDatabase(DatabaseInput database) {
        if (database != null && database.configured()) {
            connectionService.validateConfiguration(database);
        }
    }
}
