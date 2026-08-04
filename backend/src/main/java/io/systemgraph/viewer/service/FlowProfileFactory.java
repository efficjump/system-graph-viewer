package io.systemgraph.viewer.service;

import io.systemgraph.viewer.domain.GraphModels.FlowInfo;
import io.systemgraph.viewer.domain.GraphModels.FlowStep;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.READS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.WRITES;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.ENDPOINT;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.CLIENT_REQUEST;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.EXTERNAL_SYSTEM;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.MAPPER;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.METHOD;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.SERVICE;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.SQL_STATEMENT;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.TABLE;

/**
 * Converts an evidence-backed graph flow into a stable, human-oriented feature profile.
 * The factory only describes facts present in the graph; model-generated wording is layered on later.
 */
@Component
public class FlowProfileFactory {
    private static final Pattern CAMEL_BOUNDARY = Pattern.compile("(?<=[a-z0-9])(?=[A-Z])");
    private static final Pattern NON_TERM = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Set<String> ROUTE_NOISE = Set.of(
            "api", "rest", "v1", "v2", "v3", "internal", "public"
    );

    public FlowProfile create(
            FlowInfo flow,
            List<GraphNode> nodes,
            List<GraphEdge> edges
    ) {
        Map<String, GraphNode> nodeIndex = new LinkedHashMap<>();
        nodes.forEach(node -> nodeIndex.put(node.id(), node));
        Set<String> flowNodeIds = new LinkedHashSet<>();
        flow.steps().forEach(step -> flowNodeIds.add(step.nodeId()));

        Map<String, List<GraphEdge>> incoming = new LinkedHashMap<>();
        Map<String, List<GraphEdge>> outgoing = new LinkedHashMap<>();
        for (GraphEdge edge : edges) {
            if (!flowNodeIds.contains(edge.source()) || !flowNodeIds.contains(edge.target())) {
                continue;
            }
            incoming.computeIfAbsent(edge.target(), ignored -> new ArrayList<>()).add(edge);
            outgoing.computeIfAbsent(edge.source(), ignored -> new ArrayList<>()).add(edge);
        }
        incoming.values().forEach(values -> values.sort(edgeOrder()));
        outgoing.values().forEach(values -> values.sort(edgeOrder()));

        Map<String, Integer> depths = depths(flow, outgoing);
        LinkedHashSet<String> serviceOwners = new LinkedHashSet<>();
        LinkedHashSet<String> persistenceOwners = new LinkedHashSet<>();
        LinkedHashSet<String> resources = new LinkedHashSet<>();
        LinkedHashSet<String> operations = new LinkedHashSet<>();
        LinkedHashSet<String> modules = new LinkedHashSet<>();
        LinkedHashSet<String> clients = new LinkedHashSet<>();
        LinkedHashSet<String> methods = new LinkedHashSet<>();
        String handler = null;
        String handlerOwner = null;
        String handlerModule = null;

        for (FlowStep step : flow.steps()) {
            GraphNode node = nodeIndex.get(step.nodeId());
            if (node == null) {
                continue;
            }
            addIfPresent(modules, attribute(node, "module"));
            String ownerType = attribute(node, "ownerType").toLowerCase(Locale.ROOT);
            String owner = simpleName(attribute(node, "ownerFqcn"));
            if (CLIENT_REQUEST.equals(node.type())) {
                String function = firstAttribute(node, "functionName", "sourceFile");
                String sourceFile = attribute(node, "sourceFile");
                addIfPresent(clients, sourceFile.isBlank() ? function : function + " · " + sourceFile);
            }
            if (METHOD.equals(node.type())) {
                addIfPresent(methods, qualifiedMember(owner, node.label()));
            }
            if (METHOD.equals(node.type()) && "controller".equals(ownerType) && handler == null) {
                handlerOwner = owner;
                handler = qualifiedMember(owner, node.label());
                handlerModule = attribute(node, "module");
            }
            if (METHOD.equals(node.type()) && SERVICE.equals(ownerType)) {
                addIfPresent(serviceOwners, owner);
            }
            if (METHOD.equals(node.type()) && MAPPER.equals(ownerType)) {
                addIfPresent(persistenceOwners, owner);
            }
            if (MAPPER.equals(node.type())) {
                addIfPresent(persistenceOwners, node.label());
            }
            if (TABLE.equals(node.type())) {
                addIfPresent(resources, node.qualifiedName() == null ? node.label() : node.qualifiedName());
            }
            addIfPresent(operations, operation(node, incoming.getOrDefault(node.id(), List.of())));
        }

        String method = httpMethod(flow);
        if (!method.isBlank()) {
            operations.add(method);
        }
        compactOperations(operations);
        List<StepProfile> stepProfiles = flow.steps().stream()
                .map(step -> stepProfile(
                        step,
                        nodeIndex.get(step.nodeId()),
                        incoming.getOrDefault(step.nodeId(), List.of()),
                        depths.getOrDefault(step.nodeId(), 0)
                ))
                .toList();

        String title = featureTitle(flow, handlerOwner, handler, nodeIndex);
        String summary = structuralSummary(
                flow,
                handler,
                List.copyOf(serviceOwners),
                List.copyOf(persistenceOwners),
                List.copyOf(resources),
                List.copyOf(operations),
                List.copyOf(clients)
        );
        LinkedHashSet<String> keywords = new LinkedHashSet<>();
        addTerms(keywords, flow.trigger());
        addTerms(keywords, title);
        addTerms(keywords, handler);
        clients.forEach(value -> addTerms(keywords, value));
        methods.forEach(value -> addTerms(keywords, value));
        serviceOwners.forEach(value -> addTerms(keywords, value));
        persistenceOwners.forEach(value -> addTerms(keywords, value));
        resources.forEach(value -> addTerms(keywords, value));
        operations.forEach(value -> {
            addTerms(keywords, value);
            operationSynonyms(value).forEach(keywords::add);
        });
        flow.steps().forEach(step -> addTerms(keywords, step.label()));

        return new FlowProfile(
                flow.id(),
                title,
                summary,
                method.isBlank() ? null : method,
                value(flow.trigger()),
                handler,
                handlerModule == null || handlerModule.isBlank()
                        ? modules.stream().findFirst().orElse(null)
                        : handlerModule,
                List.copyOf(clients),
                List.copyOf(methods),
                List.copyOf(serviceOwners),
                List.copyOf(persistenceOwners),
                List.copyOf(resources),
                List.copyOf(operations),
                List.copyOf(keywords),
                stepProfiles,
                flow.confidence(),
                flow.executionObserved()
        );
    }

