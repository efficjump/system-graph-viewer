package io.systemgraph.viewer.web;

import io.systemgraph.viewer.domain.OperationsModels.LocalSystemHealth;
import io.systemgraph.viewer.service.OperationsHealthService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/system")
public class OperationsHealthController {
    private final OperationsHealthService healthService;

    public OperationsHealthController(OperationsHealthService healthService) {
        this.healthService = healthService;
    }

    @GetMapping("/health")
    public ResponseEntity<LocalSystemHealth> health(
            @RequestParam(required = false) String projectId
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(healthService.health(projectId));
    }
}
