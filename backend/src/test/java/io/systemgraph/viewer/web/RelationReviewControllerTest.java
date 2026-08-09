package io.systemgraph.viewer.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.RelationReviewModels.RelationReviewDecision;
import io.systemgraph.viewer.domain.RelationReviewModels.RelationReviewListResponse;
import io.systemgraph.viewer.domain.RelationReviewModels.RelationReviewView;
import io.systemgraph.viewer.service.RelationReviewService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RelationReviewControllerTest {
    private RelationReviewService service;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        service = mock(RelationReviewService.class);
        ObjectMapper mapper = new ObjectMapper()
                .findAndRegisterModules()
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mvc = MockMvcBuilders.standaloneSetup(new RelationReviewController(service))
                .setControllerAdvice(new ApiExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .build();
    }

    @Test
    void listsReviewableRelationsWithoutCaching() throws Exception {
        RelationReviewView relation = view(
                RelationReviewDecision.DEFAULT,
                RelationReviewDecision.HIDDEN,
                true
        );
        when(service.list("project-1"))
                .thenReturn(new RelationReviewListResponse("project-1", List.of(relation)));

        mvc.perform(get("/api/projects/project-1/relation-reviews"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.projectId").value("project-1"))
                .andExpect(jsonPath("$.relations[0].relationId").value("relation:orders-customer"))
                .andExpect(jsonPath("$.relations[0].decision").value("default"))
                .andExpect(jsonPath("$.relations[0].storedDecision").value("hidden"))
                .andExpect(jsonPath("$.relations[0].expired").value(true));

        verify(service).list("project-1");
    }

    @Test
    void hidesAnInferredRelationWithANoteAndExpiry() throws Exception {
        Instant expiresAt = Instant.parse("2026-08-10T12:00:00Z");
        RelationReviewView relation = view(
                RelationReviewDecision.HIDDEN,
                RelationReviewDecision.HIDDEN,
                false
        );
        when(service.update(
                "project-1",
                "relation:orders-customer",
                RelationReviewDecision.HIDDEN,
                "Generated query false positive.",
                expiresAt
        )).thenReturn(relation);

        mvc.perform(patch(
                        "/api/projects/project-1/relation-reviews/relation:orders-customer"
                )
                        .contentType("application/json")
                        .content("""
                                {
                                  "decision": "hidden",
                                  "note": "Generated query false positive.",
                                  "expiresAt": "2026-08-10T12:00:00Z"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.relationId").value("relation:orders-customer"))
                .andExpect(jsonPath("$.decision").value("hidden"))
                .andExpect(jsonPath("$.storedDecision").value("hidden"))
                .andExpect(jsonPath("$.note").value("Generated query false positive."))
                .andExpect(jsonPath("$.expiresAt").value("2026-08-10T12:00:00Z"))
                .andExpect(jsonPath("$.expired").value(false));

        verify(service).update(
                "project-1",
                "relation:orders-customer",
                RelationReviewDecision.HIDDEN,
                "Generated query false positive.",
                expiresAt
        );
    }

    private RelationReviewView view(
            RelationReviewDecision decision,
            RelationReviewDecision storedDecision,
            boolean expired
    ) {
        return new RelationReviewView(
                "relation:orders-customer",
                "table:app.orders",
                "table:app.customers",
                "sql-join",
                "sql-join-inference",
                0.82,
                decision,
                storedDecision,
                "Generated query false positive.",
                Instant.parse("2026-08-09T12:00:00Z"),
                Instant.parse("2026-08-10T12:00:00Z"),
                expired,
                List.of(new Evidence("queries/orders.sql", 12, 12, "join customers"))
        );
    }
}
