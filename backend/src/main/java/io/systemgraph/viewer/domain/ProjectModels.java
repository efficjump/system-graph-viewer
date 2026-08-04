package io.systemgraph.viewer.domain;

import io.systemgraph.viewer.analyzer.AnalyzerContracts.DatabaseConnection;
import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.GraphModels.Coverage;
import io.systemgraph.viewer.domain.GraphModels.Diagnostic;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class ProjectModels {
    private ProjectModels() {
    }

    public record Project(
            String id,
            String name,
            String description,
            String sourcePath,
            List<String> stack,
            Instant lastAnalyzedAt,
            String status,
            Integer healthScore,
            Integer nodeCount,
            Integer relationCount,
            List<String> tags
    ) {
        public Project {
            stack = stack == null ? List.of() : List.copyOf(stack);
            tags = tags == null ? List.of() : List.copyOf(tags);
        }

        public Project withAnalysis(
                String analysisStatus,
                Instant analyzedAt,
                Integer score,
                Integer nodes,
                Integer relations
        ) {
            return new Project(
                    id,
                    name,
                    description,
                    sourcePath,
                    stack,
                    analyzedAt,
                    analysisStatus,
                    score,
                    nodes,
                    relations,
                    tags
            );
        }
    }

    public record DatabaseInput(
            String jdbcUrl,
            String username,
            String password,
            String schema
    ) {
        public boolean configured() {
            return jdbcUrl != null && !jdbcUrl.isBlank();
        }

        public DatabaseConnection toConnection() {
            return new DatabaseConnection(jdbcUrl, username, password, schema);
        }
    }

    public record CreateProjectRequest(
            @NotBlank @Size(max = 120) String name,
            @Size(max = 500) String description,
            String sourcePath,
            List<String> stack,
            String databaseUrl,
            String databaseUsername,
            String databasePassword,
            String databaseSchema,
            @Valid DatabaseInput database,
            String sourceRootId,
            String sourceRelativePath
    ) {
        public DatabaseInput resolvedDatabase() {
            if (database != null && database.configured()) {
                return database;
            }
            if (databaseUrl == null || databaseUrl.isBlank()) {
                return null;
            }
            return new DatabaseInput(
                    databaseUrl,
                    databaseUsername,
                    databasePassword,
                    databaseSchema
            );
        }
    }

    public record AnalysisRun(
            String id,
            String projectId,
            String status,
            int progress,
            String stage,
            Instant startedAt,
            Instant completedAt,
            String message,
            String snapshotId,
            Coverage coverage,
            List<GraphModels.AnalyzerRun> analyzerRuns,
            List<Diagnostic> diagnostics,
            Map<String, Long> timingsMillis
    ) {
        public AnalysisRun(
                String id,
                String projectId,
                String status,
                int progress,
                String stage,
                Instant startedAt,
                Instant completedAt,
                String message,
                String snapshotId
        ) {
            this(id, projectId, status, progress, stage, startedAt, completedAt,
                    message, snapshotId, null, List.of(), List.of(), Map.of());
        }

        public AnalysisRun {
            analyzerRuns = analyzerRuns == null ? List.of() : List.copyOf(analyzerRuns);
            diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
            timingsMillis = timingsMillis == null ? Map.of() : Map.copyOf(timingsMillis);
        }

        public AnalysisRun update(
                String nextStatus,
                int nextProgress,
                String nextStage,
                String nextMessage,
                Instant nextCompletedAt,
                String nextSnapshotId
        ) {
            return new AnalysisRun(
                    id,
                    projectId,
                    nextStatus,
                    Math.max(0, Math.min(100, nextProgress)),
                    nextStage,
                    startedAt,
                    nextCompletedAt,
                    nextMessage,
                    nextSnapshotId,
                    coverage,
                    analyzerRuns,
                    diagnostics,
                    timingsMillis
            );
        }

        public AnalysisRun withResult(AnalysisSnapshot snapshot) {
            return new AnalysisRun(
                    id, projectId, status, progress, stage, startedAt, completedAt, message,
                    snapshot.id(), snapshot.coverage(), snapshot.analyzerRuns(),
                    snapshot.diagnostics(), snapshot.timingsMillis()
            );
        }
    }
}
