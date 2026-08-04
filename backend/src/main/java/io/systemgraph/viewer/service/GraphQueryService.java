package io.systemgraph.viewer.service;

import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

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
 * Produces bounded, evidence-preserving graph projections from an immutable analysis snapshot.
 * The projection is deterministic and query-driven so callers never have to rely on analyzer
 * insertion order or download an entire monorepo graph to find one symbol.
 */
@Service
public class GraphQueryService {
    public static final int DEFAULT_LIMIT = 72;
    public static final int MAX_LIMIT = 500;
    public static final int DEFAULT_DEPTH = 6;

    public Projection project(AnalysisSnapshot snapshot, Query requested) {
        Query query = requested == null ? Query.defaults() : requested.normalized();
        Map<String, GraphNode> nodeIndex = snapshot.nodes().stream().collect(Collectors.toMap(
                GraphNode::id,
                Function.identity(),
                (first, ignored) -> first,
                LinkedHashMap::new
        ));
        Set<String> eligibleIds = snapshot.nodes().stream()
                .filter(node -> query.layers().isEmpty()
                        || query.layers().contains(normalizeLayer(layer(node))))
                .map(GraphNode::id)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        List<GraphNode> eligibleNodes = snapshot.nodes().stream()
                .filter(node -> eligibleIds.contains(node.id()))
                .toList();
        List<GraphEdge> eligibleEdges = snapshot.edges().stream()
                .filter(edge -> eligibleIds.contains(edge.source()) && eligibleIds.contains(edge.target()))
                .filter(edge -> edge.confidence() >= query.minimumConfidence())
                .filter(edge -> query.derivation().equals("ALL")
                        || publicDerivation(edge).equals(query.derivation()))
                .filter(edge -> query.relationScope().includes(edge.type()))
                .toList();

        Map<String, Integer> degree = new HashMap<>();
        for (GraphEdge edge : eligibleEdges) {
            degree.merge(edge.source(), 1, Integer::sum);
            degree.merge(edge.target(), 1, Integer::sum);
        }
        List<ScoredNode> matches = query.query().isBlank()
                ? List.of()
                : eligibleNodes.stream()
                .map(node -> new ScoredNode(node, matchScore(node, query.query(), degree.getOrDefault(node.id(), 0))))
                .filter(candidate -> candidate.score() >= 0)
                .sorted(scoredNodeComparator())
                .toList();

        List<GraphNode> seeds;
        if (!query.rootId().isBlank()) {
            GraphNode root = nodeIndex.get(query.rootId());
            seeds = root != null && eligibleIds.contains(root.id()) ? List.of(root) : List.of();
        } else if (!query.query().isBlank()) {
            int matchSeedLimit = Math.min(query.limit(), Math.max(1, Math.min(48, query.limit() / 3)));
            seeds = matches.stream().limit(matchSeedLimit).map(ScoredNode::node).toList();
        } else {
            seeds = representativeSeeds(eligibleNodes, degree, query.limit());
        }

        if (seeds.isEmpty()) {
            return new Projection(
                    List.of(), List.of(), responseMatches(matches, query.limit()),
                    eligibleNodes.size(), eligibleEdges.size(), matches.size(), query.maxDepth(),
                    !eligibleNodes.isEmpty(), emptyReason(query)
            );
        }

        Map<String, List<GraphEdge>> outgoing = adjacency(eligibleEdges, GraphEdge::source);
        Map<String, List<GraphEdge>> incoming = adjacency(eligibleEdges, GraphEdge::target);
        Comparator<GraphEdge> edgeComparator = Comparator
                .comparingDouble((GraphEdge edge) -> traversalScore(edge, nodeIndex, degree)).reversed()
                .thenComparing(GraphEdge::id);
        outgoing.values().forEach(edges -> edges.sort(edgeComparator));
        incoming.values().forEach(edges -> edges.sort(edgeComparator));

        LinkedHashSet<String> included = new LinkedHashSet<>();
        LinkedHashSet<String> traversalEdges = new LinkedHashSet<>();
        Queue<Visit> queue = new ArrayDeque<>();
        boolean representativeMode = query.query().isBlank() && query.rootId().isBlank();
        Direction effectiveDirection = effectiveDirection(query, seeds);
        Map<String, Integer> includedByLayer = new HashMap<>();
        for (GraphNode seed : seeds) {
            if (included.size() >= query.limit()) break;
            included.add(seed.id());
            includedByLayer.merge(layer(seed), 1, Integer::sum);
            if (effectiveDirection == Direction.BOTH || effectiveDirection == Direction.AUTO) {
                queue.add(new Visit(seed.id(), 0, Direction.UPSTREAM));
                queue.add(new Visit(seed.id(), 0, Direction.DOWNSTREAM));
            } else {
                queue.add(new Visit(seed.id(), 0, effectiveDirection));
            }
        }
        boolean hitNodeBudget = seeds.size() > included.size();
        Set<Expansion> expanded = new LinkedHashSet<>();
        Set<String> matchedIds = matches.stream().map(candidate -> candidate.node().id()).collect(Collectors.toSet());

        while (!queue.isEmpty()) {
            Visit current = queue.remove();
            if (!expanded.add(new Expansion(current.nodeId(), current.direction()))) continue;
            if (current.depth() >= query.maxDepth()) continue;

            List<GraphEdge> connected = switch (current.direction()) {
                case UPSTREAM -> incoming.getOrDefault(current.nodeId(), List.of());
                case DOWNSTREAM -> outgoing.getOrDefault(current.nodeId(), List.of());
                case BOTH, AUTO -> List.of();
            };
            for (GraphEdge edge : connected) {
                String nextId = edge.source().equals(current.nodeId()) ? edge.target() : edge.source();
                GraphNode next = nodeIndex.get(nextId);
                if (next == null || skipNoisyColumnExpansion(query, current, next, matchedIds)) continue;
                if (!included.contains(nextId)) {
                    String nextLayer = layer(next);
                    if (representativeMode
                            && includedByLayer.getOrDefault(nextLayer, 0)
                            >= representativeLayerBudget(nextLayer, query.limit())) {
                        continue;
                    }
                    if (included.size() >= query.limit()) {
                        hitNodeBudget = true;
                        continue;
                    }
                    included.add(nextId);
                    includedByLayer.merge(nextLayer, 1, Integer::sum);
                }
                queue.add(new Visit(nextId, current.depth() + 1, current.direction()));
                traversalEdges.add(edge.id());
            }
        }

        List<GraphNode> projectedNodes = included.stream()
                .map(nodeIndex::get)
                .filter(java.util.Objects::nonNull)
                .toList();
        int edgeLimit = Math.max(query.limit(), query.limit() * 6);
        List<GraphEdge> internalEdges = eligibleEdges.stream()
                .filter(edge -> included.contains(edge.source()) && included.contains(edge.target()))
                .sorted(Comparator
                        .comparing((GraphEdge edge) -> !traversalEdges.contains(edge.id()))
                        .thenComparing(edgeComparator))
                .toList();
        List<GraphEdge> projectedEdges = internalEdges.stream().limit(edgeLimit).toList();
        boolean truncated = projectedNodes.size() < eligibleNodes.size()
                || projectedEdges.size() < eligibleEdges.size()
                || hitNodeBudget;
        String reason = truncated ? truncationReason(query, hitNodeBudget, projectedEdges.size() < internalEdges.size()) : null;

        return new Projection(
                projectedNodes,
                projectedEdges,
                responseMatches(matches, query.limit()),
                eligibleNodes.size(),
                eligibleEdges.size(),
                matches.size(),
                query.maxDepth(),
                truncated,
                reason
        );
    }

