package io.systemgraph.viewer.service;

import io.systemgraph.viewer.domain.AssistantModels.AssistantStatus;
import io.systemgraph.viewer.domain.OperationsModels.AnalysisQueueView;
import io.systemgraph.viewer.domain.OperationsModels.ComponentHealth;
import io.systemgraph.viewer.domain.OperationsModels.ConnectionTestResult;
import io.systemgraph.viewer.domain.OperationsModels.LocalSystemHealth;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.repository.ProjectStore;
import io.systemgraph.viewer.repository.ProjectStore.Registration;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class OperationsHealthService {
    private final ProjectStore store;
    private final DatabaseConnectionService connectionService;
    private final AssistantService assistantService;
    private final AnalysisService analysisService;

    public OperationsHealthService(
            ProjectStore store,
            DatabaseConnectionService connectionService,
            AssistantService assistantService,
            AnalysisService analysisService
    ) {
        this.store = store;
        this.connectionService = connectionService;
        this.assistantService = assistantService;
        this.analysisService = analysisService;
    }

    public LocalSystemHealth health(String projectId) {
        Registration registration = projectId == null || projectId.isBlank()
                ? null
                : store.findRegistration(projectId)
                        .orElseThrow(() -> new IllegalArgumentException("Project not found."));
        ComponentHealth api = new ComponentHealth(
                "healthy",
                true,
                "The local API is responding.",
                Map.of("localOnly", true)
        );
        ComponentHealth database = database(registration);
        ComponentHealth assistant = assistant();
        ComponentHealth analysis = analysis(registration);
        boolean degraded = "unavailable".equals(database.status())
                || "unavailable".equals(assistant.status())
                || "attention".equals(analysis.status());
        return new LocalSystemHealth(
                degraded ? "degraded" : "healthy",
                Instant.now(),
                api,
                database,
                assistant,
                analysis
        );
    }

    private ComponentHealth database(Registration registration) {
        if (registration == null) {
            long configured = store.findProjects().stream()
                    .map(project -> store.findRegistration(project.id()).orElse(null))
                    .filter(java.util.Objects::nonNull)
                    .filter(item -> item.database() != null && item.database().configured())
                    .count();
            return new ComponentHealth(
                    configured == 0 ? "not_configured" : "configured",
                    configured > 0,
                    configured == 0
                            ? "No project database is configured."
                            : configured + " project database connection(s) are configured.",
                    Map.of("configuredProjects", configured)
            );
        }
        if (registration.database() == null || !registration.database().configured()) {
            return new ComponentHealth(
                    "not_configured",
                    false,
                    "This project does not have a database connection.",
                    Map.of("configured", false)
            );
        }
        Map<String, Object> configuration = new LinkedHashMap<>();
        var description = connectionService.describe(registration.database());
        configuration.put("configured", true);
        configuration.put("driver", description.driver());
        configuration.put("schema", description.schema());
        try {
            ConnectionTestResult result = connectionService.test(registration.database());
            configuration.put("product", result.product());
            configuration.put("version", result.version());
            configuration.put("readOnly", result.readOnly());
            configuration.put("latencyMillis", result.latencyMillis());
            return new ComponentHealth(
                    "healthy",
                    true,
                    "The project database is reachable in read-only mode.",
                    configuration
            );
        } catch (IllegalArgumentException | IllegalStateException exception) {
            return new ComponentHealth(
                    "unavailable",
                    false,
                    "The configured project database is not reachable.",
                    configuration
            );
        }
    }

    private ComponentHealth assistant() {
        AssistantStatus status = assistantService.status();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("configured", status.configured());
        details.put("provider", status.provider());
        details.put("model", status.model());
        details.put("endpoint", status.endpoint());
        String componentStatus = !status.configured()
                ? "not_configured"
                : status.available() ? "healthy" : "unavailable";
        return new ComponentHealth(
                componentStatus,
                status.available(),
                status.message(),
                details
        );
    }

    private ComponentHealth analysis(Registration registration) {
        AnalysisQueueView queue = analysisService.queue();
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("capacity", queue.capacity());
        details.put("activeCount", queue.activeCount());
        details.put("queuedCount", queue.queuedCount());
        if (registration != null) {
            Project project = registration.project();
            details.put("projectStatus", project.status());
            boolean attention = "failed".equals(project.status())
                    || "unsupported".equals(project.status())
                    || "partial".equals(project.status());
            return new ComponentHealth(
                    attention ? "attention" : queue.items().stream()
                            .anyMatch(item -> item.projectId().equals(project.id())) ? "busy" : "ready",
                    true,
                    attention
                            ? "The latest project analysis needs attention."
                            : queue.items().stream().anyMatch(item -> item.projectId().equals(project.id()))
                                    ? "The project analysis is active."
                                    : "The project analyzer is ready.",
                    details
            );
        }
        boolean busy = queue.activeCount() > 0 || queue.queuedCount() > 0;
        return new ComponentHealth(
                busy ? "busy" : "ready",
                true,
                busy ? "Local analyses are in progress." : "The local analyzer is ready.",
                details
        );
    }
}
