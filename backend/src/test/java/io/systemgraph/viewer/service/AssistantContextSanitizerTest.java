package io.systemgraph.viewer.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AssistantContextSanitizerTest {
    private final AssistantContextSanitizer sanitizer = new AssistantContextSanitizer();

    @Test
    void redactsCredentialLikeValuesBeforeModelContextIsBuilt() {
        String source = """
                database.password=plain-value
                api_key: another-value
                <accessToken>xml-value</accessToken>
                jdbc:test?token=query-value&mode=read
                {"password":"json-value","mode":"read"}
                private static final String accessToken = "java-value";
                database.url=jdbc:mariadb://graph_user:uri-value@127.0.0.1/orders
                Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.payload.signature
                Cookie: session_id=cookie-value
                signing-key: |
                  line-one
                  line-two
                embedded = "-----BEGIN PRIVATE KEY-----
                private-key-material
                -----END PRIVATE KEY-----"
                ordinary.setting=visible
                """;

        String sanitized = sanitizer.sanitize(source);

        assertThat(sanitized)
                .doesNotContain(
                        "plain-value",
                        "another-value",
                        "xml-value",
                        "query-value",
                        "json-value",
                        "java-value",
                        "uri-value",
                        "eyJhbGciOiJIUzI1NiJ9",
                        "cookie-value",
                        "line-one",
                        "line-two",
                        "private-key-material"
                )
                .contains("database.password=[REDACTED]")
                .contains("\"password\":[REDACTED]")
                .contains("graph_user:[REDACTED]@127.0.0.1")
                .contains("Authorization: [REDACTED]")
                .contains("ordinary.setting=visible");
    }
}