    public Map<String, Integer> layerCounts(AnalysisSnapshot snapshot) {
        Map<String, Integer> result = new LinkedHashMap<>();
        snapshot.nodes().forEach(node -> result.merge(layer(node), 1, Integer::sum));
        return Map.copyOf(result);
    }

    public Map<String, Integer> derivationCounts(AnalysisSnapshot snapshot) {
        Map<String, Integer> result = new LinkedHashMap<>();
        snapshot.edges().forEach(edge -> result.merge(publicDerivation(edge), 1, Integer::sum));
        return Map.copyOf(result);
    }

    private List<GraphNode> representativeSeeds(
            List<GraphNode> nodes,
            Map<String, Integer> degree,
            int limit
    ) {
        int desired = Math.min(Math.max(6, limit / 8), 28);
        Map<String, List<GraphNode>> byLayer = nodes.stream()
                .filter(node -> !COLUMN.equals(node.type()))
                .sorted(Comparator
                        .comparingDouble((GraphNode node) -> representativeScore(node, degree.getOrDefault(node.id(), 0)))
                        .reversed()
                        .thenComparing(GraphNode::id))
                .collect(Collectors.groupingBy(
                        this::layer,
                        LinkedHashMap::new,
                        Collectors.toList()
                ));
        List<String> layerOrder = List.of("Client", "API", "Application", "Persistence", "SQL", "Database", "External", "Custom");
        LinkedHashSet<GraphNode> result = new LinkedHashSet<>();
        int round = 0;
        while (result.size() < desired) {
            boolean added = false;
            for (String layer : layerOrder) {
                List<GraphNode> candidates = byLayer.getOrDefault(layer, List.of());
                if (round < candidates.size()) {
                    result.add(candidates.get(round));
                    added = true;
                    if (result.size() >= desired) break;
                }
            }
            if (!added) break;
            round++;
        }
        return List.copyOf(result);
    }

