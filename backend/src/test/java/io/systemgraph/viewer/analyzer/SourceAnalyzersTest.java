package io.systemgraph.viewer.analyzer;

import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalysisContribution;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalysisContext;
import io.systemgraph.viewer.analyzer.impl.MyBatisSourceAnalyzer;
import io.systemgraph.viewer.analyzer.impl.JpaSourceAnalyzer;
import io.systemgraph.viewer.analyzer.impl.SqlSchemaSourceAnalyzer;
import io.systemgraph.viewer.analyzer.impl.SpringSourceAnalyzer;
import io.systemgraph.viewer.analyzer.impl.WebClientSourceAnalyzer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.READS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.FOREIGN_KEY;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.SQL_JOIN;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.WRITES;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.COLUMN;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.CLIENT_REQUEST;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.CONTROLLER;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.ENDPOINT;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.METHOD;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.TABLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class SourceAnalyzersTest {
    private static SourceAnalysisContext context;

    @TempDir
    Path temporaryDirectory;

    @BeforeAll
    static void fixture() throws IOException {
        Path root = Path.of("../samples/order-service").toRealPath();
        List<Path> files;
        try (var stream = Files.walk(root)) {
            files = stream.filter(Files::isRegularFile).toList();
        }
        context = new SourceAnalysisContext(root, files, 20_000, 2_097_152);
    }

    @Test
    void discoversSpringRoutesAndCollaboratorCalls() {
        SpringSourceAnalyzer analyzer = new SpringSourceAnalyzer();

        assertThat(analyzer.detect(context).detected()).isTrue();
        AnalysisContribution contribution = analyzer.analyze(context);

        assertThat(contribution.nodes())
                .filteredOn(node -> ENDPOINT.equals(node.type()))
                .extracting(node -> node.label())
                .contains(
                        "GET /api/orders/{orderId}",
                        "GET /api/orders",
                        "POST /api/orders",
                        "GET /api/customers/{customerId}/summary"
                );
        assertThat(contribution.edges())
                .anyMatch(edge -> edge.source().contains("OrderController#getOrder")
                        && edge.target().contains("OrderService#getOrder"));
        assertThat(contribution.nodes())
                .allSatisfy(node -> node.evidence().forEach(item ->
                        assertThat(item.relativePath()).doesNotStartWith("/")
                ));
    }

    @Test
    void parsesMultilineMappingsWithoutTurningThrownExceptionsIntoMethods() throws IOException {
        Path controller = temporaryDirectory.resolve("PageController.java");
        Files.writeString(controller, """
                package fixture;
                import org.springframework.web.bind.annotation.*;
                @RestController
                @RequestMapping(path = {"/api", "/internal"})
                class PageController {
                    @GetMapping(
                        path = "/page",
                        params = {"active=true"}
                    )
                    public String listPage(
                        @RequestParam(required = false) String query
                    ) {
                        if (query == null) {
                            throw new ResponseStatusException();
                        }
                        throw new IllegalArgumentException();
                    }
                }
                """);
        SourceAnalysisContext astContext = new SourceAnalysisContext(
                temporaryDirectory, List.of(controller), 20_000, 2_097_152
        );

        AnalysisContribution contribution = new SpringSourceAnalyzer().analyze(astContext);

        assertThat(contribution.nodes())
                .filteredOn(node -> ENDPOINT.equals(node.type()))
                .extracting(node -> node.label())
                .containsExactlyInAnyOrder("GET /api/page", "GET /internal/page");
        assertThat(contribution.nodes())
                .filteredOn(node -> ENDPOINT.equals(node.type()))
                .allSatisfy(node -> assertThat(node.evidence())
                        .singleElement()
                        .satisfies(item -> {
                            assertThat(item.startLine()).isEqualTo(6);
                            assertThat(item.excerpt()).isEqualTo("@GetMapping(");
                        }));
        assertThat(contribution.nodes())
                .filteredOn(node -> METHOD.equals(node.type()))
                .extracting(node -> node.label())
                .contains("listPage")
                .doesNotContain("ResponseStatusException", "IllegalArgumentException");
    }

    @Test
    void followsSelfCallsInsideLambdasAndMethodReferences() throws IOException {
        Path workflowService = temporaryDirectory.resolve("OrderWorkflowService.java");
        Path executionService = temporaryDirectory.resolve("OrderExecutionService.java");
        Files.writeString(workflowService, """
                package fixture;
                import java.util.function.Supplier;
                import java.util.function.Consumer;
                import org.springframework.stereotype.Service;
                @Service
                class OrderWorkflowService {
                    private final OrderExecutionService executionService = null;
                    public String execute(String orderId) {
                        register(this::writeAudit);
                        return withScope(() -> executeInternal(orderId));
                    }
                    private String executeInternal(String orderId) {
                        return executionService.commit(orderId);
                    }
                    private String withScope(Supplier<String> callback) { return callback.get(); }
                    private void register(Consumer<String> callback) { callback.accept("trace"); }
                    private void writeAudit(String value) {}
                }
                """);
        Files.writeString(executionService, """
                package fixture;
                import org.springframework.stereotype.Service;
                @Service
                class OrderExecutionService {
                    public String commit(String orderId) { return orderId; }
                }
                """);
        SourceAnalysisContext lambdaContext = new SourceAnalysisContext(
                temporaryDirectory, List.of(workflowService, executionService), 20_000, 2_097_152
        );

        AnalysisContribution contribution = new SpringSourceAnalyzer().analyze(lambdaContext);

        assertThat(contribution.edges())
                .anyMatch(edge -> edge.source().contains("OrderWorkflowService#execute(java.lang.String)")
                        && edge.target().contains("OrderWorkflowService#executeInternal(java.lang.String)"))
                .anyMatch(edge -> edge.source().contains("OrderWorkflowService#executeInternal(java.lang.String)")
                        && edge.target().contains("OrderExecutionService#commit(java.lang.String)"))
                .anyMatch(edge -> edge.source().contains("OrderWorkflowService#execute(java.lang.String)")
                        && edge.target().contains("OrderWorkflowService#writeAudit(java.lang.String)")
                        && "method-reference".equals(edge.attributes().get("invocationKind")));
    }

    @Test
    void discoversFrontendRequestsFromTemplatesAndApiClients() throws IOException {
        Path client = temporaryDirectory.resolve("orderApi.ts");
        Files.writeString(client, """
                const ORDER_BASE = '/api/orders';
                const orderClient = createApiClient(ORDER_BASE);

                export function submitOrder(orderId: string, origin: string) {
                  const submitUrl = `${origin}${ORDER_BASE}/${encodeURIComponent(orderId)}/submit`;
                  return fetchWithSessionRefresh(submitUrl, { method: 'POST', body: '{}' });
                }

                export async function loadOrder(orderId: string) {
                  return orderClient.get(`/${orderId}`);
                }
                """);
        SourceAnalysisContext webContext = new SourceAnalysisContext(
                temporaryDirectory, List.of(client), 20_000, 2_097_152
        );
        WebClientSourceAnalyzer analyzer = new WebClientSourceAnalyzer();

        assertThat(analyzer.detect(webContext).detected()).isTrue();
        AnalysisContribution contribution = analyzer.analyze(webContext);

        assertThat(contribution.nodes())
                .filteredOn(node -> CLIENT_REQUEST.equals(node.type()))
                .hasSize(2)
                .extracting(node -> node.attributes().get("httpMethod") + " " + node.attributes().get("path"))
                .containsExactlyInAnyOrder(
                        "POST /api/orders/{orderId}/submit",
                        "GET /api/orders/{orderId}"
                );
        assertThat(contribution.nodes())
                .extracting(node -> node.attributes().get("functionName"))
                .containsExactlyInAnyOrder("submitOrder", "loadOrder");
    }

    @Test
    void resolvesRepeatedLocalRouteVariablesWithinTheirFunctionScope() throws IOException {
        Path client = temporaryDirectory.resolve("orderListApi.ts");
        Files.writeString(client, """
                const orderClient = createApiClient('/api/orders');

                export const fetchCustomerOrders = async (customerId: string) => {
                  const endpointPath = `/customers/${customerId}`;
                  return orderClient.get(endpointPath);
                };

                export const fetchOrderLines = async (orderId: string) => {
                  const endpointPath = `/${orderId}/lines`;
                  return orderClient.get(endpointPath);
                };
                """);
        SourceAnalysisContext webContext = new SourceAnalysisContext(
                temporaryDirectory, List.of(client), 20_000, 2_097_152
        );

        AnalysisContribution contribution = new WebClientSourceAnalyzer().analyze(webContext);

        assertThat(contribution.nodes())
                .filteredOn(node -> CLIENT_REQUEST.equals(node.type()))
                .hasSize(2)
                .anySatisfy(node -> {
                    assertThat(node.attributes().get("functionName")).isEqualTo("fetchCustomerOrders");
                    assertThat(node.attributes().get("path")).isEqualTo("/api/orders/customers/{customerId}");
                })
                .anySatisfy(node -> {
                    assertThat(node.attributes().get("functionName")).isEqualTo("fetchOrderLines");
                    assertThat(node.attributes().get("path"))
                            .isEqualTo("/api/orders/{orderId}/lines");
                });
    }

    @Test
    void scansLargeBrowserScriptsWithoutRecursiveRegexFailure() throws IOException {
        Path client = temporaryDirectory.resolve("large-catalog-widget.js");
        Files.writeString(client, """
                const documentation = `%s`;
                const ORDER_BASE = '/api/orders';
                export function submitWidgetOrder(orderId) {
                  const endpoint = `${ORDER_BASE}/${orderId}/submit`;
                  return fetchWithSessionRefresh(endpoint, { method: 'POST' });
                }
                """.formatted("x".repeat(40_000)));
        SourceAnalysisContext webContext = new SourceAnalysisContext(
                temporaryDirectory, List.of(client), 20_000, 2_097_152
        );

        AnalysisContribution contribution = assertTimeoutPreemptively(
                Duration.ofSeconds(2),
                () -> new WebClientSourceAnalyzer().analyze(webContext)
        );

        assertThat(contribution.nodes()).singleElement().satisfies(node -> {
            assertThat(node.type()).isEqualTo(CLIENT_REQUEST);
            assertThat(node.attributes().get("path")).isEqualTo("/api/orders/{orderId}/submit");
        });
    }

    @Test
    void connectsJpaRepositoryOperationsToTheEntityTable() throws IOException {
        Path entity = temporaryDirectory.resolve("OrderQuote.java");
        Path repository = temporaryDirectory.resolve("OrderQuoteRepository.java");
        Path service = temporaryDirectory.resolve("QuoteService.java");
        Files.writeString(entity, """
                package fixture;
                import jakarta.persistence.*;
                @Entity
                @Table(name = "order_quotes")
                class OrderQuote {
                    @Id private String id;
                    @Column(name = "quote_number", nullable = false) private String quoteNumber;
                }
                """);
        Files.writeString(repository, """
                package fixture;
                import java.util.List;
                import org.springframework.data.jpa.repository.JpaRepository;
                interface OrderQuoteRepository extends JpaRepository<OrderQuote, String> {
                    List<OrderQuote> findByQuoteNumber(String quoteNumber);
                }
                """);
        Files.writeString(service, """
                package fixture;
                import org.springframework.stereotype.Service;
                @Service
                class QuoteService {
                    private final OrderQuoteRepository repository = null;
                    OrderQuote create(OrderQuote quote) { return repository.save(quote); }
                    java.util.List<OrderQuote> find(String number) {
                        return repository.findByQuoteNumber(number);
                    }
                }
                """);
        SourceAnalysisContext jpaContext = new SourceAnalysisContext(
                temporaryDirectory, List.of(entity, repository, service), 20_000, 2_097_152
        );

        JpaSourceAnalyzer analyzer = new JpaSourceAnalyzer();
        assertThat(analyzer.detect(jpaContext).detected()).isTrue();
        AnalysisContribution contribution = analyzer.analyze(jpaContext);

        assertThat(contribution.tables())
                .filteredOn(table -> "order_quotes".equals(table.name()))
                .singleElement()
                .satisfies(table -> assertThat(table.columns())
                        .extracting(column -> column.name())
                        .contains("id", "quote_number"));
        assertThat(contribution.nodes())
                .filteredOn(node -> TABLE.equals(node.type()) && "order_quotes".equals(node.label()))
                .singleElement()
                .satisfies(node -> assertThat(node.evidence())
                        .singleElement()
                        .satisfies(item -> {
                            assertThat(item.startLine()).isEqualTo(3);
                            assertThat(item.excerpt()).isEqualTo("@Entity");
                        }));
        assertThat(contribution.edges())
                .anyMatch(edge -> WRITES.equals(edge.type())
                        && edge.source().contains("OrderQuoteRepository#save(1)"))
                .anyMatch(edge -> READS.equals(edge.type())
                        && edge.source().contains("OrderQuoteRepository#findByQuoteNumber"))
                .allSatisfy(edge -> assertThat(edge.target()).isEqualTo("table:order_quotes"));
    }

    @Test
    void parsesStandardMyBatisDoctypeAnnotationsAndTableLineage() {
        MyBatisSourceAnalyzer analyzer = new MyBatisSourceAnalyzer();

        assertThat(analyzer.detect(context).detected()).isTrue();
        AnalysisContribution contribution = analyzer.analyze(context);

        assertThat(contribution.sqlStatements()).isGreaterThanOrEqualTo(7);
        assertThat(contribution.nodes())
                .filteredOn(node -> TABLE.equals(node.type()))
                .extracting(node -> node.label())
                .contains("orders", "order_items", "customers", "inventory");
        assertThat(contribution.edges())
                .anyMatch(edge -> READS.equals(edge.type()) && edge.target().equals("table:orders"))
                .anyMatch(edge -> WRITES.equals(edge.type()) && edge.target().equals("table:orders"))
                .anyMatch(edge -> SQL_JOIN.equals(edge.type()));
        assertThat(contribution.diagnostics())
                .noneMatch(item -> "MYBATIS_XML_INVALID".equals(item.code()));
    }

    @Test
    void parsesSqlDdlColumnsPrimaryKeysAndForeignKeysWithoutADatabaseConnection() {
        SqlSchemaSourceAnalyzer analyzer = new SqlSchemaSourceAnalyzer();

        assertThat(analyzer.detect(context).detected()).isTrue();
        AnalysisContribution contribution = analyzer.analyze(context);

        assertThat(contribution.tables())
                .filteredOn(table -> "orders".equalsIgnoreCase(table.name()))
                .singleElement()
                .satisfies(table -> {
                    assertThat(table.columns())
                            .extracting(column -> column.name().toLowerCase())
                            .contains("id", "customer_id", "status", "ordered_at");
                    assertThat(table.columns())
                            .filteredOn(column -> "id".equalsIgnoreCase(column.name()))
                            .singleElement()
                            .satisfies(column -> {
                                assertThat(column.primaryKey()).isTrue();
                                assertThat(column.nullable()).isFalse();
                            });
                });
        assertThat(contribution.nodes())
                .anyMatch(node -> COLUMN.equals(node.type())
                        && node.qualifiedName().equalsIgnoreCase("orders.customer_id"));
        assertThat(contribution.edges())
                .anyMatch(edge -> FOREIGN_KEY.equals(edge.type())
                        && edge.source().equals("table:orders")
                        && edge.target().equals("table:customers"));
    }

    @Test
    void doesNotTreatCteNamesOrDuplicateKeyUpdateColumnsAsTables() throws IOException {
        Path mapper = temporaryDirectory.resolve("Mapper.xml");
        Files.writeString(mapper, """
                <?xml version="1.0" encoding="UTF-8" ?>
                <mapper namespace="fixture.ResourceMapper">
                  <insert id="upsertExternalMap">
                    INSERT INTO tb_resource_external_map
                      (resource_id, external_pk_value, description)
                    VALUES
                      (#{resourceId}, #{externalPkValue}, #{description})
                    ON DUPLICATE KEY UPDATE
                      external_pk_value = VALUES(external_pk_value),
                      description = VALUES(description)
                  </insert>
                  <select id="selectHierarchy">
                    WITH RECURSIVE OrgHierarchy AS (
                      SELECT parent_org_cd FROM tb_org_code
                      UNION ALL
                      SELECT child.parent_org_cd
                      FROM tb_org_code child
                      JOIN OrgHierarchy parent ON parent.parent_org_cd = child.org_cd
                    )
                    SELECT parent_org_cd FROM OrgHierarchy
                  </select>
                </mapper>
                """);
        SourceAnalysisContext mapperContext = new SourceAnalysisContext(
                temporaryDirectory,
                List.of(mapper),
                20_000,
                2_097_152
        );

        AnalysisContribution contribution = new MyBatisSourceAnalyzer().analyze(mapperContext);

        assertThat(contribution.tables())
                .extracting(table -> table.name().toLowerCase())
                .contains("tb_resource_external_map", "tb_org_code")
                .doesNotContain("external_pk_value", "description", "orghierarchy");
        assertThat(contribution.edges())
                .filteredOn(edge -> WRITES.equals(edge.type()))
                .extracting(edge -> edge.target())
                .containsExactly("table:tb_resource_external_map");
    }

    @Test
    void usesTheSqlVerbResolvesStaticIncludesAndKeepsDynamicIdentifiersOutOfTheErd() throws IOException {
        Path module = temporaryDirectory.resolve("identity-service");
        Path mapper = module.resolve("src/main/resources/mapper/UserMapper.xml");
        Files.createDirectories(mapper.getParent());
        Files.writeString(module.resolve("build.gradle"), "plugins { id 'java' }");
        Files.writeString(mapper, """
                <?xml version="1.0" encoding="UTF-8" ?>
                <mapper namespace="fixture.UserMapper">
                  <sql id="fromTable">FROM ${tableName}</sql>
                  <select id="selectUsers">
                    SELECT ID, NAME
                    <include refid="fromTable">
                      <property name="tableName" value="TB_USER_MST"/>
                    </include>
                  </select>
                  <delete id="deleteUser">
                    UPDATE TB_USER_MST SET USE_YN = 'N' WHERE ID = #{id}
                  </delete>
                  <select id="selectDynamic">SELECT * FROM ${runtimeTable}</select>
                </mapper>
                """);
        SourceAnalysisContext mapperContext = new SourceAnalysisContext(
                temporaryDirectory,
                List.of(mapper),
                20_000,
                2_097_152
        );

        AnalysisContribution contribution = new MyBatisSourceAnalyzer().analyze(mapperContext);

        assertThat(contribution.edges())
                .anyMatch(edge -> READS.equals(edge.type()) && edge.target().equals("table:tb_user_mst"))
                .anyMatch(edge -> WRITES.equals(edge.type()) && edge.target().equals("table:tb_user_mst"));
        assertThat(contribution.tables())
                .extracting(table -> table.name().toLowerCase())
                .containsExactly("tb_user_mst");
        assertThat(contribution.diagnostics())
                .noneMatch(item -> "MYBATIS_INCLUDE_UNRESOLVED".equals(item.code()))
                .anyMatch(item -> "SQL_TABLE_DYNAMIC".equals(item.code()));
        assertThat(contribution.nodes())
                .filteredOn(node -> "sql-statement".equals(node.type()) && "deleteUser".equals(node.label()))
                .singleElement()
                .satisfies(node -> {
                    assertThat(node.attributes()).containsEntry("command", "UPDATE");
                    assertThat(node.attributes()).containsEntry("declaredCommand", "DELETE");
                });
    }

    @Test
    void scopesComponentsByModuleAndKeepsOverloadedMethodDeclarationsDistinct() throws IOException {
        Path firstModule = temporaryDirectory.resolve("service-a");
        Path secondModule = temporaryDirectory.resolve("service-b");
        Path firstSource = firstModule.resolve("src/main/java/fixture/HealthController.java");
        Path secondSource = secondModule.resolve("src/main/java/fixture/HealthController.java");
        Path userController = firstModule.resolve("src/main/java/fixture/UserController.java");
        Path userService = firstModule.resolve("src/main/java/fixture/UserService.java");
        Files.createDirectories(firstSource.getParent());
        Files.createDirectories(secondSource.getParent());
        Files.writeString(firstModule.resolve("build.gradle"), "plugins { id 'java' }");
        Files.writeString(secondModule.resolve("build.gradle"), "plugins { id 'java' }");
        Files.writeString(firstSource, """
                package fixture;
                @org.springframework.web.bind.annotation.RestController
                class HealthController { public String health() { return "ok"; } }
                """);
        Files.writeString(secondSource, """
                package fixture;
                @org.springframework.web.bind.annotation.RestController
                class HealthController { public String health() { return "ok"; } }
                """);
        Files.writeString(userController, """
                package fixture;
                @org.springframework.web.bind.annotation.RestController
                class UserController {
                  private final UserService userService = null;
                  public String create() { return userService.createUser("user"); }
                  private void clearCookie(Request request) {}
                  private void clearCookie(Request request, String path) {}
                }
                """);
        Files.writeString(userService, """
                package fixture;
                @org.springframework.stereotype.Service
                class UserService {
                  public String createUser(String user) { return user; }
                }
                """);
        SourceAnalysisContext springContext = new SourceAnalysisContext(
                temporaryDirectory,
                List.of(firstSource, secondSource, userController, userService),
                20_000,
                2_097_152
        );

        AnalysisContribution contribution = new SpringSourceAnalyzer().analyze(springContext);

        assertThat(contribution.nodes())
                .filteredOn(node -> CONTROLLER.equals(node.type())
                        && "fixture.HealthController".equals(node.qualifiedName()))
                .hasSize(2)
                .extracting(node -> node.attributes().get("module"))
                .containsExactlyInAnyOrder("service-a", "service-b");
        assertThat(contribution.nodes())
                .filteredOn(node -> METHOD.equals(node.type()) && "clearCookie".equals(node.label()))
                .hasSize(2)
                .extracting(node -> node.attributes().get("parameterCount"))
                .containsExactlyInAnyOrder(1, 2);
        assertThat(contribution.nodes())
                .filteredOn(node -> METHOD.equals(node.type()) && "createUser".equals(node.label()))
                .singleElement()
                .satisfies(node -> {
                    assertThat(node.evidence()).singleElement()
                            .satisfies(evidence -> assertThat(evidence.relativePath())
                                    .endsWith("UserService.java"));
                    assertThat(node.attributes()).containsEntry("declaration", true);
                });
        assertThat(contribution.edges())
                .anyMatch(edge -> "calls".equals(edge.type())
                        && edge.target().contains("UserService#createUser(java.lang.String)"));
    }

    @Test
    void analyzesLargeGeneratedSpringSourcesWithoutQuadraticEvidenceLookups() throws IOException {
        StringBuilder source = new StringBuilder("""
                package fixture;
                import org.springframework.web.bind.annotation.GetMapping;
                import org.springframework.web.bind.annotation.RestController;
                @RestController
                class LargeController {
                    private final OrderService service = null;
                """);
        for (int index = 0; index < 5_000; index++) {
            source.append("  @GetMapping(\"/items/").append(index).append("\")\n")
                    .append("  public String item").append(index)
                    .append("() { return service.find").append(index).append("(); }\n");
        }
        source.append("}\n");
        Path file = temporaryDirectory.resolve("LargeController.java");
        Files.writeString(file, source);
        SourceAnalysisContext largeContext = new SourceAnalysisContext(
                temporaryDirectory,
                List.of(file),
                20_000,
                2_097_152
        );

        AnalysisContribution contribution = assertTimeoutPreemptively(
                Duration.ofSeconds(30),
                () -> new SpringSourceAnalyzer().analyze(largeContext)
        );

        assertThat(contribution.nodes())
                .filteredOn(node -> ENDPOINT.equals(node.type()))
                .hasSize(5_000);
    }
}
