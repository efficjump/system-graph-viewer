package io.systemgraph.viewer.domain;

import io.systemgraph.viewer.domain.ProjectModels.DatabaseInput;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class OperationsModels {
    private OperationsModels() {
    }

    public record DatabaseSettingsRequest(
            @NotBlank @Size(max = 2_048) String jdbcUrl,
            @Size(max = 256) String username,
            @Size(max = 4_096) String password,
            @Size(max = 256) String schema
    ) {
        public DatabaseInput toInput() {
            return new DatabaseInput(jdbcUrl, username, password, schema);
        }
    }

    public record PatchProjectSettingsRequest(
            @Size(max = 120) String name,
            @Size(max = 500) String description,
            @Size(max = 64) List<@NotBlank @Size(max = 120) String> analyzers,
            @Valid DatabaseSettingsRequest database,
            Boolean removeDatabase
    ) {
        public PatchProjectSettingsRequest {
            analyzers = analyzers == null ? null : List.copyOf(analyzers);
        }
    }

    public record AnalyzerOption(
            String id,
            String name,
            String category,
            boolean enabled
    ) {
    }

    public record DatabaseConfigurationView(
            boolean configured,
            String driver,
            String schema
    ) {
        public static DatabaseConfigurationView unconfigured() {
            return new DatabaseConfigurationView(false, "", "");
        }
    }

    public record ProjectSettingsView(
            Project project,
            List<AnalyzerOption> analyzers,
            DatabaseConfigurationView database
    ) {
        public ProjectSettingsView {
            analyzers = analyzers == null ? List.of() : List.copyOf(analyzers);
            database = database == null ? DatabaseConfigurationView.unconfigured() : database;
        }
    }

    public record ConnectionTestResult(
            boolean connected,
            String driver,
            String product,
            String version,
            boolean readOnly,
            String schema,
            long latencyMillis
    ) {
    }

    public record SourceFreshnessView(
            String status,
            Instant checkedAt,
            Instant lastAnalyzedAt,
            String analyzedFingerprint,
            String currentFingerprint,
            int totalFiles,
            int changedCount,
            List<String> addedPaths,
            List<String> modifiedPaths,
            List<String> deletedPaths,
            boolean analysisRequired
    ) {
        public SourceFreshnessView {
            addedPaths = addedPaths == null ? List.of() : List.copyOf(addedPaths);
            modifiedPaths = modifiedPaths == null ? List.of() : List.copyOf(modifiedPaths);
            deletedPaths = deletedPaths == null ? List.of() : List.copyOf(deletedPaths);
        }
    }

    public record ComponentHealth(
            String status,
            boolean available,
            String message,
            Map<String, Object> details
    ) {
        public ComponentHealth {
            details = details == null ? Map.of() : Map.copyOf(details);
        }
    }

    public record LocalSystemHealth(
            String status,
            Instant checkedAt,
            ComponentHealth api,
            ComponentHealth database,
            ComponentHealth assistant,
            ComponentHealth analysis
    ) {
    }

    public record AnalysisQueueItem(
            String runId,
            String projectId,
            String projectName,
            String status,
            int progress,
            String stage,
            Instant startedAt,
            int position,
            boolean cancellable
    ) {
    }

    public record AnalysisQueueView(
            Instant generatedAt,
            int capacity,
            int activeCount,
            int queuedCount,
            List<AnalysisQueueItem> items
    ) {
        public AnalysisQueueView {
            items = items == null ? List.of() : List.copyOf(items);
        }
    }

    public record AnalysisCommandView(
            String runId,
            String projectId,
            String status,
            String statusUrl
    ) {
    }
}
