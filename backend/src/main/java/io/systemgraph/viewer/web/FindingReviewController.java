package io.systemgraph.viewer.web;

import io.systemgraph.viewer.domain.FindingReviewModels.FindingReviewResponse;
import io.systemgraph.viewer.domain.FindingReviewModels.UpdateFindingReviewRequest;
import io.systemgraph.viewer.service.FindingReviewService;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{projectId}/findings")
public class FindingReviewController {
    private final FindingReviewService reviewService;

    public FindingReviewController(FindingReviewService reviewService) {
        this.reviewService = reviewService;
    }

    @PatchMapping("/{findingId}")
    public ResponseEntity<FindingReviewResponse> update(
            @PathVariable String projectId,
            @PathVariable String findingId,
            @Valid @RequestBody UpdateFindingReviewRequest request
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(reviewService.response(reviewService.update(
                        projectId,
                        findingId,
                        request.status(),
                        request.note(),
                        request.expiresAt()
                )));
    }
}
