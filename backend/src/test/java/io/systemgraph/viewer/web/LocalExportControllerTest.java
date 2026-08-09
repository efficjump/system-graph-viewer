package io.systemgraph.viewer.web;

import io.systemgraph.viewer.service.LocalExportService;
import io.systemgraph.viewer.service.LocalExportService.ExportArtifact;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class LocalExportControllerTest {
    private LocalExportService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(LocalExportService.class);
        mvc = MockMvcBuilders.standaloneSetup(new LocalExportController(service))
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @Test
    void downloadsALocalArtifactWithoutCachingIt() throws Exception {
        byte[] report = "# Local report\n".getBytes(StandardCharsets.UTF_8);
        when(service.export("project-1", "markdown"))
                .thenReturn(new ExportArtifact(
                        "project-snapshot.md",
                        "text/markdown; charset=UTF-8",
                        report
                ));

        mvc.perform(get("/api/projects/project-1/exports").param("format", "markdown"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string(
                        "Content-Disposition",
                        containsString("project-snapshot.md")
                ))
                .andExpect(content().contentTypeCompatibleWith("text/markdown"))
                .andExpect(content().bytes(report));

        verify(service).export("project-1", "markdown");
    }
}
