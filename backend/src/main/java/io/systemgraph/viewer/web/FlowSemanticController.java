package io.systemgraph.viewer.web;

import io.systemgraph.viewer.domain.FlowSemanticModels.FlowExplanation;
import io.systemgraph.viewer.domain.FlowSemanticModels.FlowExplanationRequest;
import io.systemgraph.viewer.domain.FlowSemanticModels.FlowSearchRequest;
import io.systemgraph.viewer.domain.FlowSemanticModels.FlowSearchResponse;
import io.systemgraph.viewer.service.FlowSemanticService;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{projectId}/flows")
public class FlowSemanticController {
    private final FlowSemanticService semanticService;

    public FlowSemanticController(FlowSemanticService semanticService) {
        this.semanticService = semanticService;
    }

    @PostMapping("/search")
    public ResponseEntity<FlowSearchResponse> search(
            @PathVariable String projectId,
            @Valid @RequestBody FlowSearchRequest request
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(semanticService.search(projectId, request));
    }

    @PostMapping("/explanation")
    public ResponseEntity<FlowExplanation> explanation(
            @PathVariable String projectId,
            @Valid @RequestBody FlowExplanationRequest request
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(semanticService.explain(projectId, request.flowId(), request.language()));
    }
}
