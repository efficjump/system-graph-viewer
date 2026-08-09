package io.systemgraph.viewer.web;

import io.systemgraph.viewer.domain.OperationsModels.AnalysisCommandView;
import io.systemgraph.viewer.domain.OperationsModels.AnalysisQueueView;
import io.systemgraph.viewer.domain.OperationsModels.ComponentHealth;
import io.systemgraph.viewer.domain.OperationsModels.ConnectionTestResult;
import io.systemgraph.viewer.domain.OperationsModels.DatabaseConfigurationView;
import io.systemgraph.viewer.domain.OperationsModels.LocalSystemHealth;
import io.systemgraph.viewer.domain.OperationsModels.ProjectSettingsView;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.service.AnalysisService;
import io.systemgraph.viewer.service.DatabaseConnectionService;
import io.systemgraph.viewer.service.OperationsHealthService;
import io.systemgraph.viewer.service.ProjectOperationsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OperationsControllersTest {
    private ProjectOperationsService projects;
    private DatabaseConnectionService connections;
    private AnalysisService analyses;
    private OperationsHealthService health;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        projects = mock(ProjectOperationsService.class);
        connections = mock(DatabaseConnectionService.class);
        analyses = mock(AnalysisService.class);
        health = mock(OperationsHealthService.class);
        mvc = MockMvcBuilders.standaloneSetup(
                        new ProjectOperationsController(projects),
                        new ConnectionController(connections),
                        new AnalysisOperationsController(analyses),
                        new OperationsHealthController(health)
                )
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @Test
    void exposesSettingsHealthConnectionAndQueueContractsWithoutSecretFields() throws Exception {
        Project project = new Project(
                "project", "Renamed", "Description", "/workspace/project", List.of("Auto-detect"),
                null, "completed", 100, 1, 0, List.of()
        );
        when(projects.update(eq(project.id()), any())).thenReturn(new ProjectSettingsView(
                project, List.of(), new DatabaseConfigurationView(true, "fixture", "sample")
        ));
        when(connections.test(any())).thenReturn(new ConnectionTestResult(
                true, "fixture.Driver", "Fixture DB", "1", true, "sample", 4
        ));
        when(analyses.queue()).thenReturn(new AnalysisQueueView(
                Instant.parse("2026-08-09T00:00:00Z"), 1, 0, 0, List.of()
        ));
        ComponentHealth healthy = new ComponentHealth(
                "healthy", true, "Ready", Map.of()
        );
        when(health.health(project.id())).thenReturn(new LocalSystemHealth(
                "healthy", Instant.parse("2026-08-09T00:00:00Z"),
                healthy, healthy, healthy, healthy
        ));

        mvc.perform(patch("/api/projects/{projectId}/settings", project.id())
                        .contentType("application/json")
                        .content("""
                                {
                                  "name":"Renamed",
                                  "database":{
                                    "jdbcUrl":"jdbc:fixture://localhost/sample",
                                    "username":"local-user",
                                    "password":"local-secret",
                                    "schema":"sample"
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.project.name").value("Renamed"))
                .andExpect(jsonPath("$.database.driver").value("fixture"))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("local-secret")
                )))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("local-user")
                )));

        mvc.perform(post("/api/connections/test")
                        .contentType("application/json")
                        .content("""
                                {"jdbcUrl":"jdbc:fixture://localhost/sample","password":"local-secret"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.readOnly").value(true))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("local-secret")
                )));

        mvc.perform(get("/api/system/health").param("projectId", project.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.api.status").value("healthy"));
        mvc.perform(get("/api/analysis-queue"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.capacity").value(1))
                .andExpect(jsonPath("$.items").isArray());
    }

    @Test
    void exposesCancellationAndRetryCommands() throws Exception {
        when(analyses.cancelRun("run-1")).thenReturn(new AnalysisCommandView(
                "run-1", "project", "cancelled", "/api/analysis-runs/run-1"
        ));
        when(analyses.retry("run-1")).thenReturn(new AnalysisCommandView(
                "run-2", "project", "queued", "/api/analysis-runs/run-2"
        ));

        mvc.perform(post("/api/analysis-runs/run-1/cancel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("cancelled"));
        mvc.perform(post("/api/analysis-runs/run-1/retry"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.runId").value("run-2"));
    }
}
