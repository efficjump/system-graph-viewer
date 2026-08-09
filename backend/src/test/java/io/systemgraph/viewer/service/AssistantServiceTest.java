package io.systemgraph.viewer.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.systemgraph.viewer.config.AnalysisProperties;
import io.systemgraph.viewer.config.AssistantProperties;
import io.systemgraph.viewer.domain.AssistantModels.AssistantQuestionRequest;
import io.systemgraph.viewer.domain.AssistantModels.ConversationMessage;
import io.systemgraph.viewer.domain.ProjectModels.CreateProjectRequest;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.repository.ProjectStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class AssistantServiceTest {
    @TempDir
    Path root;

    private HttpServer modelServer;
    private Project project;
    private ProjectService projectService;
    private ProjectStore store;
    private WorkspaceService workspaceService;
    private SourcePathPolicy pathPolicy;
    private ProxySelector originalProxySelector;

    @BeforeEach
    void setUp() throws IOException {
        originalProxySelector = ProxySelector.getDefault();
        Files.createDirectories(root.resolve("config"));
        Files.writeString(
                root.resolve("config/application.yml"),
                "database:\n  password: must-not-leave-context\n  schema: order_system\n"
        );
        pathPolicy = new SourcePathPolicy(new AnalysisProperties(
                List.of(root.toString()), 100, 4096, 12, ""
        ));
        store = new ProjectStore();
        projectService = new ProjectService(
                store,
                pathPolicy,
                new SourceBrowserService(pathPolicy),
                mock(DatabaseConnectionService.class)
        );
        project = projectService.create(new CreateProjectRequest(
                "assistant",
                "assistant fixture",
                root.toString(),
                List.of("Auto-detect"),
                null,
                null,
                null,
                null,
                null,
                null,
                null
        ));
        workspaceService = new WorkspaceService(projectService, pathPolicy);
    }

    @AfterEach
    void tearDown() {
        ProxySelector.setDefault(originalProxySelector);
        if (modelServer != null) {
            modelServer.stop(0);
        }
    }

    @Test
    void callsOnlyTheConfiguredLocalProviderWithSanitizedBoundedContext() throws IOException {
        ProxySelector.setDefault(new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                return List.of(new Proxy(
                        Proxy.Type.HTTP,
                        new InetSocketAddress("127.0.0.1", 1)
                ));
            }

            @Override
            public void connectFailed(URI uri, SocketAddress address, IOException exception) {
            }
        });
        AtomicReference<String> requestBody = new AtomicReference<>();
        AtomicReference<String> authorization = new AtomicReference<>();
        modelServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        modelServer.createContext("/v1/models", exchange ->
                respond(exchange, 200, "{\"data\":[]}"));
        modelServer.createContext("/v1/chat/completions", exchange -> {
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            respond(
                    exchange,
                    200,
                    "{\"choices\":[{\"message\":{\"content\":\"설정 파일은 order_system 스키마를 사용합니다. [source 1]\"}}]}"
            );
        });
        modelServer.start();

        AssistantService service = service(properties(
                "http://127.0.0.1:" + modelServer.getAddress().getPort() + "/v1",
                "test-model",
                "local-test-key"
        ));
        var status = service.status();
        var response = service.ask(project.id(), new AssistantQuestionRequest(
                "이 설정 파일의 역할을 설명해줘",
                "config/application.yml",
                null,
                List.of(
                        new ConversationMessage("user", "이전 질문"),
                        new ConversationMessage("assistant", "이전 답변")
                )
        ));

        assertThat(status.available()).isTrue();
        assertThat(response.configured()).isTrue();
        assertThat(response.grounded()).isTrue();
        assertThat(response.answer()).contains("order_system", "[source 1]");
        assertThat(response.sources()).singleElement()
                .satisfies(source -> assertThat(source.path()).isEqualTo("config/application.yml"));
        assertThat(authorization.get()).isEqualTo("Bearer local-test-key");
        assertThat(requestBody.get())
                .contains("test-model", "이 설정 파일의 역할", "이전 질문", "[REDACTED]")
                .doesNotContain("must-not-leave-context");
    }

    @Test
    void rejectsSelectedTextThatDoesNotBelongToTheCurrentFile() {
        AssistantService service = service(properties("", "", ""));

        assertThatThrownBy(() -> service.ask(project.id(), new AssistantQuestionRequest(
                "선택 코드를 설명해줘",
                "config/application.yml",
                "fabricated source text",
                List.of()
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("verified current file");
    }

    @Test
    void doesNotMarkAnAnswerGroundedWhenTheModelInventsACitation() throws IOException {
        modelServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        modelServer.createContext("/v1/chat/completions", exchange -> respond(
                exchange,
                200,
                "{\"choices\":[{\"message\":{\"content\":\"확인되지 않은 설명입니다. [source 99]\"}}]}"
        ));
        modelServer.start();
        AssistantService service = service(properties(
                "http://127.0.0.1:" + modelServer.getAddress().getPort() + "/v1",
                "test-model",
                ""
        ));

        var response = service.ask(project.id(), new AssistantQuestionRequest(
                "이 설정 파일을 설명해줘",
                "config/application.yml",
                null,
                List.of()
        ));

        assertThat(response.grounded()).isFalse();
        assertThat(response.answer()).contains("[unverified source]").doesNotContain("[source 99]");
        assertThat(response.sources()).isEmpty();
    }

    @Test
    void returnsEvidenceAndAnHonestNoticeWhenNoModelIsConfigured() {
        AssistantService service = service(properties("", "", ""));

        var response = service.ask(project.id(), new AssistantQuestionRequest(
                "이 파일을 설명해줘",
                "config/application.yml",
                null,
                List.of()
        ));

        assertThat(response.configured()).isFalse();
        assertThat(response.grounded()).isFalse();
        assertThat(response.answer()).contains("AI 답변은 생성하지 않았습니다");
        assertThat(response.sources()).singleElement()
                .satisfies(source -> assertThat(source.excerpt())
                        .contains("[REDACTED]")
                        .doesNotContain("must-not-leave-context"));
    }

    @Test
    void acquiresCapacityBeforeBuildingWorkspaceContext() throws Exception {
        CountDownLatch requestStarted = new CountDownLatch(1);
        CountDownLatch releaseResponse = new CountDownLatch(1);
        modelServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        modelServer.createContext("/v1/chat/completions", exchange -> {
            requestStarted.countDown();
            try {
                releaseResponse.await(3, TimeUnit.SECONDS);
                respond(
                        exchange,
                        200,
                        "{\"choices\":[{\"message\":{\"content\":\"확인했습니다. [source 1]\"}}]}"
                );
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                exchange.close();
            }
        });
        modelServer.start();

        WorkspaceService observedWorkspace = spy(workspaceService);
        AssistantProperties limited = properties(
                "http://127.0.0.1:" + modelServer.getAddress().getPort() + "/v1",
                "test-model",
                "",
                1
        );
        AssistantService service = new AssistantService(
                limited,
                projectService,
                store,
                observedWorkspace,
                pathPolicy,
                new AssistantContextSanitizer(),
                new ObjectMapper()
        );
        AssistantQuestionRequest request = new AssistantQuestionRequest(
                "이 파일을 설명해줘",
                "config/application.yml",
                null,
                List.of()
        );
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> first = executor.submit(() -> service.ask(project.id(), request));
            assertThat(requestStarted.await(3, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> service.ask(project.id(), request))
                    .isInstanceOf(AssistantCapacityException.class);
            verify(observedWorkspace, times(1))
                    .content(project.id(), "config/application.yml");

            releaseResponse.countDown();
            first.get(3, TimeUnit.SECONDS);
        } finally {
            releaseResponse.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void alsoLimitsUnconfiguredContextBuildingAndReleasesCapacityAfterTheNotice() throws Exception {
        CountDownLatch contextStarted = new CountDownLatch(1);
        CountDownLatch releaseContext = new CountDownLatch(1);
        WorkspaceService observedWorkspace = spy(workspaceService);
        doAnswer(invocation -> {
            contextStarted.countDown();
            releaseContext.await(3, TimeUnit.SECONDS);
            return workspaceService.content(
                    invocation.getArgument(0),
                    invocation.getArgument(1)
            );
        }).when(observedWorkspace).content(project.id(), "config/application.yml");
        AssistantProperties limited = properties("", "", "", 1);
        AssistantService service = new AssistantService(
                limited,
                projectService,
                store,
                observedWorkspace,
                pathPolicy,
                new AssistantContextSanitizer(),
                new ObjectMapper()
        );
        AssistantQuestionRequest request = new AssistantQuestionRequest(
                "이 파일을 설명해줘",
                "config/application.yml",
                null,
                List.of()
        );
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> first = executor.submit(() -> service.ask(project.id(), request));
            assertThat(contextStarted.await(3, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> service.ask(project.id(), request))
                    .isInstanceOf(AssistantCapacityException.class);
            verify(observedWorkspace, times(1))
                    .content(project.id(), "config/application.yml");

            releaseContext.countDown();
            first.get(3, TimeUnit.SECONDS);
            assertThat(service.ask(project.id(), request).configured()).isFalse();
            verify(observedWorkspace, times(2))
                    .content(project.id(), "config/application.yml");
        } finally {
            releaseContext.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void releasesCapacityWhenWorkspaceContextValidationFails() throws IOException {
        modelServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        modelServer.createContext("/v1/chat/completions", exchange -> respond(
                exchange,
                200,
                "{\"choices\":[{\"message\":{\"content\":\"확인했습니다. [source 1]\"}}]}"
        ));
        modelServer.start();
        AssistantService service = service(properties(
                "http://127.0.0.1:" + modelServer.getAddress().getPort() + "/v1",
                "test-model",
                "",
                1
        ));

        assertThatThrownBy(() -> service.ask(project.id(), new AssistantQuestionRequest(
                "선택 코드를 설명해줘",
                "config/application.yml",
                "fabricated source text",
                List.of()
        )))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("verified current file");

        var response = service.ask(project.id(), new AssistantQuestionRequest(
                "이 파일을 설명해줘",
                "config/application.yml",
                null,
                List.of()
        ));
        assertThat(response.answer()).contains("확인했습니다");
    }

    private AssistantService service(AssistantProperties properties) {
        return new AssistantService(
                properties,
                projectService,
                store,
                workspaceService,
                pathPolicy,
                new AssistantContextSanitizer(),
                new ObjectMapper()
        );
    }

    private AssistantProperties properties(String endpoint, String model, String apiKey) {
        return properties(endpoint, model, apiKey, 2);
    }

    private AssistantProperties properties(
            String endpoint,
            String model,
            String apiKey,
            int maxConcurrentRequests
    ) {
        return new AssistantProperties(
                endpoint,
                apiKey,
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
                maxConcurrentRequests
        );
    }

    private void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
