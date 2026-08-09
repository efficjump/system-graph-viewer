package io.systemgraph.viewer.web;

import io.systemgraph.viewer.domain.RelationReviewModels.RelationReviewListResponse;
import io.systemgraph.viewer.domain.RelationReviewModels.RelationReviewView;
import io.systemgraph.viewer.domain.RelationReviewModels.UpdateRelationReviewRequest;
import io.systemgraph.viewer.service.RelationReviewService;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{projectId}/relation-reviews")
public class RelationReviewController {
    private final RelationReviewService reviewService;

    public RelationReviewController(RelationReviewService reviewService) {
        this.reviewService = reviewService;
    }

    @GetMapping
    public ResponseEntity<RelationReviewListResponse> list(@PathVariable String projectId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(reviewService.list(projectId));
    }

    @PatchMapping("/{relationId}")
    public ResponseEntity<RelationReviewView> update(
            @PathVariable String projectId,
            @PathVariable String relationId,
            @Valid @RequestBody UpdateRelationReviewRequest request
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(reviewService.update(
                        projectId,
                        relationId,
                        request.decision(),
                        request.note(),
                        request.expiresAt()
                ));
    }
}
