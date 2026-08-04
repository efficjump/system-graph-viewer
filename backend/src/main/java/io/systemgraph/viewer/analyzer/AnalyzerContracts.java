package io.systemgraph.viewer.analyzer;

import io.systemgraph.viewer.domain.GraphModels.*;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class AnalyzerContracts {
    private AnalyzerContracts() {
    }

    public enum AnalyzerCategory {
        SOURCE, ORM, DATABASE, RUNTIME, CUSTOM
    }

    public record AnalyzerDescriptor(
            String id,
            String name,
            String version,
            AnalyzerCategory category,
            Set<String> capabilities,
            boolean detected,
            double confidence,
            Map<String, Object> configSchema
    ) {
        public AnalyzerDescriptor {
            capabilities = capabilities == null ? Set.of() : Set.copyOf(capabilities);
            configSchema = configSchema == null ? Map.of() : Map.copyOf(configSchema);
        }

        public AnalyzerDescriptor withDetection(boolean detected, double confidence) {
            return new AnalyzerDescriptor(
                    id,
                    name,
                    version,
                    category,
                    capabilities,
                    detected,
                    confidence,
                    configSchema
            );
        }
    }

    public record SourceScope(
            String modulePath,
            String sourceSet
    ) {
        public SourceScope {
            modulePath = modulePath == null || modulePath.isBlank() ? "." : modulePath;
            sourceSet = sourceSet == null || sourceSet.isBlank() ? "project" : sourceSet;
        }

        public String key() {
            return modulePath + "::" + sourceSet;
        }
    }

    public record SourceAnalysisContext(
            Path root,
            List<Path> files,
            int maxFiles,
            long maxFileBytes,
            Map<String, SourceScope> scopes
    ) {
        public SourceAnalysisContext {
            files = files == null ? List.of() : List.copyOf(files);
            scopes = scopes == null ? Map.of() : Map.copyOf(scopes);
        }

        public SourceAnalysisContext(
                Path root,
                List<Path> files,
                int maxFiles,
                long maxFileBytes
        ) {
            this(
                    root,
                    files,
                    maxFiles,
                    maxFileBytes,
                    SourceScopeResolver.resolve(root, files)
            );
        }

        public String relative(Path file) {
            return root.relativize(file).toString().replace('\\', '/');
        }

        public SourceScope scope(Path file) {
            String relative = relative(file);
            return scopes.getOrDefault(relative, SourceScopeResolver.resolve(root, file));
        }
    }

    public record AnalysisContribution(
            List<GraphNode> nodes,
            List<GraphEdge> edges,
            List<TableInfo> tables,
            List<Diagnostic> diagnostics,
            Set<String> analyzedFiles,
            int sqlStatements
    ) {
        public AnalysisContribution {
            nodes = nodes == null ? List.of() : List.copyOf(nodes);
            edges = edges == null ? List.of() : List.copyOf(edges);
            tables = tables == null ? List.of() : List.copyOf(tables);
            diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
            analyzedFiles = analyzedFiles == null ? Set.of() : Set.copyOf(analyzedFiles);
        }

        public int filesAnalyzed() {
            return analyzedFiles.size();
        }

        public static AnalysisContribution empty() {
            return new AnalysisContribution(
                    List.of(), List.of(), List.of(), List.of(), Set.of(), 0
            );
        }
    }

    public interface SourceAnalyzer {
        AnalyzerDescriptor descriptor();

        /**
         * Declares the complete file set that can affect this analyzer's output.
         * The orchestrator uses it both to build a minimal context and to invalidate
         * cached contributions without knowing analyzer-specific file extensions.
         */
        default boolean accepts(Path file) {
            return true;
        }

        Detection detect(SourceAnalysisContext context);

        AnalysisContribution analyze(SourceAnalysisContext context);
    }

    public record Detection(boolean detected, double confidence, String reason) {
    }

    public record DatabaseConnection(
            String jdbcUrl,
            String username,
            String password,
            String schema
    ) {
    }

    public interface DatabaseIntrospector {
        AnalyzerDescriptor descriptor();

        boolean supports(DatabaseConnection connection);

        AnalysisContribution introspect(DatabaseConnection connection);
    }

    /** Marker contract for locally supplied runtime evidence providers. */
    public interface RuntimeEvidenceProvider {
        AnalyzerDescriptor descriptor();
    }
}