    private StepProfile stepProfile(
            FlowStep step,
            GraphNode node,
            List<GraphEdge> incoming,
            int depth
    ) {
        String relation = CLIENT_REQUEST.equals(node == null ? null : node.type())
                ? "CLIENT_CALL"
                : incoming.stream()
                .map(GraphEdge::type)
                .distinct()
                .map(this::wireValue)
                .reduce((first, second) -> first + " · " + second)
                .orElse(depth == 0 ? "ENTRY" : "RELATED");
        String operation = node == null ? null : operation(node, incoming);
        String detail = node == null
                ? "분석 그래프에 연결된 처리 단계입니다."
                : detail(node, relation, operation);
        return new StepProfile(step.nodeId(), depth, relation, detail, operation);
    }

    private String detail(GraphNode node, String relation, String operation) {
        String owner = simpleName(attribute(node, "ownerFqcn"));
        String ownerType = attribute(node, "ownerType").toLowerCase(Locale.ROOT);
        String qualified = node.qualifiedName() == null ? node.label() : node.qualifiedName();
        if (CLIENT_REQUEST.equals(node.type())) {
            String function = firstAttribute(node, "functionName", "sourceFile");
            String route = firstAttribute(node, "path", "sourceFile");
            return function + "에서 " + (operation == null ? "HTTP" : operation)
                    + " " + route + " 요청을 호출합니다.";
        }
        if (ENDPOINT.equals(node.type())) {
            return "외부 요청이 애플리케이션으로 들어오는 HTTP 진입점입니다.";
        }
        if (METHOD.equals(node.type()) && "controller".equals(ownerType)) {
            return qualifiedMember(owner, node.label()) + "에서 요청을 받아 다음 처리로 전달합니다.";
        }
        if (METHOD.equals(node.type()) && SERVICE.equals(ownerType)) {
            return qualifiedMember(owner, node.label()) + "에서 비즈니스 처리를 수행합니다.";
        }
        if (METHOD.equals(node.type()) && MAPPER.equals(ownerType)) {
            return qualifiedMember(owner, node.label()) + "를 통해 데이터 접근을 준비합니다.";
        }
        if (SQL_STATEMENT.equals(node.type())) {
            return (operation == null ? "SQL" : operation) + " 문장을 실행해 데이터 저장소에 접근합니다.";
        }
        if (TABLE.equals(node.type())) {
            String access = relation.contains("WRITES")
                    ? "변경"
                    : relation.contains("READS") ? "조회" : "사용";
            return qualified + " 테이블을 " + access + "하는 데이터 단계입니다.";
        }
        if (EXTERNAL_SYSTEM.equals(node.type())) {
            return qualified + " 외부 시스템과 통신합니다.";
        }
        return qualified + " 구성 요소로 처리가 이어집니다.";
    }

