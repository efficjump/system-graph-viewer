package io.systemgraph.viewer.web;

import io.systemgraph.viewer.domain.OperationsModels.AnalysisCommandView;
import io.systemgraph.viewer.domain.OperationsModels.AnalysisQueueView;
import io.systemgraph.viewer.service.AnalysisService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class AnalysisOperationsController {
    private final AnalysisService analysisService;

    public AnalysisOperationsController(AnalysisService analysisService) {
        this.analysisService = analysisService;
    }

    @GetMapping("/analysis-queue")
    public ResponseEntity<AnalysisQueueView> queue() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(analysisService.queue());
    }

    @PostMapping("/analysis-runs/{runId}/cancel")
    public ResponseEntity<AnalysisCommandView> cancel(@PathVariable String runId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(analysisService.cancelRun(runId));
    }

    @PostMapping("/analysis-runs/{runId}/retry")
    public ResponseEntity<AnalysisCommandView> retry(@PathVariable String runId) {
        return ResponseEntity.accepted()
                .cacheControl(CacheControl.noStore())
                .body(analysisService.retry(runId));
    }
}
