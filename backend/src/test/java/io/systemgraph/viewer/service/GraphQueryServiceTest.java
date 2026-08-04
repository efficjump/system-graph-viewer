package io.systemgraph.viewer.service;

import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.GraphModels.AnalysisStatus;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.service.GraphQueryService.Direction;
import io.systemgraph.viewer.service.GraphQueryService.Projection;
import io.systemgraph.viewer.service.GraphQueryService.Query;
import io.systemgraph.viewer.service.GraphQueryService.RelationScope;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.CONTROLLER;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.ENDPOINT;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.METHOD;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.SERVICE;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.SQL_STATEMENT;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.TABLE;
import static org.assertj.core.api.Assertions.assertThat;

class GraphQueryServiceTest {
    private final GraphQueryService service = new GraphQueryService();

    @Test
    void representativeProjectionIsLayerBalancedInsteadOfInsertionOrdered() {
        List<GraphNode> nodes = new ArrayList<>();
        for (int index = 0; index < 80; index++) {
            nodes.add(node("unrelated-" + index, METHOD, "helper" + index));
        }
        nodes.add(node("endpoint", ENDPOINT, "GET /users"));
        nodes.add(node("controller", CONTROLLER, "UserController"));
        nodes.add(node("service", SERVICE, "UserService"));
        nodes.add(node("sql", SQL_STATEMENT, "selectUser"));
        nodes.add(node("table", TABLE, "users"));
        List<GraphEdge> edges = List.of(
                edge("route", "endpoint", "controller"),
                edge("call", "controller", "service"),
                edge("execute", "service", "sql"),
                edge("read", "sql", "table")
        );

        Projection projection = service.project(snapshot(nodes, edges), Query.defaults());

        assertThat(projection.nodes())
                .extracting(GraphNode::type)
                .contains(ENDPOINT, SERVICE, SQL_STATEMENT, TABLE);
        assertThat(projection.nodes()).hasSizeLessThan(nodes.size());
        assertThat(projection.truncated()).isTrue();
    }

    @Test
    void exactMethodMatchRanksBeforeEvidenceOnlyMatchAndKeepsBothDirections() {
        GraphNode endpoint = node("endpoint", ENDPOINT, "POST /users");
        GraphNode controller = node("controller", METHOD, "createUser");
        GraphNode serviceNode = new GraphNode(
                "service", METHOD, "createUser",
                "sample.UserService#createUser(CreateUserRequest)",
                Map.of("module", "account-service", "signature", "createUser(CreateUserRequest)"),
                List.of()
        );
        GraphNode evidenceOnly = new GraphNode(
                "helper", METHOD, "audit", "sample.AuditService#audit()",
                Map.of(),
                List.of(new io.systemgraph.viewer.domain.GraphModels.Evidence(
                        "AuditService.java", 10, 10, "createUser audit event"
                ))
        );
        GraphNode table = node("table", TABLE, "users");
        List<GraphEdge> edges = List.of(
                edge("route", "endpoint", "controller"),
                edge("call", "controller", "service"),
                edge("write", "service", "table")
        );
        Query query = new Query("createUser", Set.of(), "ALL", 0, 6, 48, "", Direction.BOTH);

        Projection projection = service.project(
                snapshot(List.of(endpoint, controller, serviceNode, evidenceOnly, table), edges),
                query
        );

        assertThat(projection.matches()).extracting(GraphNode::id)
                .startsWith("controller", "service")
                .contains("helper");
        assertThat(projection.nodes()).extracting(GraphNode::id)
                .contains("endpoint", "controller", "service", "table");
    }

    @Test
    void enforcesNodeBudgetAndReportsTheFullEligibleCounts() {
        List<GraphNode> nodes = new ArrayList<>();
        List<GraphEdge> edges = new ArrayList<>();
        for (int index = 0; index < 60; index++) {
            nodes.add(node("node-" + index, METHOD, index == 0 ? "targetLogic" : "method" + index));
            if (index > 0) edges.add(edge("edge-" + index, "node-0", "node-" + index));
        }
        Query query = new Query("", Set.of(), "ALL", 0, 12, 24, "node-0", Direction.DOWNSTREAM);

        Projection projection = service.project(snapshot(nodes, edges), query);

        assertThat(projection.nodes()).hasSize(24);
        assertThat(projection.totalNodes()).isEqualTo(60);
        assertThat(projection.totalEdges()).isEqualTo(59);
        assertThat(projection.truncated()).isTrue();
    }

    @Test
    void representativeProjectionCapsDominantApplicationLayer() {
        List<GraphNode> nodes = new ArrayList<>();
        List<GraphEdge> edges = new ArrayList<>();
        nodes.add(node("service", SERVICE, "CentralService"));
        for (int index = 0; index < 100; index++) {
            nodes.add(node("method-" + index, METHOD, "method" + index));
            edges.add(edge("method-edge-" + index, "service", "method-" + index));
        }
        for (int index = 0; index < 30; index++) {
            nodes.add(node("sql-" + index, SQL_STATEMENT, "statement" + index));
            nodes.add(node("table-" + index, TABLE, "table" + index));
            edges.add(edge("sql-edge-" + index, "service", "sql-" + index));
            edges.add(edge("table-edge-" + index, "sql-" + index, "table-" + index));
        }

        Projection projection = service.project(snapshot(nodes, edges), Query.defaults());

        long applicationNodes = projection.nodes().stream()
                .filter(node -> SERVICE.equals(node.type()) || METHOD.equals(node.type()))
                .count();
        assertThat(applicationNodes).isLessThanOrEqualTo(28);
        assertThat(projection.nodes()).filteredOn(node -> SQL_STATEMENT.equals(node.type())).hasSizeGreaterThan(4);
        assertThat(projection.nodes()).filteredOn(node -> TABLE.equals(node.type())).hasSizeGreaterThan(4);
    }

