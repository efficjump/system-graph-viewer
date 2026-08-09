package io.systemgraph.viewer.web;

import io.systemgraph.viewer.domain.QueryGenerationModels.QueryGenerationRequest;
import io.systemgraph.viewer.domain.QueryGenerationModels.QueryGenerationResponse;
import io.systemgraph.viewer.service.QueryGenerationService;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/projects/{projectId}/queries")
public class QueryGenerationController {
    private final QueryGenerationService queryGenerationService;

    public QueryGenerationController(QueryGenerationService queryGenerationService) {
        this.queryGenerationService = queryGenerationService;
    }

    @PostMapping("/generate")
    public ResponseEntity<QueryGenerationResponse> generate(
            @PathVariable String projectId,
            @Valid @RequestBody QueryGenerationRequest request
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(queryGenerationService.generate(projectId, request));
    }
}
