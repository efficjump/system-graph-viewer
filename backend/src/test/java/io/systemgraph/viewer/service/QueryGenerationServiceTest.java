package io.systemgraph.viewer.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.systemgraph.viewer.config.AssistantProperties;
import io.systemgraph.viewer.config.QueryGenerationProperties;
import io.systemgraph.viewer.config.SensitiveDataProperties;
import io.systemgraph.viewer.domain.AssistantModels.AssistantTaskResult;
import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.GraphModels.AnalysisStatus;
import io.systemgraph.viewer.domain.GraphModels.ColumnInfo;
import io.systemgraph.viewer.domain.GraphModels.Coverage;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.domain.GraphModels.RelationInfo;
import io.systemgraph.viewer.domain.GraphModels.TableInfo;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.domain.QueryGenerationModels.QueryGenerationRequest;
import io.systemgraph.viewer.repository.ProjectStore;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QueryGenerationServiceTest {
    @Test
    void generatesAParameterizedQueryFromVerifiedSchemaReferences() {
        ProjectStore store = storeWithCatalog();
        AssistantService assistant = mock(AssistantService.class);
        when(assistant.completeTask(anyString(), anyString())).thenReturn(completed("""
                {
                  "sql":"SELECT o.id, c.email FROM sales.orders o JOIN sales.customers c ON o.customer_id = c.id WHERE o.status = :status",
                  "summary":"상태에 맞는 주문과 고객 이메일을 조회합니다.",
                  "dialect":"MariaDB",
                  "statementType":"SELECT",
                  "parameters":[{"name":"status","dataType":"VARCHAR(30)","description":"주문 상태"}],
                  "tableRefs":[{"ref":"T1","alias":"o"},{"ref":"T2","alias":"c"}],
                  "columnRefs":[{"ref":"T1","columns":["id","customer_id","status"]},{"ref":"T2","columns":["id","email"]}],
                  "assumptions":["한 주문은 customer_id로 고객과 연결됩니다."]
                }
                """));
        QueryGenerationService service = service(store, assistant, true);

        var response = service.generate("project", new QueryGenerationRequest(
                "완료 상태 주문과 고객 이메일을 조회해줘",
                List.of("table:orders"),
                "READ_ONLY",
                "ko"
        ));

        assertThat(response.generated()).isTrue();
        assertThat(response.readOnly()).isTrue();
        assertThat(response.statementType()).isEqualTo("SELECT");
        assertThat(response.sql()).contains("sales.orders", "sales.customers", ":status");
        assertThat(response.tables()).extracting(table -> table.tableId())
                .containsExactly("table:orders", "table:customers");
        assertThat(response.tables()).filteredOn(table -> table.tableId().equals("table:orders"))
                .singleElement()
                .satisfies(table -> assertThat(table.columns())
                        .contains("id", "customer_id", "status"));
        assertThat(response.parameters()).singleElement()
                .satisfies(parameter -> assertThat(parameter.name()).isEqualTo("status"));
        assertThat(response.warnings()).anyMatch(warning -> warning.contains("민감 데이터"));

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(assistant).completeTask(anyString(), prompt.capture());
        assertThat(prompt.getValue())
                .contains("schemaCatalog", "customer_id", "READ_ONLY", "Spring", "MariaDB")
                .doesNotContain("private-default-value");
    }

    @Test
    void rejectsColumnsThatAreAbsentFromTheAnalyzedCatalog() {
        ProjectStore store = storeWithCatalog();
        AssistantService assistant = mock(AssistantService.class);
        when(assistant.completeTask(anyString(), anyString())).thenReturn(completed("""
                {
                  "sql":"SELECT o.fabricated_column FROM sales.orders o",
                  "summary":"주문을 조회합니다.",
                  "dialect":"MariaDB",
                  "statementType":"SELECT",
                  "parameters":[],
                  "tableRefs":[{"ref":"T1","alias":"o"}],
                  "columnRefs":[{"ref":"T1","columns":["fabricated_column"]}],
                  "assumptions":[]
                }
                """));
        QueryGenerationService service = service(store, assistant, true);

        var response = service.generate("project", new QueryGenerationRequest(
                "주문을 조회해줘", List.of("table:orders"), "READ_ONLY", "ko"
        ));

        assertThat(response.generated()).isFalse();
        assertThat(response.sql()).isEmpty();
        assertThat(response.message()).contains("없는 컬럼");
    }

    @Test
    void rejectsMultipleStatementsAndUnboundedMutations() {
        ProjectStore store = storeWithCatalog();
        AssistantService assistant = mock(AssistantService.class);
        when(assistant.completeTask(anyString(), anyString())).thenReturn(
                completed("""
                        {"sql":"SELECT o.id FROM sales.orders o; DROP TABLE sales.orders", "summary":"주문 조회", "dialect":"MariaDB", "statementType":"SELECT", "parameters":[], "tableRefs":[{"ref":"T1","alias":"o"}], "columnRefs":[{"ref":"T1","columns":["id"]}], "assumptions":[]}
                        """),
                completed("""
                        {"sql":"UPDATE sales.orders SET status = :status", "summary":"주문 상태 변경", "dialect":"MariaDB", "statementType":"UPDATE", "parameters":[{"name":"status","dataType":"VARCHAR(30)","description":"상태"}], "tableRefs":[{"ref":"T1","alias":""}], "columnRefs":[{"ref":"T1","columns":["status"]}], "assumptions":[]}
                        """)
        );
        QueryGenerationService service = service(store, assistant, true);

        var multiple = service.generate("project", new QueryGenerationRequest(
                "주문을 조회해줘", List.of("table:orders"), "READ_ONLY", "ko"
        ));
        var mutation = service.generate("project", new QueryGenerationRequest(
                "모든 주문 상태를 바꿔줘", List.of("table:orders"), "ALLOW_MUTATION", "ko"
        ));

        assertThat(multiple.generated()).isFalse();
        assertThat(multiple.message()).contains("하나의 SQL");
        assertThat(mutation.generated()).isFalse();
        assertThat(mutation.message()).contains("WHERE");
    }

    @Test
    void returnsAnHonestUnavailableResultWithoutALocalModel() {
        ProjectStore store = storeWithCatalog();
        AssistantService assistant = mock(AssistantService.class);
        when(assistant.completeTask(anyString(), anyString())).thenReturn(
                new AssistantTaskResult(false, false, "", "", "로컬 AI가 설정되지 않았습니다.")
        );
        QueryGenerationService service = service(store, assistant, true);

        var response = service.generate("project", new QueryGenerationRequest(
                "주문을 조회해줘", List.of("table:orders"), null, "ko"
        ));

        assertThat(response.configured()).isFalse();
        assertThat(response.generated()).isFalse();
        assertThat(response.sql()).isEmpty();
        assertThat(response.tables()).extracting(table -> table.tableId())
                .containsExactly("table:orders");
    }

    private QueryGenerationService service(
            ProjectStore store,
            AssistantService assistant,
            boolean enabled
    ) {
        AssistantProperties assistantProperties = new AssistantProperties(
                "http://127.0.0.1:11434/v1",
                "",
                "local-model",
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
        return new QueryGenerationService(
                store,
                assistant,
                new SensitiveColumnClassifier(new SensitiveDataProperties(
                        List.of("(?i)(^|_)email(_|$)"),
                        List.of()
                )),
                assistantProperties,
                new QueryGenerationProperties(enabled, 2_000, 12, 24, 80, 24_000, 20_000, 32),
                new ObjectMapper()
        );
    }

    private ProjectStore storeWithCatalog() {
        ProjectStore store = new ProjectStore();
        store.save(new Project(
                "project",
                "query fixture",
                "query generation fixture",
                "/tmp/query-fixture",
                List.of("Spring", "MariaDB"),
                Instant.now(),
                "completed",
                100,
                2,
                1,
                List.of()
        ), null);

        TableInfo customers = new TableInfo(
                "sales",
                "customers",
                "BASE TABLE",
                "customer catalog",
                List.of(
                        column("id", "BIGINT", false, true, 1, null),
                        column("email", "VARCHAR(255)", false, false, 2, "private-default-value")
                ),
                List.of()
        );
        TableInfo orders = new TableInfo(
                "sales",
                "orders",
                "BASE TABLE",
                "order catalog",
                List.of(
                        column("id", "BIGINT", false, true, 1, null),
                        column("customer_id", "BIGINT", false, false, 2, null),
                        column("status", "VARCHAR(30)", false, false, 3, null)
                ),
                List.of(new RelationInfo(
                        "sales.orders",
                        "customer_id",
                        "sales.customers",
                        "id",
                        "foreign-key",
                        "schema-ddl",
                        1,
                        List.of()
                ))
        );
        List<GraphNode> nodes = List.of(
                new GraphNode("table:orders", "table", "orders", "sales.orders", Map.of(), List.of()),
                new GraphNode("table:customers", "table", "customers", "sales.customers", Map.of(), List.of())
        );
        store.saveSnapshot(new AnalysisSnapshot(
                "snapshot",
                "project",
                AnalysisStatus.COMPLETED,
                Instant.now(),
                nodes,
                List.of(),
                List.of(orders, customers),
                List.of(),
                List.of(),
                List.of(),
                new Coverage(1, 1, 0, 0, 2, 1, 1, 0, 100),
                List.of(),
                List.of()
        ));
        return store;
    }

    private ColumnInfo column(
            String name,
            String type,
            boolean nullable,
            boolean primaryKey,
            int ordinal,
            String defaultValue
    ) {
        return new ColumnInfo(name, type, nullable, primaryKey, ordinal, defaultValue, null);
    }

    private AssistantTaskResult completed(String content) {
        return new AssistantTaskResult(true, true, "local-model", content, "ok");
    }
}
