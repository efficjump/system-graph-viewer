package io.systemgraph.viewer.service;

import io.systemgraph.viewer.domain.GraphModels.FlowInfo;
import io.systemgraph.viewer.domain.GraphModels.FlowStep;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.service.NodePresentationFactory.NodePresentation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.CALLS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.EXECUTES;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.ROUTES_TO;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.WRITES;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.ENDPOINT;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.METHOD;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.SQL_STATEMENT;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.TABLE;
import static org.assertj.core.api.Assertions.assertThat;

class NodePresentationFactoryTest {
    private final NodePresentationFactory factory = new NodePresentationFactory(new FlowProfileFactory());

    @Test
    void disambiguatesDuplicateNamesAndExplainsEveryFeatureThatUsesTheNode() {
        GraphNode updateEndpoint = node(
                "endpoint-update", ENDPOINT, "PUT /users/{id}", "PUT /users/{id}",
                Map.of("httpMethod", "PUT", "path", "/users/{id}", "module", "identity-service")
        );
        GraphNode controller = method(
                "controller-update", "updateUser", "sample.UserController",
                "updateUser(java.lang.String,sample.User)", "controller"
        );
        GraphNode service = method(
                "service-update", "updateUser", "sample.UserService",
                "updateUser(java.lang.String,sample.User)", "service"
        );
        GraphNode mapper = method(
                "mapper-update", "updateUser", "sample.UserMapper",
                "updateUser(sample.UserVO)", "mapper"
        );
        GraphNode sql = node(
                "sql-update", SQL_STATEMENT, "updateUser", "sample.UserMapper#updateUser",
                Map.of("module", "identity-service", "command", "UPDATE")
        );
        GraphNode table = node(
                "table-users", TABLE, "users", "app.users", Map.of()
        );
        GraphNode passwordEndpoint = node(
                "endpoint-password", ENDPOINT, "POST /password", "POST /password",
                Map.of("httpMethod", "POST", "path", "/password", "module", "identity-service")
        );
        GraphNode passwordController = method(
                "controller-password", "changePassword", "sample.AuthController",
                "changePassword(sample.PasswordRequest)", "controller"
        );
        GraphNode passwordService = method(
                "service-password", "changePassword", "sample.AuthService",
                "changePassword(sample.PasswordRequest)", "service"
        );
        GraphNode unique = method(
                "service-unique", "normalizeUser", "sample.UserService",
                "normalizeUser(sample.User)", "service"
        );
        List<GraphNode> nodes = List.of(
                updateEndpoint, controller, service, mapper, sql, table,
                passwordEndpoint, passwordController, passwordService, unique
        );
        List<GraphEdge> edges = List.of(
                edge("route-update", updateEndpoint, controller, ROUTES_TO),
                edge("call-service", controller, service, CALLS),
                edge("call-mapper", service, mapper, CALLS),
                edge("execute", mapper, sql, EXECUTES),
                edge("write", sql, table, WRITES),
                edge("route-password", passwordEndpoint, passwordController, ROUTES_TO),
                edge("call-password-service", passwordController, passwordService, CALLS),
                edge("call-shared-mapper", passwordService, mapper, CALLS)
        );
        List<FlowInfo> flows = List.of(
                flow("flow-update", "PUT /users/{id}", updateEndpoint, controller, service, mapper, sql, table),
                flow("flow-password", "POST /password", passwordEndpoint, passwordController, passwordService, mapper, sql, table)
        );

        Map<String, NodePresentation> presentations = factory.create(nodes, edges, flows, nodes);

        assertThat(presentations.get(controller.id()).graphLabel())
                .isEqualTo("UserController\nupdateUser");
        assertThat(presentations.get(service.id()).graphLabel())
                .isEqualTo("UserService\nupdateUser");
        assertThat(presentations.get(mapper.id()).graphLabel())
                .isEqualTo("UserMapper\nupdateUser");
        assertThat(presentations.get(sql.id()).graphLabel())
                .isEqualTo("UserMapper · SQL\nupdateUser");
        assertThat(presentations.get(unique.id()).graphLabel()).isEqualTo("normalizeUser");

        NodePresentation mapperPresentation = presentations.get(mapper.id());
        assertThat(mapperPresentation.displayName()).isEqualTo("UserMapper.updateUser");
        assertThat(mapperPresentation.signature()).isEqualTo("updateUser(UserVO)");
        assertThat(mapperPresentation.role()).isEqualTo("데이터 접근 메서드");
        assertThat(mapperPresentation.featureCount()).isEqualTo(2);
        assertThat(mapperPresentation.features())
                .extracting(context -> context.entrypoint())
                .containsExactly("POST /password", "PUT /users/{id}");
        assertThat(mapperPresentation.entrypoints())
                .containsExactly("POST /password", "PUT /users/{id}");
        assertThat(mapperPresentation.dataAccesses()).singleElement().satisfies(access -> {
            assertThat(access.qualifiedName()).isEqualTo("app.users");
            assertThat(access.operations()).containsExactly("WRITE");
        });
        assertThat(mapperPresentation.summary())
                .contains("POST /password", "PUT /users/{id}", "app.users", "변경");
    }

