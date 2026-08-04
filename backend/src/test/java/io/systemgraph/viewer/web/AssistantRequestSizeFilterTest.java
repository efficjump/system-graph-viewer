package io.systemgraph.viewer.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.systemgraph.viewer.config.AssistantProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class AssistantRequestSizeFilterTest {
    @Test
    void rejectsOversizedAssistantBodiesBeforeControllerDeserialization() throws Exception {
        AssistantRequestSizeFilter filter = new AssistantRequestSizeFilter(
                properties(64),
                new ObjectMapper()
        );
        MockHttpServletRequest request = request("x".repeat(65));
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (ignoredRequest, ignoredResponse) -> {
            throw new AssertionError("The oversized request must not reach the controller.");
        });

        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(response.getContentAsString())
                .contains("ASSISTANT_REQUEST_TOO_LARGE")
                .doesNotContain("x".repeat(20));
    }

    @Test
    void replaysAnAcceptedBodyToTheControllerChain() throws Exception {
        AssistantRequestSizeFilter filter = new AssistantRequestSizeFilter(
                properties(1_024),
                new ObjectMapper()
        );
        String body = "{\"question\":\"safe\"}";
        MockHttpServletRequest request = request(body);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> observed = new AtomicReference<>();

        filter.doFilter(request, response, (wrappedRequest, ignoredResponse) ->
                observed.set(new String(
                        wrappedRequest.getInputStream().readAllBytes(),
                        StandardCharsets.UTF_8
                ))
        );

        assertThat(observed).hasValue(body);
    }

    @Test
    void appliesTheSameLimitToQueryGenerationRequests() throws Exception {
        AssistantRequestSizeFilter filter = new AssistantRequestSizeFilter(
                properties(64),
                new ObjectMapper()
        );
        MockHttpServletRequest request = request(
                "/api/projects/project-1/queries/generate",
                "x".repeat(65)
        );
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (ignoredRequest, ignoredResponse) -> {
            throw new AssertionError("The oversized request must not reach the controller.");
        });

        assertThat(response.getStatus()).isEqualTo(413);
    }

    private MockHttpServletRequest request(String body) {
        return request("/api/projects/project-1/assistant/questions", body);
    }

    private MockHttpServletRequest request(String path, String body) {
        MockHttpServletRequest request = new MockHttpServletRequest(
                "POST",
                path
        );
        request.setContentType("application/json");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        return request;
    }

    private AssistantProperties properties(int maxRequestBytes) {
        return new AssistantProperties(
                "",
                "",
                "",
                "test-local",
                Duration.ofSeconds(1),
                Duration.ofSeconds(3),
                Duration.ofSeconds(1),
                64_000,
                4_000,
                12_000,
                8,
                12_000,
                6,
                24_000,
                6_000,
                maxRequestBytes,
                2
        );
    }
}
