package io.systemgraph.viewer.web;

import io.systemgraph.viewer.domain.OperationsModels.AnalyzerOption;
import io.systemgraph.viewer.domain.OperationsModels.ConnectionTestResult;
import io.systemgraph.viewer.domain.OperationsModels.DatabaseConfigurationView;
import io.systemgraph.viewer.domain.OperationsModels.PatchProjectSettingsRequest;
import io.systemgraph.viewer.domain.OperationsModels.ProjectSettingsView;
import io.systemgraph.viewer.domain.OperationsModels.SourceFreshnessView;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.service.ProjectOperationsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ProjectOperationsControllerTest {
    private ProjectOperationsService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(ProjectOperationsService.class);
        mvc = MockMvcBuilders.standaloneSetup(new ProjectOperationsController(service))
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @Test
    void returnsProjectSettingsWithoutCaching() throws Exception {
        when(service.settings("project-1")).thenReturn(settings("Project"));

        mvc.perform(get("/api/projects/project-1/settings"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.project.id").value("project-1"))
                .andExpect(jsonPath("$.analyzers[0].id").value("spring-web"))
                .andExpect(jsonPath("$.database.configured").value(false));

        verify(service).settings("project-1");
    }

    @Test
    void patchesProjectSettingsThroughTheTypedRequestContract() throws Exception {
        PatchProjectSettingsRequest request = new PatchProjectSettingsRequest(
                "Renamed",
                "Updated",
                List.of("spring-web"),
                null,
                false
        );
        when(service.update("project-1", request)).thenReturn(settings("Renamed"));

        mvc.perform(patch("/api/projects/project-1/settings")
                        .contentType("application/json")
                        .content("""
                                {
                                  "name": "Renamed",
                                  "description": "Updated",
                                  "analyzers": ["spring-web"],
                                  "removeDatabase": false
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.project.name").value("Renamed"));

        verify(service).update("project-1", request);
    }

    @Test
    void exposesTheSourceFreshnessContractWithoutCaching() throws Exception {
        SourceFreshnessView freshness = new SourceFreshnessView(
                "stale",
                Instant.parse("2026-08-09T12:00:00Z"),
                Instant.parse("2026-08-09T10:00:00Z"),
                "before",
                "after",
                12,
                1,
                List.of(),
                List.of("src/OrderService.java"),
                List.of(),
                true
        );
        when(service.freshness("project-1")).thenReturn(freshness);

        mvc.perform(get("/api/projects/project-1/freshness"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.status").value("stale"))
                .andExpect(jsonPath("$.changedCount").value(1))
                .andExpect(jsonPath("$.modifiedPaths[0]").value("src/OrderService.java"))
                .andExpect(jsonPath("$.analysisRequired").value(true));

        verify(service).freshness("project-1");
    }

    @Test
    void testsTheDatabaseStoredForTheSelectedProject() throws Exception {
        when(service.testDatabase("project-1")).thenReturn(new ConnectionTestResult(
                true,
                "org.mariadb.jdbc.Driver",
                "MariaDB",
                "11.4",
                true,
                "sales",
                9
        ));

        mvc.perform(post("/api/projects/project-1/database/test"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.connected").value(true))
                .andExpect(jsonPath("$.product").value("MariaDB"))
                .andExpect(jsonPath("$.latencyMillis").value(9));

        verify(service).testDatabase("project-1");
    }

    private ProjectSettingsView settings(String name) {
        return new ProjectSettingsView(
                new Project(
                        "project-1",
                        name,
                        "Description",
                        "/workspace/project",
                        List.of("spring-web"),
                        Instant.parse("2026-08-09T10:00:00Z"),
                        "completed",
                        100,
                        12,
                        8,
                        List.of("local")
                ),
                List.of(new AnalyzerOption("spring-web", "Spring Web", "source", true)),
                DatabaseConfigurationView.unconfigured()
        );
    }
}