    @Test
    void addsConciseSignaturesAndModulesOnlyWhenOwnerNamesStillCollide() {
        GraphNode order = node(
                "order-save", METHOD, "save", "sample.OrderService#save(sample.Order)",
                Map.of(
                        "ownerFqcn", "sample.OrderService",
                        "ownerType", "service",
                        "signature", "save(sample.Order)",
                        "module", "services/orders"
                )
        );
        GraphNode draft = node(
                "draft-save", METHOD, "save", "sample.OrderService#save(sample.OrderDraft)",
                Map.of(
                        "ownerFqcn", "sample.OrderService",
                        "ownerType", "service",
                        "signature", "save(sample.OrderDraft)",
                        "module", "services/orders"
                )
        );
        GraphNode alpha = node(
                "alpha-update", METHOD, "update", "sample.UserService#update(sample.User)",
                Map.of(
                        "ownerFqcn", "sample.UserService",
                        "ownerType", "service",
                        "signature", "update(sample.User)",
                        "module", "services/alpha"
                )
        );
        GraphNode beta = node(
                "beta-update", METHOD, "update", "sample.UserService#update(sample.User)",
                Map.of(
                        "ownerFqcn", "sample.UserService",
                        "ownerType", "service",
                        "signature", "update(sample.User)",
                        "module", "services/beta"
                )
        );
        List<GraphNode> nodes = List.of(order, draft, alpha, beta);

        Map<String, NodePresentation> presentations = factory.create(
                nodes, List.of(), List.of(), nodes
        );

        assertThat(presentations.get(order.id()).graphLabel())
                .isEqualTo("OrderService\nsave(Order)");
        assertThat(presentations.get(draft.id()).graphLabel())
                .isEqualTo("OrderService\nsave(OrderDraft)");
        assertThat(presentations.get(alpha.id()).graphLabel())
                .isEqualTo("alpha · UserService\nupdate(User)");
        assertThat(presentations.get(beta.id()).graphLabel())
                .isEqualTo("beta · UserService\nupdate(User)");
    }

    private GraphNode method(
            String id,
            String label,
            String owner,
            String signature,
            String ownerType
    ) {
        return node(
                id,
                METHOD,
                label,
                owner + "#" + signature,
                Map.of(
                        "ownerFqcn", owner,
                        "ownerType", ownerType,
                        "signature", signature,
                        "module", "identity-service",
                        "declaration", true
                )
        );
    }

    private GraphNode node(
            String id,
            String type,
            String label,
            String qualifiedName,
            Map<String, Object> attributes
    ) {
        return new GraphNode(id, type, label, qualifiedName, attributes, List.of());
    }

    private GraphEdge edge(
            String id,
            GraphNode source,
            GraphNode target,
            String type
    ) {
        return new GraphEdge(
                id, source.id(), target.id(), type, "static-analysis", 1, List.of(), Map.of()
        );
    }

    private FlowInfo flow(String id, String trigger, GraphNode... nodes) {
        return new FlowInfo(
                id,
                id,
                trigger,
                java.util.Arrays.stream(nodes)
                        .map(node -> new FlowStep(node.id(), node.label(), node.type()))
                        .toList(),
                1,
                List.of(),
                false
        );
    }
}
