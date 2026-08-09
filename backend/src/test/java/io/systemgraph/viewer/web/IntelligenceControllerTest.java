package io.systemgraph.viewer.web;

import io.systemgraph.viewer.domain.IntelligenceModels.FieldLineageReport;
import io.systemgraph.viewer.domain.IntelligenceModels.ReviewRoutingReport;
import io.systemgraph.viewer.domain.IntelligenceModels.ReviewRoutingRequest;
import io.systemgraph.viewer.domain.IntelligenceModels.RuntimeDivergenceReport;
import io.systemgraph.viewer.domain.IntelligenceModels.SystemLandscape;
import io.systemgraph.viewer.service.IntelligenceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class IntelligenceControllerTest {
    private IntelligenceService intelligence;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        intelligence = mock(IntelligenceService.class);
        mvc = MockMvcBuilders.standaloneSetup(new IntelligenceController(intelligence))
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @Test
    void exposesAllIntelligenceRoutesAsNoStoreJson() throws Exception {
        when(intelligence.runtimeDivergence("project")).thenReturn(new RuntimeDivergenceReport(
                "project", "snapshot", Instant.parse("2026-08-09T00:00:00Z"),
                Map.of("static_only", 0), 0, 0, false, "coverage", List.of()
        ));
        when(intelligence.landscape()).thenReturn(new SystemLandscape(
                List.of(), List.of(), 0, 0, "empty"
        ));
        when(intelligence.fieldLineage("project")).thenReturn(new FieldLineageReport(
                "project", "snapshot", 0, 0, 0, 0, "limitation", List.of()
        ));
        when(intelligence.reviewRouting(eq("project"), any())).thenReturn(new ReviewRoutingReport(
                "project", List.of("node"), List.of(), List.of(), List.of(), List.of(), "routed"
        ));

        mvc.perform(get("/api/projects/project/runtime-divergence"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.snapshotId").value("snapshot"));
        mvc.perform(get("/api/system/landscape"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.message").value("empty"));
        mvc.perform(get("/api/projects/project/field-lineage"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.limitation").value("limitation"));
        mvc.perform(post("/api/projects/project/review-routing")
                        .contentType("application/json")
                        .content("{\"nodeIds\":[\" node \",\"node\",null,\" \"]}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.requestedNodeIds[0]").value("node"));

        verify(intelligence).runtimeDivergence("project");
        verify(intelligence).landscape();
        verify(intelligence).fieldLineage("project");
        ArgumentCaptor<ReviewRoutingRequest> request = ArgumentCaptor.forClass(ReviewRoutingRequest.class);
        verify(intelligence).reviewRouting(eq("project"), request.capture());
        assertThat(request.getValue().nodeIds()).containsExactly("node");
    }
}
