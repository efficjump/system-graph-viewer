package io.systemgraph.viewer.service;

import io.systemgraph.viewer.domain.GraphModels.FlowInfo;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.service.FlowProfileFactory.FlowProfile;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.CALLS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.CALLS_API;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.DEPENDS_ON;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.EXECUTES;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.READS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.ROUTES_TO;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.WRITES;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.COLUMN;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.CLIENT_REQUEST;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.CONTROLLER;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.ENDPOINT;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.EXTERNAL_SYSTEM;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.MAPPER;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.METHOD;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.SERVICE;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.SQL_STATEMENT;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.TABLE;

/**
 * Builds a human-oriented identity and evidence-backed usage context for graph nodes.
 * Raw analyzer identities remain untouched; this projection only controls how a node is explained.
 */
@Component
public class NodePresentationFactory {
    private static final int MAX_TRAVERSAL_DEPTH = 8;
    private static final int MAX_TRAVERSED_NODES = 240;
    private static final int MAX_ENTRYPOINTS = 4;
    private static final int MAX_DATA_ACCESSES = 4;
    private static final int MAX_FEATURES = 4;
    private static final Set<String> FLOW_RELATIONS = Set.of(
            CALLS_API, ROUTES_TO, CALLS, EXECUTES, READS, WRITES, DEPENDS_ON
    );
    private static final Pattern QUALIFIED_TYPE = Pattern.compile(
            "(?:[\\p{Ll}_][\\p{L}\\p{N}_$]*\\.)+([\\p{L}_$][\\p{L}\\p{N}_$]*)"
    );

    private final FlowProfileFactory flowProfileFactory;

    public NodePresentationFactory(FlowProfileFactory flowProfileFactory) {
        this.flowProfileFactory = flowProfileFactory;
    }

    public Map<String, NodePresentation> create(
            List<GraphNode> allNodes,
            List<GraphEdge> allEdges,
            List<FlowInfo> flows,
            Collection<GraphNode> requestedNodes
    ) {
        return create(
                allNodes,
                allEdges,
                flows,
                requestedNodes,
                requestedNodes.stream().map(GraphNode::id).collect(Collectors.toSet())
        );
    }

    public Map<String, NodePresentation> create(
            List<GraphNode> allNodes,
            List<GraphEdge> allEdges,
            List<FlowInfo> flows,
            Collection<GraphNode> requestedNodes,
            Set<String> featureNodeIds
    ) {
        Map<String, GraphNode> nodeIndex = allNodes.stream().collect(Collectors.toMap(
                GraphNode::id,
                Function.identity(),
                (first, ignored) -> first,
                LinkedHashMap::new
        ));
        Map<String, List<GraphNode>> labelGroups = allNodes.stream().collect(Collectors.groupingBy(
                node -> normalized(node.label()),
                LinkedHashMap::new,
                Collectors.toList()
        ));
        Map<String, List<GraphEdge>> incoming = adjacency(allEdges, GraphEdge::target);
        Map<String, List<GraphEdge>> outgoing = adjacency(allEdges, GraphEdge::source);
        LinkedHashMap<String, GraphNode> targets = new LinkedHashMap<>();
        requestedNodes.forEach(node -> targets.putIfAbsent(node.id(), node));
        Map<String, FeatureCollection> features = featureContexts(
                flows,
                allNodes,
                allEdges,
                featureNodeIds.stream().filter(targets::containsKey).collect(Collectors.toSet())
        );

        Map<String, NodePresentation> result = new LinkedHashMap<>();
        for (GraphNode node : targets.values()) {
            List<GraphNode> labelGroup = labelGroups.getOrDefault(normalized(node.label()), List.of(node));
            FeatureCollection featureCollection = features.getOrDefault(
                    node.id(),
                    new FeatureCollection(0, List.of())
            );
            List<String> traversedEntrypoints = entrypoints(node, nodeIndex, incoming);
            List<String> entrypoints = mergeEntrypoints(featureCollection.items(), traversedEntrypoints);
            List<DataAccess> dataAccesses = dataAccesses(node, nodeIndex, outgoing);
            String owner = owner(node);
            String signature = conciseSignature(node);
            String role = role(node);
            String module = attribute(node, "module");
            String displayName = displayName(node, owner);
            result.put(node.id(), new NodePresentation(
                    displayName,
                    graphLabel(node, labelGroup),
                    role,
                    blankToNull(owner),
                    blankToNull(signature),
                    blankToNull(module),
                    summary(node, role, entrypoints, dataAccesses),
                    entrypoints,
                    dataAccesses,
                    incoming.getOrDefault(node.id(), List.of()).size(),
                    outgoing.getOrDefault(node.id(), List.of()).size(),
                    featureCollection.totalCount(),
                    featureCollection.items()
            ));
        }
        return Map.copyOf(result);
    }

