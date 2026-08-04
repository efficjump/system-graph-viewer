package io.systemgraph.viewer.web;

import io.systemgraph.viewer.domain.AssistantModels.AssistantQuestionRequest;
import io.systemgraph.viewer.domain.AssistantModels.AssistantQuestionResponse;
import io.systemgraph.viewer.domain.AssistantModels.AssistantStatus;
import io.systemgraph.viewer.service.AssistantService;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class AssistantController {
    private final AssistantService assistantService;

    public AssistantController(AssistantService assistantService) {
        this.assistantService = assistantService;
    }

    @GetMapping("/assistant/status")
    public ResponseEntity<AssistantStatus> status() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(assistantService.status());
    }

    @PostMapping("/projects/{projectId}/assistant/questions")
    public ResponseEntity<AssistantQuestionResponse> question(
            @PathVariable String projectId,
            @Valid @RequestBody AssistantQuestionRequest request
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(assistantService.ask(projectId, request));
    }
}
