package io.systemgraph.viewer.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import io.systemgraph.viewer.domain.FindingReviewModels.FindingReview;
import io.systemgraph.viewer.domain.FindingReviewModels.FindingReviewResponse;
import io.systemgraph.viewer.domain.FindingReviewModels.FindingReviewStatus;
import io.systemgraph.viewer.service.FindingReviewService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;

import java.time.Instant;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class FindingReviewControllerTest {
    private FindingReviewService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(FindingReviewService.class);
        ObjectMapper mapper = new ObjectMapper()
                .findAndRegisterModules()
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mvc = MockMvcBuilders.standaloneSetup(new FindingReviewController(service))
                .setControllerAdvice(new ApiExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .build();
    }

    @Test
    void suppressesAFindingWithANoteAndExpiry() throws Exception {
        Instant updatedAt = Instant.parse("2026-08-09T12:00:00Z");
        Instant expiresAt = Instant.parse("2026-08-10T12:00:00Z");
        FindingReview review = new FindingReview(
                "finding:cycle",
                FindingReviewStatus.SUPPRESSED,
                "Accepted for one day.",
                updatedAt,
                expiresAt
        );
        FindingReviewResponse response = new FindingReviewResponse(
                review.findingId(),
                review.status(),
                review.status(),
                review.note(),
                review.updatedAt(),
                review.expiresAt(),
                false
        );
        when(service.update(
                "project-1",
                "finding:cycle",
                FindingReviewStatus.SUPPRESSED,
                "Accepted for one day.",
                expiresAt
        )).thenReturn(review);
        when(service.response(review)).thenReturn(response);

        mvc.perform(patch("/api/projects/project-1/findings/finding:cycle")
                        .contentType("application/json")
                        .content("""
                                {
                                  "status": "suppressed",
                                  "note": "Accepted for one day.",
                                  "expiresAt": "2026-08-10T12:00:00Z"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.findingId").value("finding:cycle"))
                .andExpect(jsonPath("$.status").value("suppressed"))
                .andExpect(jsonPath("$.effectiveStatus").value("suppressed"))
                .andExpect(jsonPath("$.expiresAt").value("2026-08-10T12:00:00Z"))
                .andExpect(jsonPath("$.expired").value(false));

        verify(service).update(
                "project-1",
                "finding:cycle",
                FindingReviewStatus.SUPPRESSED,
                "Accepted for one day.",
                expiresAt
        );
    }
}