    private Map<String, FeatureCollection> featureContexts(
            List<FlowInfo> flows,
            List<GraphNode> nodes,
            List<GraphEdge> edges,
            Set<String> requestedNodeIds
    ) {
        Map<String, LinkedHashMap<String, FeatureContext>> byNode = new LinkedHashMap<>();
        for (FlowInfo flow : flows) {
            LinkedHashSet<String> matchedNodeIds = flow.steps().stream()
                    .map(step -> step.nodeId())
                    .filter(requestedNodeIds::contains)
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            if (matchedNodeIds.isEmpty()) {
                continue;
            }
            FlowProfile profile = flowProfileFactory.create(flow, nodes, edges);
            FeatureContext context = new FeatureContext(
                    flow.id(),
                    profile.title(),
                    profile.entrypoint(),
                    profile.summary()
            );
            for (String nodeId : matchedNodeIds) {
                byNode.computeIfAbsent(nodeId, ignored -> new LinkedHashMap<>())
                        .putIfAbsent(flow.id(), context);
            }
        }

        Map<String, FeatureCollection> result = new LinkedHashMap<>();
        byNode.forEach((nodeId, contexts) -> {
            List<FeatureContext> sorted = contexts.values().stream()
                    .sorted(Comparator.comparing(FeatureContext::entrypoint, Comparator.nullsLast(String::compareTo))
                            .thenComparing(FeatureContext::title))
                    .toList();
            result.put(nodeId, new FeatureCollection(
                    sorted.size(),
                    sorted.stream().limit(MAX_FEATURES).toList()
            ));
        });
        return result;
    }

    private Map<String, List<GraphEdge>> adjacency(
            List<GraphEdge> edges,
            Function<GraphEdge, String> key
    ) {
        Map<String, List<GraphEdge>> result = new LinkedHashMap<>();
        for (GraphEdge edge : edges) {
            result.computeIfAbsent(key.apply(edge), ignored -> new ArrayList<>()).add(edge);
        }
        result.values().forEach(values -> values.sort(
                Comparator.comparingDouble(GraphEdge::confidence).reversed()
                        .thenComparing(GraphEdge::type)
                        .thenComparing(GraphEdge::id)
        ));
        return result;
    }

    private List<String> entrypoints(
            GraphNode start,
            Map<String, GraphNode> nodes,
            Map<String, List<GraphEdge>> incoming
    ) {
        Map<String, Anchor> found = new LinkedHashMap<>();
        ArrayDeque<NodeDepth> queue = new ArrayDeque<>();
        Set<String> visited = new LinkedHashSet<>();
        queue.add(new NodeDepth(start.id(), 0));
        while (!queue.isEmpty() && visited.size() < MAX_TRAVERSED_NODES) {
            NodeDepth current = queue.removeFirst();
            if (!visited.add(current.nodeId()) || current.depth() > MAX_TRAVERSAL_DEPTH) {
                continue;
            }
            GraphNode node = nodes.get(current.nodeId());
            if (node != null && ENDPOINT.equals(node.type())) {
                found.putIfAbsent(node.id(), new Anchor(node.label(), current.depth()));
                continue;
            }
            if (current.depth() == MAX_TRAVERSAL_DEPTH) {
                continue;
            }
            for (GraphEdge edge : incoming.getOrDefault(current.nodeId(), List.of())) {
                if (FLOW_RELATIONS.contains(edge.type())) {
                    queue.addLast(new NodeDepth(edge.source(), current.depth() + 1));
                }
            }
        }
        return found.values().stream()
                .sorted(Comparator.comparingInt(Anchor::depth).thenComparing(Anchor::label))
                .map(Anchor::label)
                .limit(MAX_ENTRYPOINTS)
                .toList();
    }

