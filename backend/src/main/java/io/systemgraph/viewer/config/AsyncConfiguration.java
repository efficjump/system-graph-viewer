package io.systemgraph.viewer.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class AsyncConfiguration {
    @Bean
    ThreadPoolTaskExecutor analysisTaskExecutor(AnalysisProperties properties) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(properties.maxConcurrentAnalyses());
        executor.setMaxPoolSize(properties.maxConcurrentAnalyses());
        executor.setQueueCapacity(100);
        executor.setAllowCoreThreadTimeOut(true);
        executor.setThreadNamePrefix("source-analysis-");
        executor.initialize();
        return executor;
    }
}