    private double representativeScore(GraphNode node, int degree) {
        double typeScore = switch (node.type()) {
            case CLIENT_REQUEST -> 124;
            case ENDPOINT -> 120;
            case TABLE -> 112;
            case EXTERNAL_SYSTEM -> 108;
            case CONTROLLER -> 96;
            case SERVICE -> 92;
            case MAPPER -> 88;
            case SQL_STATEMENT -> 84;
            case METHOD -> 58;
            case COLUMN -> 5;
            default -> 45;
        };
        double evidenceScore = Math.min(12, node.evidence().size() * 3.0);
        double declarationScore = Boolean.TRUE.equals(node.attributes().get("declaration")) ? 8 : 0;
        return typeScore + evidenceScore + declarationScore + Math.min(36, Math.log1p(degree) * 9);
    }

    private int representativeLayerBudget(String layer, int limit) {
        double ratio = switch (layer) {
            case "Client" -> 0.16;
            case "Application" -> 0.38;
            case "API" -> 0.22;
            case "Persistence", "SQL", "Database" -> 0.20;
            case "External" -> 0.12;
            default -> 0.18;
        };
        return Math.max(4, (int) Math.ceil(limit * ratio));
    }

    private int matchScore(GraphNode node, String rawQuery, int degree) {
        String query = normalize(rawQuery);
        List<String> terms = List.of(query.split("\\s+"));
        String label = normalize(node.label());
        String qualified = normalize(node.qualifiedName());
        String attributes = normalize(node.attributes().entrySet().stream()
                .map(entry -> entry.getKey() + " " + String.valueOf(entry.getValue()))
                .collect(Collectors.joining(" ")));
        String evidence = normalize(node.evidence().stream()
                .map(item -> item.relativePath() + " " + String.valueOf(item.excerpt()))
                .collect(Collectors.joining(" ")));
        String searchable = String.join(" ", label, qualified, normalize(node.type()),
                normalize(layer(node)), attributes, evidence);
        if (terms.stream().anyMatch(term -> !searchable.contains(term))) return -1;

        int score = 0;
        if (label.equals(query)) score += 2_000;
        if (qualified.equals(query)) score += 1_900;
        if (simpleQualifiedName(qualified).equals(query)) score += 1_750;
        if (label.startsWith(query)) score += 1_100;
        if (qualified.endsWith("." + query) || qualified.contains("#" + query + "(")) score += 1_000;
        Set<String> labelTokens = tokenSet(label);
        Set<String> qualifiedTokens = tokenSet(qualified);
        for (String term : terms) {
            if (labelTokens.contains(term)) score += 500;
            else if (qualifiedTokens.contains(term)) score += 350;
            else if (attributes.contains(term)) score += 180;
            else if (evidence.contains(term)) score += 80;
            else score += 40;
        }
        score += Math.min(120, degree * 3);
        score += (int) representativeScore(node, degree);
        return score;
    }