    private String featureTitle(
            FlowInfo flow,
            String handlerOwner,
            String handler,
            Map<String, GraphNode> nodeIndex
    ) {
        if (handler != null) {
            String subject = stripSuffix(handlerOwner, "Controller");
            String action = handler.substring(handler.lastIndexOf('.') + 1);
            return humanize(subject) + " · " + humanize(action);
        }
        for (FlowStep step : flow.steps()) {
            GraphNode node = nodeIndex.get(step.nodeId());
            if (node != null && METHOD.equals(node.type())) {
                return humanize(simpleName(attribute(node, "ownerFqcn"))) + " · " + humanize(node.label());
            }
        }
        List<String> routeTerms = routeTerms(flow.trigger());
        return routeTerms.isEmpty()
                ? value(flow.name())
                : String.join(" ", routeTerms.stream().map(this::humanize).toList());
    }

    private String structuralSummary(
            FlowInfo flow,
            String handler,
            List<String> services,
            List<String> persistence,
            List<String> resources,
            List<String> operations,
            List<String> clients
    ) {
        StringBuilder result = new StringBuilder();
        if (!clients.isEmpty()) {
            result.append("프런트엔드 ").append(codeList(clients, 2)).append("에서 호출하는 ");
        }
        if (!value(flow.trigger()).isBlank()) {
            result.append(flow.trigger()).append(" 요청은 ");
        } else {
            result.append("이 요청은 ");
        }
        if (handler != null) {
            result.append(handler).append("에서 시작합니다. ");
        } else {
            result.append("분석된 진입점에서 시작합니다. ");
        }
        if (!services.isEmpty()) {
            result.append("서비스 ").append(codeList(services, 2)).append("를 거치고, ");
        }
        if (!persistence.isEmpty()) {
            result.append("데이터 접근 ").append(codeList(persistence, 2)).append("로 이어집니다. ");
        }
        List<String> dataOperations = operations.stream()
                .filter(value -> !value.matches("GET|POST|PUT|PATCH|DELETE|HEAD|OPTIONS"))
                .toList();
        if (!resources.isEmpty()) {
            if (!dataOperations.isEmpty()) {
                result.append(codeList(resources, 3)).append("에서 ")
                        .append(String.join("/", dataOperations)).append(" 작업을 수행합니다.");
            } else {
                result.append(codeList(resources, 3)).append(" 데이터 자원을 사용합니다.");
            }
        } else if (services.isEmpty() && persistence.isEmpty()) {
            result.append("그래프에서 확인된 ").append(flow.steps().size()).append("개 처리 단계를 따라갑니다.");
        }
        return result.toString().strip();
    }

    private Map<String, Integer> depths(
            FlowInfo flow,
            Map<String, List<GraphEdge>> outgoing
    ) {
        if (flow.steps().isEmpty()) {
            return Map.of();
        }
        Map<String, Integer> result = new LinkedHashMap<>();
        ArrayDeque<String> queue = new ArrayDeque<>();
        String root = flow.steps().getFirst().nodeId();
        result.put(root, 0);
        queue.add(root);
        while (!queue.isEmpty()) {
            String current = queue.removeFirst();
            int nextDepth = result.get(current) + 1;
            for (GraphEdge edge : outgoing.getOrDefault(current, List.of())) {
                if (!result.containsKey(edge.target())) {
                    result.put(edge.target(), nextDepth);
                    queue.addLast(edge.target());
                }
            }
        }
        return result;
    }

    private String operation(GraphNode node, List<GraphEdge> incoming) {
        String explicit = firstAttribute(node, "operation", "command", "httpMethod");
        if (!explicit.isBlank()) {
            return explicit.toUpperCase(Locale.ROOT);
        }
        if (TABLE.equals(node.type())) {
            if (incoming.stream().anyMatch(edge -> WRITES.equals(edge.type()))) {
                return "WRITE";
            }
            if (incoming.stream().anyMatch(edge -> READS.equals(edge.type()))) {
                return "READ";
            }
        }
        return null;
    }

    private String httpMethod(FlowInfo flow) {
        String trigger = value(flow.trigger());
        int separator = trigger.indexOf(' ');
        String candidate = separator < 0 ? trigger : trigger.substring(0, separator);
        return candidate.matches("[A-Za-z]+") ? candidate.toUpperCase(Locale.ROOT) : "";
    }

    private List<String> routeTerms(String trigger) {
        String route = value(trigger);
        int separator = route.indexOf(' ');
        if (separator >= 0) {
            route = route.substring(separator + 1);
        }
        LinkedHashSet<String> terms = new LinkedHashSet<>();
        for (String segment : route.split("/")) {
            String clean = segment.replaceAll("[{}]", "").strip();
            if (clean.isBlank() || ROUTE_NOISE.contains(clean.toLowerCase(Locale.ROOT))) {
                continue;
            }
            terms.add(clean);
        }
        return List.copyOf(terms);
    }

