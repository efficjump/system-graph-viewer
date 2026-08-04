package io.systemgraph.viewer.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

import java.util.List;

@ConfigurationProperties(prefix = "system-graph.analysis")
public record AnalysisProperties(
        List<String> allowedRoots,
        int maxFiles,
        long maxFileBytes,
        int maxDepth,
        String bootstrapSource,
        List<String> includedExtensions,
        List<String> codeExtensions,
        int maxConcurrentAnalyses
) {
    private static final List<String> DEFAULT_INCLUDED_EXTENSIONS = List.of(
            "java", "kt", "kts", "xml", "sql", "gradle", "properties", "yml", "yaml",
            "json", "ts", "tsx", "js", "jsx", "mjs", "cjs", "py", "go", "rs", "cs",
            "rb", "php"
    );
    private static final List<String> DEFAULT_CODE_EXTENSIONS = List.of(
            "java", "kt", "kts", "xml", "sql", "ts", "tsx", "js", "jsx", "mjs", "cjs",
            "py", "go", "rs", "cs", "rb", "php"
    );

    public AnalysisProperties(
            List<String> allowedRoots,
            int maxFiles,
            long maxFileBytes,
            int maxDepth,
            String bootstrapSource
    ) {
        this(allowedRoots, maxFiles, maxFileBytes, maxDepth, bootstrapSource,
                List.of(), List.of(), 1);
    }

    @ConstructorBinding
    public AnalysisProperties {
        allowedRoots = allowedRoots == null ? List.of() : List.copyOf(allowedRoots);
        maxFiles = maxFiles <= 0 ? 20_000 : maxFiles;
        maxFileBytes = maxFileBytes <= 0 ? 2_097_152 : maxFileBytes;
        maxDepth = maxDepth <= 0 ? 40 : maxDepth;
        bootstrapSource = bootstrapSource == null ? "" : bootstrapSource.strip();
        includedExtensions = normalizeExtensions(includedExtensions, DEFAULT_INCLUDED_EXTENSIONS);
        codeExtensions = normalizeExtensions(codeExtensions, DEFAULT_CODE_EXTENSIONS);
        maxConcurrentAnalyses = Math.max(1, Math.min(8, maxConcurrentAnalyses));
    }

    private static List<String> normalizeExtensions(List<String> configured, List<String> defaults) {
        List<String> values = configured == null || configured.isEmpty() ? defaults : configured;
        return values.stream()
                .filter(java.util.Objects::nonNull)
                .map(String::strip)
                .map(value -> value.startsWith(".") ? value.substring(1) : value)
                .map(value -> value.toLowerCase(java.util.Locale.ROOT))
                .filter(value -> !value.isBlank())
                .distinct()
                .toList();
    }
}
