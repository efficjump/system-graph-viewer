package io.systemgraph.viewer.web;

import io.systemgraph.viewer.domain.SnapshotDiffModels.ChangeCounts;
import io.systemgraph.viewer.domain.SnapshotDiffModels.DiffSummary;
import io.systemgraph.viewer.domain.SnapshotDiffModels.EntityType;
import io.systemgraph.viewer.domain.SnapshotDiffModels.SnapshotDiffResponse;
import io.systemgraph.viewer.domain.SnapshotDiffModels.SnapshotRef;
import io.systemgraph.viewer.service.SnapshotDiffService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SnapshotDiffControllerTest {
    private SnapshotDiffService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(SnapshotDiffService.class);
        mvc = MockMvcBuilders.standaloneSetup(new SnapshotDiffController(service))
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @Test
    void returnsASelectedSnapshotComparisonWithoutCaching() throws Exception {
        SnapshotRef base = new SnapshotRef(
                "snapshot-base",
                Instant.parse("2026-08-08T00:00:00Z"),
                "completed"
        );
        SnapshotRef target = new SnapshotRef(
                "snapshot-target",
                Instant.parse("2026-08-09T00:00:00Z"),
                "completed"
        );
        Map<EntityType, ChangeCounts> counts = new LinkedHashMap<>();
        for (EntityType type : EntityType.values()) {
            counts.put(type, type == EntityType.NODE
                    ? new ChangeCounts(1, 0, 0, 1)
                    : ChangeCounts.empty());
        }
        SnapshotDiffResponse response = new SnapshotDiffResponse(
                "project-1",
                true,
                "Compared retained snapshots.",
                base,
                target,
                List.of(target, base),
                new DiffSummary(1, 0, 0, 1, counts),
                List.of()
        );
        when(service.compare("project-1", "snapshot-base", "snapshot-target"))
                .thenReturn(response);

        mvc.perform(get("/api/projects/project-1/changes")
                        .param("baseSnapshotId", "snapshot-base")
                        .param("targetSnapshotId", "snapshot-target"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.projectId").value("project-1"))
                .andExpect(jsonPath("$.comparable").value(true))
                .andExpect(jsonPath("$.base.id").value("snapshot-base"))
                .andExpect(jsonPath("$.target.id").value("snapshot-target"))
                .andExpect(jsonPath("$.availableSnapshots.length()").value(2))
                .andExpect(jsonPath("$.summary.total").value(1))
                .andExpect(jsonPath("$.summary.byEntityType.NODE.modified").value(1));

        verify(service).compare("project-1", "snapshot-base", "snapshot-target");
    }

    @Test
    void mapsInvalidSnapshotSelectionToTheStandardBadRequestProblem() throws Exception {
        when(service.compare("project-1", "foreign", null))
                .thenThrow(new IllegalArgumentException("Snapshot does not belong to project project-1."));

        mvc.perform(get("/api/projects/project-1/changes")
                        .param("baseSnapshotId", "foreign"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.detail").value("Snapshot does not belong to project project-1."));
    }
}
