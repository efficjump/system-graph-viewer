package io.systemgraph.viewer.web;

import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalyzerDescriptor;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.DatabaseIntrospector;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalyzer;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.RuntimeEvidenceProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class PluginController {
    private final List<SourceAnalyzer> sourceAnalyzers;
    private final List<DatabaseIntrospector> databaseIntrospectors;
    private final List<RuntimeEvidenceProvider> runtimeEvidenceProviders;

    public PluginController(
            List<SourceAnalyzer> sourceAnalyzers,
            List<DatabaseIntrospector> databaseIntrospectors,
            List<RuntimeEvidenceProvider> runtimeEvidenceProviders
    ) {
        this.sourceAnalyzers = List.copyOf(sourceAnalyzers);
        this.databaseIntrospectors = List.copyOf(databaseIntrospectors);
        this.runtimeEvidenceProviders = List.copyOf(runtimeEvidenceProviders);
    }

    @GetMapping({"/plugins", "/v1/plugins"})
    public List<Map<String, Object>> plugins() {
        return java.util.stream.Stream.concat(
                        java.util.stream.Stream.concat(
                                sourceAnalyzers.stream().map(SourceAnalyzer::descriptor),
                                databaseIntrospectors.stream().map(DatabaseIntrospector::descriptor)
                        ),
                        runtimeEvidenceProviders.stream().map(RuntimeEvidenceProvider::descriptor)
                )
                .map(this::view)
                .toList();
    }

    private Map<String, Object> view(AnalyzerDescriptor descriptor) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", descriptor.id());
        result.put("name", descriptor.name());
        result.put("version", descriptor.version());
        result.put("category", descriptor.category().name().toLowerCase());
        result.put("capabilities", descriptor.capabilities());
        result.put("detected", descriptor.detected());
        result.put("confidence", descriptor.confidence());
        result.put("configurationSchema", descriptor.configSchema());
        return Map.copyOf(result);
    }
}
