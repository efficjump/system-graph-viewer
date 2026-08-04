package io.systemgraph.viewer.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;

@ConfigurationProperties(prefix = "system-graph.assistant")
public record AssistantProperties(
        String endpoint,
        String apiKey,
        String model,
        String provider,
        Duration connectTimeout,
        Duration requestTimeout,
        Duration statusTimeout,
        int maxResponseBytes,
        int maxQuestionChars,
        int maxSelectedTextChars,
        int maxHistoryMessages,
        int maxHistoryChars,
        int maxContextSources,
        int maxContextChars,
        int maxSourceChars,
        int maxRequestBytes,
        int maxConcurrentRequests
) {
    private static final int MAX_RESPONSE_BYTES = 8 * 1_048_576;
    private static final int MAX_QUESTION_CHARS = 8_000;
    private static final int MAX_SELECTED_TEXT_CHARS = 24_000;
    private static final int MAX_HISTORY_MESSAGES = 32;
    private static final int MAX_HISTORY_CHARS = 128_000;
    private static final int MAX_CONTEXT_SOURCES = 24;
    private static final int MAX_CONTEXT_CHARS = 128_000;
    private static final int MAX_SOURCE_CHARS = 24_000;
    private static final int MAX_REQUEST_BYTES = 1_048_576;
    private static final int MAX_CONCURRENT_REQUESTS = 8;
    private static final Set<String> ALLOWED_HOSTS = Set.of(
            "localhost",
            "127.0.0.1",
            "::1",
            "host.docker.internal"
    );

    public AssistantProperties {
        endpoint = clean(endpoint);
        apiKey = clean(apiKey);
        model = clean(model);
        provider = clean(provider);
        provider = provider.isBlank() ? "OpenAI-compatible local" : provider;
        connectTimeout = positive(connectTimeout, Duration.ofSeconds(2));
        requestTimeout = positive(requestTimeout, Duration.ofSeconds(120));
        statusTimeout = positive(statusTimeout, Duration.ofSeconds(30));
        maxResponseBytes = boundedPositive(maxResponseBytes, 1_048_576, MAX_RESPONSE_BYTES);
        maxQuestionChars = boundedPositive(maxQuestionChars, 4_000, MAX_QUESTION_CHARS);
        maxSelectedTextChars = boundedPositive(
                maxSelectedTextChars, 12_000, MAX_SELECTED_TEXT_CHARS
        );
        maxHistoryMessages = boundedPositive(maxHistoryMessages, 8, MAX_HISTORY_MESSAGES);
        maxHistoryChars = boundedPositive(maxHistoryChars, 12_000, MAX_HISTORY_CHARS);
        maxContextSources = boundedPositive(maxContextSources, 6, MAX_CONTEXT_SOURCES);
        maxContextChars = boundedPositive(maxContextChars, 24_000, MAX_CONTEXT_CHARS);
        maxSourceChars = boundedPositive(maxSourceChars, 6_000, MAX_SOURCE_CHARS);
        maxRequestBytes = boundedPositive(maxRequestBytes, 131_072, MAX_REQUEST_BYTES);
        maxConcurrentRequests = boundedPositive(
                maxConcurrentRequests, 2, MAX_CONCURRENT_REQUESTS
        );
    }

    public boolean configured() {
        return !endpoint.isBlank() && !model.isBlank();
    }

    public URI completionUri() {
        URI configuredEndpoint = validatedEndpoint();
        String path = configuredEndpoint.getPath() == null ? "" : configuredEndpoint.getPath();
        if (stripTrailingSlash(path).endsWith("/chat/completions")) {
            return configuredEndpoint;
        }
        return appendPath(configuredEndpoint, "chat/completions");
    }

    public URI modelsUri() {
        URI configuredEndpoint = validatedEndpoint();
        String path = stripTrailingSlash(configuredEndpoint.getPath());
        if (path.endsWith("/chat/completions")) {
            path = path.substring(0, path.length() - "/chat/completions".length());
        }
        URI base = withPath(configuredEndpoint, path);
        return appendPath(base, "models");
    }

    public String endpointLabel() {
        if (endpoint.isBlank()) {
            return "Not configured";
        }
        try {
            URI uri = validatedEndpoint();
            String host = "::1".equals(uri.getHost()) ? "[::1]" : uri.getHost();
            return uri.getPort() < 0 ? host : host + ":" + uri.getPort();
        } catch (IllegalArgumentException exception) {
            return "Invalid local endpoint";
        }
    }

    public URI validatedEndpoint() {
        if (endpoint.isBlank()) {
            throw new IllegalArgumentException("A local assistant endpoint is not configured.");
        }
        try {
            URI uri = new URI(endpoint);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            if (!Set.of("http", "https").contains(scheme)
                    || !ALLOWED_HOSTS.contains(host)
                    || uri.getUserInfo() != null
                    || uri.getFragment() != null) {
                throw new IllegalArgumentException(
                        "The assistant endpoint must use an allowed local host."
                );
            }
            return uri;
        } catch (URISyntaxException exception) {
            throw new IllegalArgumentException("The assistant endpoint is invalid.", exception);
        }
    }

    private static URI appendPath(URI uri, String suffix) {
        String base = stripTrailingSlash(uri.getPath());
        return withPath(uri, base + "/" + suffix);
    }

    private static URI withPath(URI uri, String path) {
        try {
            return new URI(
                    uri.getScheme(),
                    null,
                    uri.getHost(),
                    uri.getPort(),
                    path,
                    null,
                    null
            );
        } catch (URISyntaxException exception) {
            throw new IllegalArgumentException("The assistant endpoint is invalid.", exception);
        }
    }

    private static String stripTrailingSlash(String value) {
        String result = value == null ? "" : value;
        while (result.endsWith("/") && result.length() > 1) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private static String clean(String value) {
        return value == null ? "" : value.strip();
    }

    private static Duration positive(Duration value, Duration fallback) {
        return value == null || value.isZero() || value.isNegative() ? fallback : value;
    }

    private static int boundedPositive(int value, int fallback, int maximum) {
        return Math.min(value <= 0 ? fallback : value, maximum);
    }
}
