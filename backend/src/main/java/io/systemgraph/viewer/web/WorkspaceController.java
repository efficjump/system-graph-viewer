package io.systemgraph.viewer.web;

import io.systemgraph.viewer.domain.WorkspaceModels.WorkspaceContent;
import io.systemgraph.viewer.domain.WorkspaceModels.WorkspaceEntry;
import io.systemgraph.viewer.service.WorkspaceService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/projects/{projectId}/workspace")
public class WorkspaceController {
    private final WorkspaceService workspaceService;

    public WorkspaceController(WorkspaceService workspaceService) {
        this.workspaceService = workspaceService;
    }

    @GetMapping("/files")
    public ResponseEntity<List<WorkspaceEntry>> files(
            @PathVariable String projectId,
            @RequestParam(defaultValue = "") String path
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(workspaceService.list(projectId, path));
    }

    @GetMapping("/content")
    public ResponseEntity<WorkspaceContent> content(
            @PathVariable String projectId,
            @RequestParam String path
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(workspaceService.content(projectId, path));
    }
}
