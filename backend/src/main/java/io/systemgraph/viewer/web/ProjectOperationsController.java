package io.systemgraph.viewer.web;

import io.systemgraph.viewer.domain.OperationsModels.ConnectionTestResult;
import io.systemgraph.viewer.domain.OperationsModels.PatchProjectSettingsRequest;
import io.systemgraph.viewer.domain.OperationsModels.ProjectSettingsView;
import io.systemgraph.viewer.domain.OperationsModels.SourceFreshnessView;
import io.systemgraph.viewer.service.ProjectOperationsService;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{projectId}")
public class ProjectOperationsController {
    private final ProjectOperationsService operationsService;

    public ProjectOperationsController(ProjectOperationsService operationsService) {
        this.operationsService = operationsService;
    }

    @GetMapping("/settings")
    public ResponseEntity<ProjectSettingsView> settings(@PathVariable String projectId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(operationsService.settings(projectId));
    }

    @PatchMapping("/settings")
    public ResponseEntity<ProjectSettingsView> update(
            @PathVariable String projectId,
            @Valid @RequestBody PatchProjectSettingsRequest request
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(operationsService.update(projectId, request));
    }

    @PostMapping("/database/test")
    public ResponseEntity<ConnectionTestResult> testDatabase(@PathVariable String projectId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(operationsService.testDatabase(projectId));
    }

    @GetMapping("/freshness")
    public ResponseEntity<SourceFreshnessView> freshness(@PathVariable String projectId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(operationsService.freshness(projectId));
    }
}
