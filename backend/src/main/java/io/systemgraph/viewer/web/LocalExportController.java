package io.systemgraph.viewer.web;

import io.systemgraph.viewer.service.LocalExportService;
import io.systemgraph.viewer.service.LocalExportService.ExportArtifact;
import org.springframework.http.ContentDisposition;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/projects/{projectId}/exports")
public class LocalExportController {
    private final LocalExportService exports;

    public LocalExportController(LocalExportService exports) {
        this.exports = exports;
    }

    @GetMapping
    public ResponseEntity<byte[]> export(
            @PathVariable String projectId,
            @RequestParam(defaultValue = "markdown") String format
    ) {
        ExportArtifact artifact = exports.export(projectId, format);
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(artifact.filename(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(MediaType.parseMediaType(artifact.mediaType()))
                .contentLength(artifact.content().length)
                .body(artifact.content());
    }
}
