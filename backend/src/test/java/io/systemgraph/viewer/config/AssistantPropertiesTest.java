package io.systemgraph.viewer.config;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AssistantPropertiesTest {
    @Test
    void buildsOpenAiCompatibleUrisForAllowlistedLocalHosts() {
        AssistantProperties properties = properties("http://127.0.0.1:11434/v1", "local-model");

        assertThat(properties.configured()).isTrue();
        assertThat(properties.completionUri().toString())
                .isEqualTo("http://127.0.0.1:11434/v1/chat/completions");
        assertThat(properties.modelsUri().toString())
                .isEqualTo("http://127.0.0.1:11434/v1/models");
        assertThat(properties.endpointLabel()).isEqualTo("127.0.0.1:11434");
    }

    @Test
    void rejectsRemoteAndCredentialBearingEndpoints() {
        assertThatThrownBy(() -> properties("https://example.com/v1", "model").validatedEndpoint())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("local host");
        assertThatThrownBy(() -> properties("http://user:password@localhost:11434/v1", "model").validatedEndpoint())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("local host");
    }

    @Test
    void clampsResourceLimitsToSafeMaximums() {
        AssistantProperties properties = new AssistantProperties(
                "",
                "",
                "",
                "",
                null,
                null,
                null,
                Integer.MAX_VALUE,
                Integer.MAX_VALUE,
                Integer.MAX_VALUE,
                Integer.MAX_VALUE,
                Integer.MAX_VALUE,
                Integer.MAX_VALUE,
                Integer.MAX_VALUE,
                Integer.MAX_VALUE,
                Integer.MAX_VALUE,
                Integer.MAX_VALUE
        );

        assertThat(properties.maxResponseBytes()).isEqualTo(8 * 1_048_576);
        assertThat(properties.maxQuestionChars()).isEqualTo(8_000);
        assertThat(properties.maxSelectedTextChars()).isEqualTo(24_000);
        assertThat(properties.maxHistoryMessages()).isEqualTo(32);
        assertThat(properties.maxRequestBytes()).isEqualTo(1_048_576);
        assertThat(properties.maxConcurrentRequests()).isEqualTo(8);
        assertThat(properties.statusTimeout()).isEqualTo(Duration.ofSeconds(30));
    }

    private AssistantProperties properties(String endpoint, String model) {
        return new AssistantProperties(
                endpoint,
                "",
                model,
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
                131_072,
                2
        );
    }
}