    private Comparator<ScoredNode> scoredNodeComparator() {
        return Comparator.comparingInt(ScoredNode::score).reversed()
                .thenComparing(candidate -> candidate.node().label(), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(candidate -> candidate.node().id());
    }

    private List<GraphNode> responseMatches(List<ScoredNode> matches, int limit) {
        return matches.stream()
                .limit(Math.min(100, limit))
                .map(ScoredNode::node)
                .toList();
    }

    private Map<String, List<GraphEdge>> adjacency(
            List<GraphEdge> edges,
            Function<GraphEdge, String> key
    ) {
        Map<String, List<GraphEdge>> result = new HashMap<>();
        edges.forEach(edge -> result.computeIfAbsent(key.apply(edge), ignored -> new ArrayList<>()).add(edge));
        return result;
    }

    private double traversalScore(GraphEdge edge, Map<String, GraphNode> nodes, Map<String, Integer> degree) {
        GraphNode source = nodes.get(edge.source());
        GraphNode target = nodes.get(edge.target());
        double semantic = switch (edge.type()) {
            case "calls-api" -> 44;
            case "routes-to", "calls", "executes", "reads", "writes" -> 40;
            case "foreign-key", "sql-join" -> 28;
            case "declares" -> 22;
            case "contains" -> 4;
            default -> 15;
        };
        double nodeScore = Math.max(
                source == null ? 0 : representativeScore(source, degree.getOrDefault(source.id(), 0)),
                target == null ? 0 : representativeScore(target, degree.getOrDefault(target.id(), 0))
        );
        return edge.confidence() * 100 + semantic + nodeScore / 10;
    }

    private boolean skipNoisyColumnExpansion(
            Query query,
            Visit current,
            GraphNode next,
            Set<String> matchedIds
    ) {
        if (!COLUMN.equals(next.type())) return false;
        if (matchedIds.contains(next.id()) || next.id().equals(query.rootId())) return false;
        return query.query().isBlank() || current.depth() > 0;
    }

    private String publicDerivation(GraphEdge edge) {
        if (Boolean.TRUE.equals(edge.attributes().get("runtimeObserved"))) return "OBSERVED";
        String value = normalize(edge.derivation());
        if (value.contains("jdbc") || value.contains("declared") || value.contains("ddl")) return "DECLARED";
        if (value.contains("inference") || value.contains("heuristic")) return "INFERRED";
        if (value.contains("runtime")) return "OBSERVED";
        return "STATIC";
    }

    private Direction effectiveDirection(Query query, List<GraphNode> seeds) {
        if (query.direction() != Direction.AUTO || seeds.isEmpty()) {
            return query.direction();
        }
        GraphNode primary = seeds.getFirst();
        if (CLIENT_REQUEST.equals(primary.type()) || ENDPOINT.equals(primary.type())) {
            return Direction.DOWNSTREAM;
        }
        if (TABLE.equals(primary.type()) || COLUMN.equals(primary.type())) {
            return Direction.UPSTREAM;
        }
        return Direction.BOTH;
    }

    private String layer(GraphNode node) {
        if (METHOD.equals(node.type())
                && MAPPER.equals(String.valueOf(node.attributes().get("ownerType")))) {
            return "Persistence";
        }
        return layer(node.type());
    }

    private String layer(String type) {
        if (CLIENT_REQUEST.equals(type)) return "Client";
        if (ENDPOINT.equals(type) || CONTROLLER.equals(type)) return "API";
        if (SERVICE.equals(type) || METHOD.equals(type)) return "Application";
        if (MAPPER.equals(type)) return "Persistence";
        if (SQL_STATEMENT.equals(type)) return "SQL";
        if (TABLE.equals(type) || COLUMN.equals(type)) return "Database";
        if (EXTERNAL_SYSTEM.equals(type)) return "External";
        return "Custom";
    }

    private String normalizeLayer(String value) {
        return normalize(value).toUpperCase(Locale.ROOT);
    }

    private String normalize(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value, Normalizer.Form.NFKC)
                .strip()
                .toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ");
    }

    private Set<String> tokenSet(String value) {
        return Arrays.stream(value.split("[^\\p{L}\\p{N}_$]+"))
                .filter(token -> !token.isBlank())
                .collect(Collectors.toSet());
    }

    private String simpleQualifiedName(String qualified) {
        int hash = qualified.lastIndexOf('#');
        if (hash >= 0) {
            int end = qualified.indexOf('(', hash);
            return end > hash ? qualified.substring(hash + 1, end) : qualified.substring(hash + 1);
        }
        int dot = qualified.lastIndexOf('.');
        return dot >= 0 ? qualified.substring(dot + 1) : qualified;
    }

    private String truncationReason(Query query, boolean nodeBudget, boolean edgeBudget) {
        if (!query.query().isBlank() || !query.rootId().isBlank()) {
            return "검색 또는 선택 항목을 중심으로 연결 경로를 제한해 표시합니다."
                    + (nodeBudget || edgeBudget ? " 더 좁은 검색어나 필터를 적용하면 경로를 정밀하게 볼 수 있습니다." : "");
        }
        return "전체 구조에서 레이어와 연결성을 기준으로 고른 대표 경로입니다. 검색하면 해당 로직 중심의 경로를 다시 계산합니다.";
    }

