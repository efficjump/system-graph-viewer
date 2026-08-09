package io.systemgraph.viewer;

import io.systemgraph.viewer.config.AnalysisProperties;
import io.systemgraph.viewer.config.AssistantProperties;
import io.systemgraph.viewer.config.ChangeReviewProperties;
import io.systemgraph.viewer.config.DatabaseConnectionProperties;
import io.systemgraph.viewer.config.FlowSemanticProperties;
import io.systemgraph.viewer.config.FindingProperties;
import io.systemgraph.viewer.config.IntelligenceProperties;
import io.systemgraph.viewer.config.QueryGenerationProperties;
import io.systemgraph.viewer.config.StateProperties;
import io.systemgraph.viewer.config.RuntimeEvidenceProperties;
import io.systemgraph.viewer.config.SensitiveDataProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties({
        AnalysisProperties.class,
        AssistantProperties.class,
        ChangeReviewProperties.class,
        DatabaseConnectionProperties.class,
        FindingProperties.class,
        IntelligenceProperties.class,
        FlowSemanticProperties.class,
        QueryGenerationProperties.class,
        StateProperties.class,
        RuntimeEvidenceProperties.class,
        SensitiveDataProperties.class
})
public class SystemGraphApplication {
    public static void main(String[] args) {
        SpringApplication.run(SystemGraphApplication.class, args);
    }
}
