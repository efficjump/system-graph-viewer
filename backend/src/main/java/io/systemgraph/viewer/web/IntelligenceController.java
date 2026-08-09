package io.systemgraph.viewer.web;

import io.systemgraph.viewer.domain.IntelligenceModels.FieldLineageReport;
import io.systemgraph.viewer.domain.IntelligenceModels.ReviewRoutingReport;
import io.systemgraph.viewer.domain.IntelligenceModels.ReviewRoutingRequest;
import io.systemgraph.viewer.domain.IntelligenceModels.RuntimeDivergenceReport;
import io.systemgraph.viewer.domain.IntelligenceModels.SystemLandscape;
import io.systemgraph.viewer.service.IntelligenceService;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class IntelligenceController {
    private final IntelligenceService intelligence;

    public IntelligenceController(IntelligenceService intelligence) {
        this.intelligence = intelligence;
    }

    @GetMapping("/api/projects/{projectId}/runtime-divergence")
    public ResponseEntity<RuntimeDivergenceReport> runtimeDivergence(@PathVariable String projectId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(intelligence.runtimeDivergence(projectId));
    }

    @GetMapping("/api/system/landscape")
    public ResponseEntity<SystemLandscape> landscape() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(intelligence.landscape());
    }

    @GetMapping("/api/projects/{projectId}/field-lineage")
    public ResponseEntity<FieldLineageReport> fieldLineage(@PathVariable String projectId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(intelligence.fieldLineage(projectId));
    }

    @PostMapping("/api/projects/{projectId}/review-routing")
    public ResponseEntity<ReviewRoutingReport> reviewRouting(
            @PathVariable String projectId,
            @Valid @RequestBody ReviewRoutingRequest request
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(intelligence.reviewRouting(projectId, request));
    }
}