    private String emptyReason(Query query) {
        if (!query.rootId().isBlank()) return "선택한 항목이 현재 필터 범위에 없습니다.";
        if (!query.query().isBlank()) return "검색어와 직접 일치하는 구성 요소가 없습니다.";
        return "현재 필터 범위에 표시할 구성 요소가 없습니다.";
    }

    public enum Direction {
        AUTO, BOTH, UPSTREAM, DOWNSTREAM;

        public static Direction parse(String value) {
            if (value == null || value.isBlank()) return AUTO;
            try {
                return valueOf(value.strip().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                return AUTO;
            }
        }
    }

    public enum RelationScope {
        FLOW, STRUCTURE, ALL;

        private static final Set<String> FLOW_TYPES = Set.of(
                "routes-to", "calls", "executes", "reads", "writes", "depends-on"
        );
        private static final Set<String> STRUCTURE_TYPES = Set.of(
                "declares", "contains", "foreign-key", "sql-join"
        );

        public boolean includes(String edgeType) {
            return switch (this) {
                case ALL -> true;
                case FLOW -> FLOW_TYPES.contains(edgeType);
                case STRUCTURE -> STRUCTURE_TYPES.contains(edgeType);
            };
        }

        public static RelationScope parse(String value) {
            if (value == null || value.isBlank()) return FLOW;
            try {
                return valueOf(value.strip().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                return FLOW;
            }
        }
    }

    public record Query(
            String query,
            Set<String> layers,
            String derivation,
            double minimumConfidence,
            int maxDepth,
            int limit,
            String rootId,
            Direction direction,
            RelationScope relationScope
    ) {
        public Query(
                String query,
                Set<String> layers,
                String derivation,
                double minimumConfidence,
                int maxDepth,
                int limit,
                String rootId,
                Direction direction
        ) {
            this(query, layers, derivation, minimumConfidence, maxDepth, limit, rootId,
                    direction, RelationScope.FLOW);
        }

        public Query {
            query = query == null ? "" : query;
            layers = layers == null ? Set.of() : Set.copyOf(layers);
            derivation = derivation == null ? "ALL" : derivation;
            rootId = rootId == null ? "" : rootId;
            direction = direction == null ? Direction.AUTO : direction;
            relationScope = relationScope == null ? RelationScope.FLOW : relationScope;
        }

        public static Query defaults() {
            return new Query("", Set.of(), "ALL", 0, DEFAULT_DEPTH, DEFAULT_LIMIT, "",
                    Direction.AUTO, RelationScope.FLOW);
        }

        public Query normalized() {
            Set<String> normalizedLayers = layers.stream()
                    .filter(java.util.Objects::nonNull)
                    .map(String::strip)
                    .filter(value -> !value.isEmpty())
                    .map(value -> value.toUpperCase(Locale.ROOT))
                    .collect(Collectors.toUnmodifiableSet());
            String normalizedDerivation = derivation.strip().toUpperCase(Locale.ROOT);
            if (!Set.of("ALL", "DECLARED", "STATIC", "INFERRED", "OBSERVED").contains(normalizedDerivation)) {
                normalizedDerivation = "ALL";
            }
            double normalizedConfidence = Double.isFinite(minimumConfidence)
                    ? Math.max(0, Math.min(1, minimumConfidence))
                    : 0;
            return new Query(
                    query.strip().substring(0, Math.min(query.strip().length(), 512)),
                    normalizedLayers,
                    normalizedDerivation,
                    normalizedConfidence,
                    Math.max(1, Math.min(12, maxDepth)),
                    Math.max(24, Math.min(MAX_LIMIT, limit)),
                    rootId.strip(),
                    direction,
                    relationScope
            );
        }
    }

    public record Projection(
            List<GraphNode> nodes,
            List<GraphEdge> edges,
            List<GraphNode> matches,
            int totalNodes,
            int totalEdges,
            int totalMatches,
            int maxDepth,
            boolean truncated,
            String reason
    ) {
    }

    private record Visit(String nodeId, int depth, Direction direction) {
    }

    private record Expansion(String nodeId, Direction direction) {
    }

    private record ScoredNode(GraphNode node, int score) {
    }
}
