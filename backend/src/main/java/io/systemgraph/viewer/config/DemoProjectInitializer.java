package io.systemgraph.viewer.config;

import io.systemgraph.viewer.domain.ProjectModels.CreateProjectRequest;
import io.systemgraph.viewer.domain.ProjectModels.DatabaseInput;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.service.AnalysisService;
import io.systemgraph.viewer.service.ProjectService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

@Component
public class DemoProjectInitializer implements ApplicationRunner {
    private final AnalysisProperties properties;
    private final ProjectService projectService;
    private final AnalysisService analysisService;
    private final Environment environment;

    public DemoProjectInitializer(
            AnalysisProperties properties,
            ProjectService projectService,
            AnalysisService analysisService,
            Environment environment
    ) {
        this.properties = properties;
        this.projectService = projectService;
        this.analysisService = analysisService;
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        if (properties.bootstrapSource().isBlank()) {
            return;
        }
        Path source = Path.of(properties.bootstrapSource()).toAbsolutePath().normalize();
        if (!Files.isDirectory(source)) {
            return;
        }
        String fallbackName = source.getFileName() == null ? source.toString() : source.getFileName().toString();
        String configuredName = environment.getProperty("system-graph.analysis.bootstrap-name", "").strip();
        String projectName = configuredName.isBlank() ? fallbackName : configuredName;
        String configuredDescription = environment.getProperty(
                "system-graph.analysis.bootstrap-description", ""
        ).strip();
        String projectDescription = configuredDescription.isBlank()
                ? "Local source analysis for " + projectName
                : configuredDescription;
        String databaseUrl = environment.getProperty("system-graph.analysis.bootstrap-database-url", "");
        DatabaseInput database = databaseUrl.isBlank()
                ? null
                : new DatabaseInput(
                        databaseUrl,
                        environment.getProperty("system-graph.analysis.bootstrap-database-username"),
                        environment.getProperty("system-graph.analysis.bootstrap-database-password"),
                        environment.getProperty("system-graph.analysis.bootstrap-database-schema")
                );
        Project project = projectService.createOrReuseBootstrap(new CreateProjectRequest(
                projectName,
                projectDescription,
                source.toString(),
                List.of("Auto-detect"),
                null,
                null,
                null,
                null,
                database,
                null,
                null
        ));
        analysisService.start(project.id());
    }
}