    @Test
    void treatsRuntimeCorroboratedStaticEdgesAsObserved() {
        GraphNode source = node("source", METHOD, "source");
        GraphNode target = node("target", METHOD, "target");
        GraphEdge observed = new GraphEdge(
                "observed",
                source.id(),
                target.id(),
                "calls",
                "static-analysis",
                1,
                List.of(),
                Map.of("runtimeObserved", true)
        );
        AnalysisSnapshot snapshot = snapshot(List.of(source, target), List.of(observed));

        Projection projection = service.project(
                snapshot,
                new Query("", Set.of(), "OBSERVED", 0, 2, 10, "", Direction.BOTH)
        );

        assertThat(projection.edges()).containsExactly(observed);
        assertThat(service.derivationCounts(snapshot)).containsEntry("OBSERVED", 1);
    }

    @Test
    void autoDirectionFollowsEndpointsDownstreamAndTablesUpstreamWithinFlowScope() {
        GraphNode endpoint = node("endpoint", ENDPOINT, "POST /quotes");
        GraphNode controller = node("controller", METHOD, "createQuote");
        GraphNode serviceNode = node("service", METHOD, "createQuote");
        GraphNode repository = new GraphNode(
                "repository", METHOD, "save", "fixture.QuoteRepository#save(1)",
                Map.of("ownerType", "mapper"), List.of()
        );
        GraphNode table = node("table", TABLE, "order_quotes");
        GraphNode component = node("component", SERVICE, "QuoteService");
        List<GraphEdge> edges = List.of(
                typedEdge("route", "endpoint", "controller", "routes-to"),
                typedEdge("call-service", "controller", "service", "calls"),
                typedEdge("call-repository", "service", "repository", "calls"),
                typedEdge("write", "repository", "table", "writes"),
                typedEdge("declares", "component", "service", "declares")
        );
        AnalysisSnapshot snapshot = snapshot(
                List.of(endpoint, controller, serviceNode, repository, table, component), edges
        );

        Projection endpointProjection = service.project(snapshot, new Query(
                "", Set.of(), "ALL", 0, 8, 24, "endpoint", Direction.AUTO, RelationScope.FLOW
        ));
        Projection tableProjection = service.project(snapshot, new Query(
                "", Set.of(), "ALL", 0, 8, 24, "table", Direction.AUTO, RelationScope.FLOW
        ));

        assertThat(endpointProjection.nodes()).extracting(GraphNode::id)
                .containsExactly("endpoint", "controller", "service", "repository", "table");
        assertThat(endpointProjection.edges()).hasSize(4);
        assertThat(tableProjection.nodes()).extracting(GraphNode::id)
                .contains("table", "repository", "service", "controller", "endpoint")
                .doesNotContain("component");
        assertThat(service.layerCounts(snapshot)).containsEntry("Persistence", 1);
    }

    @Test
    void bothDirectionKeepsUpstreamAndDownstreamBranchesSeparateAroundSelectedRoot() {
        GraphNode endpoint = node("endpoint", ENDPOINT, "PUT /users/{id}");
        GraphNode controller = node("controller", METHOD, "updateUser");
        GraphNode root = node("root", METHOD, "updateUser");
        GraphNode mapper = node("mapper", METHOD, "updateUser");
        GraphNode table = node("table", TABLE, "users");
        GraphNode controllerSibling = node("controller-sibling", METHOD, "listUsers");
        GraphNode unrelatedCaller = node("unrelated-caller", METHOD, "rotatePassword");
        List<GraphEdge> edges = List.of(
                typedEdge("route", endpoint.id(), controller.id(), "routes-to"),
                typedEdge("call-root", controller.id(), root.id(), "calls"),
                typedEdge("call-mapper", root.id(), mapper.id(), "calls"),
                typedEdge("write", mapper.id(), table.id(), "writes"),
                typedEdge("controller-sibling-edge", controller.id(), controllerSibling.id(), "calls"),
                typedEdge("unrelated-caller-edge", unrelatedCaller.id(), mapper.id(), "calls")
        );
        AnalysisSnapshot snapshot = snapshot(
                List.of(endpoint, controller, root, mapper, table, controllerSibling, unrelatedCaller),
                edges
        );

        Projection projection = service.project(snapshot, new Query(
                "", Set.of(), "ALL", 0, 8, 24, root.id(), Direction.BOTH, RelationScope.FLOW
        ));

        assertThat(projection.nodes()).extracting(GraphNode::id)
                .contains(endpoint.id(), controller.id(), root.id(), mapper.id(), table.id())
                .doesNotContain(controllerSibling.id(), unrelatedCaller.id());
    }

    private AnalysisSnapshot snapshot(List<GraphNode> nodes, List<GraphEdge> edges) {
        return new AnalysisSnapshot(
                "snapshot", "project", AnalysisStatus.COMPLETED, Instant.EPOCH,
                nodes, edges, List.of(), List.of(), List.of(), List.of(), null,
                List.of(), List.of()
        );
    }

    private GraphNode node(String id, String type, String label) {
        return new GraphNode(id, type, label, "sample." + label, Map.of(), List.of());
    }

    private GraphEdge edge(String id, String source, String target) {
        return new GraphEdge(
                id, source, target, "calls", "static-analysis", 1, List.of(), Map.of()
        );
    }

    private GraphEdge typedEdge(String id, String source, String target, String type) {
        return new GraphEdge(id, source, target, type, "static-analysis", 1, List.of(), Map.of());
    }
}