    private List<String> mergeEntrypoints(
            List<FeatureContext> features,
            List<String> traversedEntrypoints
    ) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        features.stream().map(FeatureContext::entrypoint)
                .filter(value -> value != null && !value.isBlank())
                .forEach(result::add);
        result.addAll(traversedEntrypoints);
        return result.stream().limit(MAX_ENTRYPOINTS).toList();
    }

    private List<DataAccess> dataAccesses(
            GraphNode start,
            Map<String, GraphNode> nodes,
            Map<String, List<GraphEdge>> outgoing
    ) {
        Map<String, MutableDataAccess> found = new LinkedHashMap<>();
        ArrayDeque<NodeDepth> queue = new ArrayDeque<>();
        Map<String, Integer> visitedDepth = new LinkedHashMap<>();
        queue.add(new NodeDepth(start.id(), 0));
        while (!queue.isEmpty() && visitedDepth.size() < MAX_TRAVERSED_NODES) {
            NodeDepth current = queue.removeFirst();
            Integer previousDepth = visitedDepth.get(current.nodeId());
            if (previousDepth != null && previousDepth <= current.depth()) {
                continue;
            }
            visitedDepth.put(current.nodeId(), current.depth());
            if (current.depth() >= MAX_TRAVERSAL_DEPTH) {
                continue;
            }
            for (GraphEdge edge : outgoing.getOrDefault(current.nodeId(), List.of())) {
                if (!FLOW_RELATIONS.contains(edge.type())) {
                    continue;
                }
                GraphNode target = nodes.get(edge.target());
                if (target == null) {
                    continue;
                }
                int depth = current.depth() + 1;
                if (TABLE.equals(target.type()) || EXTERNAL_SYSTEM.equals(target.type())) {
                    MutableDataAccess access = found.computeIfAbsent(target.id(), ignored -> new MutableDataAccess(
                            target.id(),
                            target.label(),
                            target.qualifiedName(),
                            depth
                    ));
                    access.depth = Math.min(access.depth, depth);
                    access.operations.add(accessOperation(edge, target));
                    continue;
                }
                queue.addLast(new NodeDepth(target.id(), depth));
            }
        }
        return found.values().stream()
                .sorted(Comparator.comparingInt((MutableDataAccess value) -> value.depth)
                        .thenComparing(value -> value.label))
                .limit(MAX_DATA_ACCESSES)
                .map(value -> new DataAccess(
                        value.nodeId,
                        value.label,
                        value.qualifiedName,
                        orderedOperations(value.operations)
                ))
                .toList();
    }

    private String accessOperation(GraphEdge edge, GraphNode target) {
        if (WRITES.equals(edge.type())) {
            return "WRITE";
        }
        if (READS.equals(edge.type())) {
            return "READ";
        }
        if (EXTERNAL_SYSTEM.equals(target.type())) {
            return "CALL";
        }
        return "ACCESS";
    }

    private List<String> orderedOperations(Set<String> operations) {
        return operations.stream()
                .sorted(Comparator.comparingInt(this::operationOrder).thenComparing(Function.identity()))
                .toList();
    }

    private int operationOrder(String operation) {
        return switch (operation) {
            case "READ" -> 0;
            case "WRITE" -> 1;
            case "CALL" -> 2;
            default -> 3;
        };
    }

    private String graphLabel(GraphNode node, List<GraphNode> labelGroup) {
        if (labelGroup.size() <= 1) {
            return node.label();
        }
        String qualifier = qualifier(node);
        String baseQualifier = qualifier;
        String member = node.label();
        long sameQualifier = labelGroup.stream()
                .filter(candidate -> qualifier(candidate).equalsIgnoreCase(baseQualifier))
                .count();
        if (sameQualifier > 1 && METHOD.equals(node.type())) {
            member = conciseSignature(node);
        }
        String candidate = contextualLabel(qualifier, member);
        long sameCandidate = labelGroup.stream()
                .map(other -> baseContextualLabel(other, labelGroup))
                .filter(candidate::equalsIgnoreCase)
                .count();
        if (sameCandidate > 1) {
            String module = simpleModule(attribute(node, "module"));
            if (!module.isBlank()) {
                qualifier = module + " · " + qualifier;
            } else {
                String qualifiedOwner = qualifiedOwner(node);
                if (!qualifiedOwner.isBlank()) {
                    qualifier = qualifiedOwner;
                }
            }
        }
        return contextualLabel(qualifier, member);
    }

    private String baseContextualLabel(GraphNode node, List<GraphNode> labelGroup) {
        String qualifier = qualifier(node);
        long sameQualifier = labelGroup.stream()
                .filter(candidate -> qualifier(candidate).equalsIgnoreCase(qualifier))
                .count();
        String member = sameQualifier > 1 && METHOD.equals(node.type())
                ? conciseSignature(node)
                : node.label();
        return contextualLabel(qualifier, member);
    }

    private String contextualLabel(String qualifier, String member) {
        return qualifier == null || qualifier.isBlank() ? member : qualifier + "\n" + member;
    }

    private String qualifier(GraphNode node) {
        String owner = owner(node);
        if (CLIENT_REQUEST.equals(node.type())) {
            return "Frontend";
        }
        if (SQL_STATEMENT.equals(node.type())) {
            return owner.isBlank() ? "SQL" : owner + " · SQL";
        }
        if (METHOD.equals(node.type())) {
            return owner;
        }
        if (ENDPOINT.equals(node.type())) {
            String method = attribute(node, "httpMethod");
            return method.isBlank() ? "API" : method.toUpperCase(Locale.ROOT) + " API";
        }
        if (TABLE.equals(node.type()) || COLUMN.equals(node.type())) {
            String qualified = value(node.qualifiedName());
            int separator = qualified.lastIndexOf('.');
            return separator > 0 ? qualified.substring(0, separator) : role(node);
        }
        return role(node);
    }

    private String displayName(GraphNode node, String owner) {
        if (CLIENT_REQUEST.equals(node.type())) {
            String function = firstAttribute(node, "functionName", "sourceFile");
            String method = firstAttribute(node, "httpMethod");
            String path = firstAttribute(node, "path");
            return function + (path.isBlank() ? "" : " · " + method + " " + path);
        }
        if (METHOD.equals(node.type()) && !owner.isBlank()) {
            return owner + "." + node.label();
        }
        if (SQL_STATEMENT.equals(node.type())) {
            return (owner.isBlank() ? node.label() : owner + "." + node.label()) + " (SQL)";
        }
        if (TABLE.equals(node.type()) || COLUMN.equals(node.type())) {
            return value(node.qualifiedName()).isBlank() ? node.label() : node.qualifiedName();
        }
        return node.label();
    }

    private String summary(
            GraphNode node,
            String role,
            List<String> entrypoints,
            List<DataAccess> accesses
    ) {
        StringBuilder result = new StringBuilder(roleDescription(node, role));
        if (!entrypoints.isEmpty() && !ENDPOINT.equals(node.type())) {
            result.append(' ').append(list(entrypoints, 2)).append(" 요청 경로에 포함됩니다.");
        }
        if (!accesses.isEmpty() && !TABLE.equals(node.type())) {
            result.append(' ').append(accessSummary(accesses));
        }
        return result.toString().strip();
    }

    private String roleDescription(GraphNode node, String role) {
        String ownerType = attribute(node, "ownerType").toLowerCase(Locale.ROOT);
        if (CLIENT_REQUEST.equals(node.type())) {
            return "브라우저 화면이나 클라이언트 로직에서 백엔드 API를 호출하는 요청입니다.";
        }
        if (ENDPOINT.equals(node.type())) {
            return "애플리케이션 요청이 시작되는 HTTP 진입점입니다.";
        }
        if (METHOD.equals(node.type()) && "controller".equals(ownerType)) {
            return "HTTP 요청을 받아 다음 처리로 전달하는 컨트롤러 메서드입니다.";
        }
        if (METHOD.equals(node.type()) && "service".equals(ownerType)) {
            return "비즈니스 로직을 수행하는 서비스 메서드입니다.";
        }
        if (METHOD.equals(node.type()) && Set.of("mapper", "repository", "dao").contains(ownerType)) {
            return "SQL 실행과 데이터 접근을 연결하는 데이터 접근 메서드입니다.";
        }
        if (METHOD.equals(node.type()) && Boolean.FALSE.equals(node.attributes().get("declaration"))) {
            return "분석 범위 밖의 선언을 호출하는 메서드 참조입니다.";
        }
        if (METHOD.equals(node.type())) {
            return "애플리케이션 처리에 참여하는 메서드입니다.";
        }
        if (SQL_STATEMENT.equals(node.type())) {
            String command = firstAttribute(node, "command", "declaredCommand", "operation");
            return (command.isBlank() ? "SQL" : command.toUpperCase(Locale.ROOT) + " SQL") + " 문장입니다.";
        }
        if (TABLE.equals(node.type())) {
            return "애플리케이션이 사용하는 데이터 저장소 테이블입니다.";
        }
        if (EXTERNAL_SYSTEM.equals(node.type())) {
            return "애플리케이션이 통신하는 외부 시스템입니다.";
        }
        return role + " 역할의 구성 요소입니다.";
    }

    private String accessSummary(List<DataAccess> accesses) {
        List<String> descriptions = accesses.stream().limit(3)
                .map(access -> {
                    String target = value(access.qualifiedName()).isBlank()
                            ? access.label()
                            : access.qualifiedName();
                    return target + " " + operationDescription(access.operations());
                })
                .toList();
        int remaining = accesses.size() - descriptions.size();
        return String.join(", ", descriptions)
                + (remaining > 0 ? " 외 " + remaining + "개 데이터 대상" : "")
                + "으로 이어집니다.";
    }

    private String operationDescription(List<String> operations) {
        boolean reads = operations.contains("READ");
        boolean writes = operations.contains("WRITE");
        if (reads && writes) {
            return "조회·변경";
        }
        if (writes) {
            return "변경";
        }
        if (reads) {
            return "조회";
        }
        if (operations.contains("CALL")) {
            return "호출";
        }
        return "접근";
    }

    private String list(List<String> values, int maximum) {
        List<String> displayed = values.stream().limit(maximum).toList();
        int remaining = values.size() - displayed.size();
        return String.join(", ", displayed) + (remaining > 0 ? " 외 " + remaining + "개" : "");
    }

    private String role(GraphNode node) {
        String ownerType = attribute(node, "ownerType").toLowerCase(Locale.ROOT);
        if (METHOD.equals(node.type())) {
            return switch (ownerType) {
                case "controller" -> "컨트롤러 메서드";
                case "service" -> "서비스 메서드";
                case "mapper", "repository", "dao" -> "데이터 접근 메서드";
                default -> Boolean.FALSE.equals(node.attributes().get("declaration"))
                        ? "외부 메서드 참조"
                        : "메서드";
            };
        }
        return switch (node.type()) {
            case CLIENT_REQUEST -> "프런트엔드 API 호출";
            case ENDPOINT -> "HTTP 진입점";
            case CONTROLLER -> "컨트롤러";
            case SERVICE -> "서비스";
            case MAPPER -> "데이터 접근 구성 요소";
            case SQL_STATEMENT -> {
                String command = firstAttribute(node, "command", "declaredCommand", "operation");
                yield command.isBlank() ? "SQL 문장" : command.toUpperCase(Locale.ROOT) + " SQL";
            }
            case TABLE -> "데이터베이스 테이블";
            case COLUMN -> "테이블 컬럼";
            case EXTERNAL_SYSTEM -> "외부 시스템";
            default -> wireValue(node.type());
        };
    }

    private String owner(GraphNode node) {
        String explicit = attribute(node, "ownerFqcn");
        if (!explicit.isBlank()) {
            return simpleName(explicit);
        }
        return simpleName(qualifiedOwner(node));
    }

    private String qualifiedOwner(GraphNode node) {
        String explicit = attribute(node, "ownerFqcn");
        if (!explicit.isBlank()) {
            return explicit;
        }
        String qualified = value(node.qualifiedName());
        int memberSeparator = qualified.indexOf('#');
        return memberSeparator < 0 ? "" : qualified.substring(0, memberSeparator);
    }

    private String conciseSignature(GraphNode node) {
        String signature = firstAttribute(node, "signature");
        if (signature.isBlank()) {
            String qualified = value(node.qualifiedName());
            int memberSeparator = qualified.indexOf('#');
            signature = memberSeparator < 0 ? node.label() : qualified.substring(memberSeparator + 1);
        }
        return QUALIFIED_TYPE.matcher(signature).replaceAll("$1").replace(",", ", ");
    }

    private String simpleName(String qualified) {
        String result = value(qualified);
        if (result.isBlank()) {
            return "";
        }
        int memberSeparator = result.indexOf('#');
        if (memberSeparator >= 0) {
            result = result.substring(0, memberSeparator);
        }
        int typeSeparator = Math.max(result.lastIndexOf('.'), result.lastIndexOf('$'));
        return typeSeparator < 0 ? result : result.substring(typeSeparator + 1);
    }

    private String simpleModule(String module) {
        String normalized = value(module).replace('\\', '/');
        int separator = normalized.lastIndexOf('/');
        return separator < 0 ? normalized : normalized.substring(separator + 1);
    }

    private String firstAttribute(GraphNode node, String... keys) {
        for (String key : keys) {
            String result = attribute(node, key);
            if (!result.isBlank()) {
                return result;
            }
        }
        return "";
    }

    private String attribute(GraphNode node, String key) {
        Object result = node.attributes().get(key);
        return result == null ? "" : String.valueOf(result).strip();
    }

    private String normalized(String value) {
        return value(value).toLowerCase(Locale.ROOT);
    }

    private String wireValue(String value) {
        return value(value).toUpperCase(Locale.ROOT).replace('-', '_');
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private String value(String value) {
        return value == null ? "" : value.strip();
    }

    public record NodePresentation(
            String displayName,
            String graphLabel,
            String role,
            String owner,
            String signature,
            String module,
            String summary,
            List<String> entrypoints,
            List<DataAccess> dataAccesses,
            int incomingCount,
            int outgoingCount,
            int featureCount,
            List<FeatureContext> features
    ) {
        public NodePresentation {
            entrypoints = List.copyOf(entrypoints);
            dataAccesses = List.copyOf(dataAccesses);
            features = List.copyOf(features);
        }
    }

    public record DataAccess(
            String nodeId,
            String label,
            String qualifiedName,
            List<String> operations
    ) {
        public DataAccess {
            operations = List.copyOf(operations);
        }
    }

    public record FeatureContext(
            String flowId,
            String title,
            String entrypoint,
            String summary
    ) {
    }

    private record FeatureCollection(int totalCount, List<FeatureContext> items) {
    }

    private record NodeDepth(String nodeId, int depth) {
    }

    private record Anchor(String label, int depth) {
    }

    private static final class MutableDataAccess {
        private final String nodeId;
        private final String label;
        private final String qualifiedName;
        private final Set<String> operations = new LinkedHashSet<>();
        private int depth;

        private MutableDataAccess(
                String nodeId,
                String label,
                String qualifiedName,
                int depth
        ) {
            this.nodeId = nodeId;
            this.label = label;
            this.qualifiedName = qualifiedName;
            this.depth = depth;
        }
    }
}
