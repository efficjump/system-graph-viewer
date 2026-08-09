package io.systemgraph.viewer.web;

import io.systemgraph.viewer.domain.SnapshotDiffModels.SnapshotDiffResponse;
import io.systemgraph.viewer.service.SnapshotDiffService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{projectId}/changes")
public class SnapshotDiffController {
    private final SnapshotDiffService snapshotDiffService;

    public SnapshotDiffController(SnapshotDiffService snapshotDiffService) {
        this.snapshotDiffService = snapshotDiffService;
    }

    @GetMapping
    public ResponseEntity<SnapshotDiffResponse> changes(
            @PathVariable String projectId,
            @RequestParam(required = false) String baseSnapshotId,
            @RequestParam(required = false) String targetSnapshotId
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(snapshotDiffService.compare(projectId, baseSnapshotId, targetSnapshotId));
    }
}