    private void addTerms(Set<String> target, String source) {
        String normalized = value(source);
        if (normalized.isBlank()) {
            return;
        }
        target.add(normalized.toLowerCase(Locale.ROOT));
        String expanded = CAMEL_BOUNDARY.matcher(normalized).replaceAll(" ");
        for (String token : NON_TERM.split(expanded.toLowerCase(Locale.ROOT))) {
            if (token.length() >= 2 && !ROUTE_NOISE.contains(token)) {
                target.add(token);
            }
        }
    }

    private List<String> operationSynonyms(String operation) {
        return switch (operation.toUpperCase(Locale.ROOT)) {
            case "GET", "SELECT", "READ" -> List.of("조회", "검색", "목록");
            case "POST", "INSERT", "CREATE" -> List.of("생성", "등록", "추가");
            case "PUT", "PATCH", "UPDATE", "WRITE" -> List.of("수정", "변경", "저장");
            case "DELETE" -> List.of("삭제", "제거");
            default -> List.of();
        };
    }

    private void compactOperations(Set<String> operations) {
        if (operations.contains("SELECT")) {
            operations.remove("READ");
        }
        if (operations.stream().anyMatch(value -> Set.of("INSERT", "UPDATE").contains(value))) {
            operations.remove("WRITE");
        }
    }

    private Comparator<GraphEdge> edgeOrder() {
        return Comparator.comparingDouble(GraphEdge::confidence).reversed()
                .thenComparing(GraphEdge::type)
                .thenComparing(GraphEdge::source);
    }

    private String codeList(List<String> values, int maximum) {
        List<String> displayed = values.stream().limit(maximum).toList();
        int remaining = values.size() - displayed.size();
        return String.join(", ", displayed) + (remaining > 0 ? " 외 " + remaining + "개" : "");
    }

    private String firstAttribute(GraphNode node, String... keys) {
        for (String key : keys) {
            String value = attribute(node, key);
            if (!value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    private String attribute(GraphNode node, String key) {
        Object value = node.attributes().get(key);
        return value == null ? "" : String.valueOf(value).strip();
    }

    private void addIfPresent(Set<String> values, String value) {
        if (value != null && !value.isBlank()) {
            values.add(value.strip());
        }
    }

    private String qualifiedMember(String owner, String member) {
        return owner == null || owner.isBlank() ? value(member) : owner + "." + value(member);
    }

    private String simpleName(String qualified) {
        String value = value(qualified);
        if (value.isBlank()) {
            return "";
        }
        int hash = value.indexOf('#');
        if (hash >= 0) {
            value = value.substring(0, hash);
        }
        int dot = Math.max(value.lastIndexOf('.'), value.lastIndexOf('$'));
        return dot < 0 ? value : value.substring(dot + 1);
    }

    private String stripSuffix(String value, String suffix) {
        return value != null && value.endsWith(suffix)
                ? value.substring(0, value.length() - suffix.length())
                : value(value);
    }

    private String humanize(String value) {
        String expanded = CAMEL_BOUNDARY.matcher(value(value)).replaceAll(" ")
                .replace('-', ' ')
                .replace('_', ' ')
                .replaceAll("\\s+", " ")
                .strip();
        if (expanded.isBlank()) {
            return "분석된 요청";
        }
        return Character.toUpperCase(expanded.charAt(0)) + expanded.substring(1);
    }

    private String wireValue(String value) {
        return value == null ? "RELATED" : value.toUpperCase(Locale.ROOT).replace('-', '_');
    }

    private String value(String value) {
        return value == null ? "" : value.strip();
    }

    public record FlowProfile(
            String id,
            String title,
            String summary,
            String method,
            String entrypoint,
            String handler,
            String module,
            List<String> clients,
            List<String> methods,
            List<String> services,
            List<String> persistence,
            List<String> resources,
            List<String> operations,
            List<String> keywords,
            List<StepProfile> steps,
            double confidence,
            boolean executionObserved
    ) {
        public FlowProfile {
            clients = List.copyOf(clients);
            methods = List.copyOf(methods);
            services = List.copyOf(services);
            persistence = List.copyOf(persistence);
            resources = List.copyOf(resources);
            operations = List.copyOf(operations);
            keywords = List.copyOf(keywords);
            steps = List.copyOf(steps);
        }

        public String searchText() {
            return String.join(" ", List.of(
                    title,
                    summary,
                    value(entrypoint),
                    value(handler),
                    value(module),
                    String.join(" ", clients),
                    String.join(" ", methods),
                    String.join(" ", services),
                    String.join(" ", persistence),
                    String.join(" ", resources),
                    String.join(" ", operations),
                    String.join(" ", keywords)
            )).toLowerCase(Locale.ROOT);
        }

        private static String value(String value) {
            return value == null ? "" : value;
        }
    }

    public record StepProfile(
            String nodeId,
            int depth,
            String relation,
            String detail,
            String operation
    ) {
    }
}
