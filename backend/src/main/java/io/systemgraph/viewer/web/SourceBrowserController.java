package io.systemgraph.viewer.web;

import io.systemgraph.viewer.service.SourceBrowserService;
import io.systemgraph.viewer.service.SourceBrowserService.SourceDirectory;
import io.systemgraph.viewer.service.SourceBrowserService.SourceRoot;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/source-browser")
public class SourceBrowserController {
    private final SourceBrowserService sourceBrowserService;

    public SourceBrowserController(SourceBrowserService sourceBrowserService) {
        this.sourceBrowserService = sourceBrowserService;
    }

    @GetMapping("/roots")
    public ResponseEntity<List<SourceRoot>> roots() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(sourceBrowserService.roots());
    }

    @GetMapping("/directories")
    public ResponseEntity<SourceDirectory> directories(
            @RequestParam String rootId,
            @RequestParam(defaultValue = "") String path
    ) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(sourceBrowserService.browse(rootId, path));
    }
}
