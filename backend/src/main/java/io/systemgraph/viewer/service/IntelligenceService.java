package io.systemgraph.viewer.service;

import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalysisContext;
import io.systemgraph.viewer.config.IntelligenceProperties;
import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.GraphModels.ColumnInfo;
import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.GraphModels.FlowInfo;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.domain.GraphModels.TableInfo;
import io.systemgraph.viewer.domain.IntelligenceModels.ColumnLineage;
import io.systemgraph.viewer.domain.IntelligenceModels.CrossProjectConnection;
import io.systemgraph.viewer.domain.IntelligenceModels.FieldLineageReport;
import io.systemgraph.viewer.domain.IntelligenceModels.LandscapeProject;
import io.systemgraph.viewer.domain.IntelligenceModels.ReviewOwner;
import io.systemgraph.viewer.domain.IntelligenceModels.ReviewRoutingReport;
import io.systemgraph.viewer.domain.IntelligenceModels.ReviewRoutingRequest;
import io.systemgraph.viewer.domain.IntelligenceModels.ReviewTestCandidate;
import io.systemgraph.viewer.domain.IntelligenceModels.RuntimeDivergenceReport;
import io.systemgraph.viewer.domain.IntelligenceModels.RuntimeRelationInsight;
import io.systemgraph.viewer.domain.IntelligenceModels.SystemLandscape;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.repository.ProjectStore;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;

import static io.systemgraph.viewer.domain.GraphModels.Derivations.RUNTIME_TRACE;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.CALLS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.CALLS_API;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.CONTAINS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.DEPENDS_ON;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.EXECUTES;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.READS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.ROUTES_TO;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.WRITES;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.CLIENT_REQUEST;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.COLUMN;
import static io.systemgraph.viewer.domain.GraphModels.NodeTypes.ENDPOINT;

/**
 * Builds bounded review projections entirely from local projects, snapshots, and source files.
 * Every inferred result retains its basis so callers can distinguish exact evidence from fallback.
 */
@Service
public class IntelligenceService {
    private static final Set<String> RUNTIME_RELATION_TYPES = Set.of(
            ROUTES_TO, CALLS_API, CALLS, EXECUTES, READS, WRITES, DEPENDS_ON
    );
    private static final List<String> MESSAGE_CONTRACT_ATTRIBUTES = List.of(
            "topic", "channel", "queue", "subject"
    );
    private static final List<String> CODEOWNERS_LOCATIONS = List.of(
            ".github/CODEOWNERS", "CODEOWNERS", "docs/CODEOWNERS"
    );
    private static final Set<String> GENERIC_SYMBOLS = Set.of(
            "class", "interface", "record", "method", "service", "controller", "endpoint",
            "request", "response", "table", "column", "client", "main", "test", "tests",
            "com", "org", "net", "java", "kotlin", "src", "impl", "api", "app",
            "get", "post", "put", "delete", "patch"
    );
    private static final Set<String> GENERIC_PATH_SEGMENTS = Set.of(
            "src", "main", "test", "tests", "java", "kotlin", "resources", "com", "org", "net"
    );

    private final ProjectStore store;
    private final SensitiveColumnClassifier sensitiveColumns;
    private final SourcePathPolicy sourcePathPolicy;
    private final IntelligenceProperties properties;

    public IntelligenceService(
            ProjectStore store,
            SensitiveColumnClassifier sensitiveColumns,
            SourcePathPolicy sourcePathPolicy,
            IntelligenceProperties properties
    ) {
        this.store = store;
        this.sensitiveColumns = sensitiveColumns;
        this.sourcePathPolicy = sourcePathPolicy;
        this.properties = properties;
    }

    public RuntimeDivergenceReport runtimeDivergence(String projectId) {
        AnalysisSnapshot snapshot = snapshot(projectId);
        Map<String, GraphNode> nodes = snapshot.nodes().stream()
                .collect(Collectors.toMap(GraphNode::id, Function.identity(), (left, right) -> left));
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("observed_static", 0);
        counts.put("runtime_only", 0);
        counts.put("static_only", 0);

        List<RuntimeRelationInsight> all = new ArrayList<>();
        for (GraphEdge edge : snapshot.edges()) {
            if (!RUNTIME_RELATION_TYPES.contains(edge.type())) {
                continue;
            }
            boolean observed = booleanAttribute(edge.attributes(), "runtimeObserved")
                    || RUNTIME_TRACE.equalsIgnoreCase(edge.derivation());
            String status = RUNTIME_TRACE.equalsIgnoreCase(edge.derivation())
                    ? "runtime_only"
                    : observed ? "observed_static" : "static_only";
            counts.compute(status, (ignored, value) -> value == null ? 1 : value + 1);
            GraphNode source = nodes.get(edge.source());
            GraphNode target = nodes.get(edge.target());
            all.add(new RuntimeRelationInsight(
                    edge.id(),
                    edge.source(),
                    nodeLabel(source, edge.source()),
                    edge.target(),
                    nodeLabel(target, edge.target()),
                    edge.type(),
                    status,
                    longAttribute(edge.attributes(), "runtimeObservationCount"),
                    instantAttribute(edge.attributes(), "runtimeFirstSeen"),
                    instantAttribute(edge.attributes(), "runtimeLastSeen"),
                    intAttribute(edge.attributes(), "runtimeProducerCount"),
                    edge.confidence(),
                    limitEvidence(edge.evidence())
            ));
        }
        all.sort(Comparator
                .comparingInt((RuntimeRelationInsight insight) -> runtimePriority(insight.status()))
                .thenComparing(RuntimeRelationInsight::kind, Comparator.nullsLast(String::compareTo))
                .thenComparing(RuntimeRelationInsight::sourceLabel, Comparator.nullsLast(String::compareTo))
                .thenComparing(RuntimeRelationInsight::targetLabel, Comparator.nullsLast(String::compareTo)));
        List<RuntimeRelationInsight> returned = all.stream()
                .limit(properties.maxRuntimeRelations())
                .toList();
        boolean truncated = returned.size() < all.size();
        String coverage = "Latest snapshot relations are classified from static derivation and locally ingested runtime attributes. "
                + "A static-only relation means no matching runtime observation is present in this snapshot, not that the relation never executes."
                + (truncated ? " The response is truncated to " + properties.maxRuntimeRelations() + " relations." : "");
        return new RuntimeDivergenceReport(
                projectId,
                snapshot.id(),
                snapshot.generatedAt(),
                counts,
                all.size(),
                returned.size(),
                truncated,
                coverage,
                returned
        );
    }

    public SystemLandscape landscape() {
        List<Project> registered = store.findProjects();
        List<ProjectSnapshot> available = registered.stream()
                .map(project -> store.findSnapshot(project.id())
                        .filter(snapshot -> project.id().equals(snapshot.projectId()))
                        .map(snapshot -> new ProjectSnapshot(project, snapshot)))
                .flatMap(Optional::stream)
                .toList();
        Map<String, AnalysisSnapshot> snapshots = available.stream().collect(Collectors.toMap(
                item -> item.project().id(), ProjectSnapshot::snapshot
        ));
        List<LandscapeProject> projects = registered.stream()
                .map(project -> {
                    AnalysisSnapshot snapshot = snapshots.get(project.id());
                    return new LandscapeProject(
                            project.id(),
                            project.name(),
                            project.status(),
                            snapshot == null ? null : snapshot.id(),
                            snapshot == null ? null : snapshot.generatedAt(),
                            snapshot == null ? 0 : snapshot.nodes().size(),
                            snapshot == null ? 0 : snapshot.edges().size()
                    );
                })
                .toList();

        Map<String, CrossProjectConnection> inferred = new LinkedHashMap<>();
        inferHttpConnections(available, inferred);
        inferMessageConnections(available, inferred);
        List<CrossProjectConnection> all = inferred.values().stream()
                .sorted(Comparator
                        .comparingInt((CrossProjectConnection connection) -> "exact".equals(connection.status()) ? 0 : 1)
                        .thenComparing(CrossProjectConnection::protocol)
                        .thenComparing(CrossProjectConnection::contract)
                        .thenComparing(CrossProjectConnection::sourceProjectName)
                        .thenComparing(CrossProjectConnection::targetProjectName))
                .toList();
        int exact = (int) all.stream().filter(item -> "exact".equals(item.status())).count();
        int candidates = all.size() - exact;
        List<CrossProjectConnection> returned = all.stream()
                .limit(properties.maxLandscapeConnections())
                .toList();
        String coverage = "Analyzed " + available.size() + " of " + registered.size()
                + " registered project" + (registered.size() == 1 ? "" : "s") + ". ";
        String message = coverage + (all.isEmpty()
                ? "No cross-project HTTP or messaging contracts were found in the latest local snapshots."
                : "Inferred " + exact + " exact and " + candidates
                + " candidate cross-project connections from normalized local contracts."
                + (returned.size() < all.size()
                ? " Returned the first " + returned.size() + " of " + all.size() + " connections."
                : ""));
        return new SystemLandscape(projects, returned, exact, candidates, message);
    }

    public FieldLineageReport fieldLineage(String projectId) {
        AnalysisSnapshot snapshot = snapshot(projectId);
        Map<String, GraphNode> nodes = snapshot.nodes().stream()
                .collect(Collectors.toMap(GraphNode::id, Function.identity(), (left, right) -> left));
        Map<String, String> tableIds = TableIdentity.ids(snapshot.nodes(), snapshot.tables());
        Map<String, List<GraphEdge>> incoming = snapshot.edges().stream()
                .collect(Collectors.groupingBy(GraphEdge::target, LinkedHashMap::new, Collectors.toList()));
        Map<String, List<GraphEdge>> touching = new LinkedHashMap<>();
        for (GraphEdge edge : snapshot.edges()) {
            touching.computeIfAbsent(edge.source(), ignored -> new ArrayList<>()).add(edge);
            touching.computeIfAbsent(edge.target(), ignored -> new ArrayList<>()).add(edge);
        }
        Map<String, List<GraphNode>> columnNodes = indexColumnNodes(snapshot.nodes());

        int columnCount = snapshot.tables().stream().mapToInt(table -> table.columns().size()).sum();
        int sensitiveCount = 0;
        int exactCount = 0;
        List<ColumnLineage> result = new ArrayList<>();
        List<TableInfo> orderedTables = snapshot.tables().stream()
                .sorted(Comparator.comparing(table -> TableIdentity.key(table.schema(), table.name())))
                .toList();
        for (TableInfo table : orderedTables) {
            String tableId = TableIdentity.id(table, tableIds);
            List<ColumnInfo> orderedColumns = table.columns().stream()
                    .sorted(Comparator.comparing(
                            column -> column.ordinalPosition() == null ? Integer.MAX_VALUE : column.ordinalPosition()
                    ))
                    .toList();
            for (ColumnInfo column : orderedColumns) {
                boolean sensitive = sensitiveColumns.isSensitive(column);
                if (sensitive) sensitiveCount++;
                ExactColumnEvidence exact = exactColumnEvidence(
                        table, tableId, column, columnNodes, touching, nodes
                );
                if (exact.exact()) exactCount++;
                if (result.size() >= properties.maxLineageColumns()) {
                    continue;
                }
                Set<String> seeds = exact.seedNodeIds().isEmpty() ? Set.of(tableId) : exact.seedNodeIds();
                Traversal traversal = traverseUpstream(seeds, incoming, nodes);
                List<GraphNode> endpoints = traversal.nodeIds().stream()
                        .map(nodes::get)
                        .filter(Objects::nonNull)
                        .filter(node -> ENDPOINT.equals(node.type()) || CLIENT_REQUEST.equals(node.type()))
                        .sorted(Comparator.comparing(GraphNode::label, Comparator.nullsLast(String::compareTo)))
                        .toList();
                List<FlowInfo> flows = snapshot.flows().stream()
                        .filter(flow -> flow.steps().stream()
                                .anyMatch(step -> traversal.nodeIds().contains(step.nodeId())))
                        .sorted(Comparator.comparing(FlowInfo::name))
                        .toList();
                List<Evidence> evidence = mergeEvidence(exact.evidence(), traversal.evidence());
                result.add(new ColumnLineage(
                        tableId,
                        TableIdentity.key(table.schema(), table.name()),
                        column.name(),
                        column.dataType(),
                        sensitive,
                        exact.exact() ? "column-evidence" : "table-fallback",
                        endpoints.stream().map(GraphNode::id).toList(),
                        endpoints.stream().map(GraphNode::label).toList(),
                        flows.stream().map(FlowInfo::id).toList(),
                        flows.stream().map(FlowInfo::name).toList(),
                        traversal.operations().stream().sorted().toList(),
                        evidence
                ));
            }
        }
        boolean truncated = result.size() < columnCount;
        String limitation = "Column-level lineage is exact only when a column node or column-specific edge evidence is present. "
                + "Other columns inherit the table's bounded upstream path and are marked table-fallback; this does not prove that every upstream operation reads that field."
                + " Each upstream walk is bounded to depth " + properties.maxLineageDepth()
                + " and " + properties.maxLineageTraversalNodes() + " graph nodes."
                + (truncated ? " The projection is limited to " + properties.maxLineageColumns()
                + " of " + columnCount + " columns." : "");
        return new FieldLineageReport(
                projectId,
                snapshot.id(),
                snapshot.tables().size(),
                columnCount,
                sensitiveCount,
                exactCount,
                limitation,
                result
        );
    }

    public ReviewRoutingReport reviewRouting(String projectId, ReviewRoutingRequest request) {
        Project project = project(projectId);
        AnalysisSnapshot snapshot = ownedSnapshot(projectId);
        List<String> requested = request == null ? List.of() : request.nodeIds();
        if (requested.size() > properties.maxReviewNodes()) {
            throw new IllegalArgumentException("Review routing accepts at most "
                    + properties.maxReviewNodes() + " unique node IDs.");
        }
        Map<String, GraphNode> nodes = snapshot.nodes().stream()
                .collect(Collectors.toMap(GraphNode::id, Function.identity(), (left, right) -> left));
        List<String> unknown = requested.stream().filter(id -> !nodes.containsKey(id)).toList();
        List<GraphNode> selected = requested.stream().map(nodes::get).filter(Objects::nonNull).toList();
        Path root = sourcePathPolicy.validateRoot(project.sourcePath());
        SourceAnalysisContext context = sourcePathPolicy.createContext(root);

        Set<String> evidencePaths = reviewEvidencePaths(root, selected, snapshot.edges());
        List<CodeOwnerRule> rules = loadCodeOwnerRules(root);
        Map<String, LinkedHashSet<String>> ownerPaths = new LinkedHashMap<>();
        List<String> unmatched = new ArrayList<>();
        for (String evidencePath : evidencePaths) {
            CodeOwnerRule match = null;
            for (CodeOwnerRule rule : rules) {
                if (rule.pattern().matcher(evidencePath).matches()) {
                    match = rule;
                }
            }
            if (match == null) {
                unmatched.add(evidencePath);
                continue;
            }
            for (String owner : match.owners()) {
                ownerPaths.computeIfAbsent(owner, ignored -> new LinkedHashSet<>()).add(evidencePath);
            }
        }
        List<ReviewOwner> owners = ownerPaths.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(String.CASE_INSENSITIVE_ORDER))
                .map(entry -> new ReviewOwner(entry.getKey(), List.copyOf(entry.getValue())))
                .toList();
        List<ReviewTestCandidate> tests = recommendTests(root, context, selected, evidencePaths);
        String message = routingMessage(selected.size(), unknown.size(), evidencePaths.size(), rules, owners, tests);
        return new ReviewRoutingReport(
                projectId,
                requested,
                owners,
                tests,
                unmatched.stream().sorted().toList(),
                unknown,
                message
        );
    }

    private void inferHttpConnections(
            List<ProjectSnapshot> projects,
            Map<String, CrossProjectConnection> connections
    ) {
        List<NodeRef> clients = nodeRefs(projects, node -> CLIENT_REQUEST.equals(node.type()));
        List<NodeRef> endpoints = nodeRefs(projects, node -> ENDPOINT.equals(node.type()));
        for (NodeRef source : clients) {
            HttpContract sourceContract = httpContract(source.node());
            if (sourceContract == null) continue;
            List<HttpTarget> viableTargets = endpoints.stream()
                    .filter(target -> !source.project().id().equals(target.project().id()))
                    .map(target -> new HttpTarget(target, httpContract(target.node())))
                    .filter(target -> target.contract() != null)
                    .filter(target -> sourceContract.path().equals(target.contract().path()))
                    .filter(target -> httpMethodsCompatible(sourceContract.method(), target.contract().method()))
                    .toList();
            for (HttpTarget viable : viableTargets) {
                NodeRef target = viable.target();
                HttpContract targetContract = viable.contract();
                boolean exact = viableTargets.size() == 1
                        && !"ANY".equals(sourceContract.method())
                        && !"ANY".equals(targetContract.method())
                        && sourceContract.method().equals(targetContract.method());
                String status = exact ? "exact" : "candidate";
                String contract = (exact ? sourceContract.method() : sourceContract.method()
                        + "→" + targetContract.method()) + " " + sourceContract.path();
                CrossProjectConnection connection = connection(
                        "http", contract, source, target, status, exact ? 1.0 : 0.68
                );
                connections.putIfAbsent(connection.id(), connection);
            }
        }
    }

    private void inferMessageConnections(
            List<ProjectSnapshot> projects,
            Map<String, CrossProjectConnection> connections
    ) {
        List<MessageRef> messages = new ArrayList<>();
        for (ProjectSnapshot project : projects) {
            for (GraphNode node : project.snapshot().nodes()) {
                MessageContract contract = messageContract(node);
                if (contract != null) {
                    messages.add(new MessageRef(project.project(), node, contract));
                }
            }
        }
        for (MessageRef source : messages) {
            if (source.contract().role() == MessageRole.CONSUMER) continue;
            for (MessageRef target : messages) {
                if (source.project().id().equals(target.project().id())
                        || source.node().id().equals(target.node().id())
                        || target.contract().role() == MessageRole.PRODUCER
                        || !source.contract().key().equals(target.contract().key())) {
                    continue;
                }
                if (source.contract().role() == MessageRole.UNKNOWN
                        && target.contract().role() == MessageRole.UNKNOWN
                        && messageIdentity(source).compareTo(messageIdentity(target)) >= 0) {
                    continue;
                }
                boolean exact = source.contract().role() == MessageRole.PRODUCER
                        && target.contract().role() == MessageRole.CONSUMER;
                String status = exact ? "exact" : "candidate";
                NodeRef sourceRef = new NodeRef(source.project(), source.node());
                NodeRef targetRef = new NodeRef(target.project(), target.node());
                CrossProjectConnection connection = connection(
                        "message",
                        source.contract().attribute() + ":" + source.contract().value(),
                        sourceRef,
                        targetRef,
                        status,
                        exact ? 0.98 : 0.68
                );
                connections.putIfAbsent(connection.id(), connection);
            }
        }
    }

    private CrossProjectConnection connection(
            String protocol,
            String contract,
            NodeRef source,
            NodeRef target,
            String status,
            double confidence
    ) {
        String id = "connection:" + sha256(String.join("\u001f",
                protocol, contract, source.project().id(), source.node().id(),
                target.project().id(), target.node().id()));
        return new CrossProjectConnection(
                id,
                protocol,
                contract,
                source.project().id(),
                source.project().name(),
                source.node().id(),
                nodeLabel(source.node(), source.node().id()),
                target.project().id(),
                target.project().name(),
                target.node().id(),
                nodeLabel(target.node(), target.node().id()),
                status,
                confidence,
                mergeEvidence(source.node().evidence(), target.node().evidence())
        );
    }

    private List<NodeRef> nodeRefs(
            List<ProjectSnapshot> projects,
            java.util.function.Predicate<GraphNode> predicate
    ) {
        List<NodeRef> result = new ArrayList<>();
        for (ProjectSnapshot item : projects) {
            item.snapshot().nodes().stream()
                    .filter(predicate)
                    .map(node -> new NodeRef(item.project(), node))
                    .forEach(result::add);
        }
        return result;
    }

    private HttpContract httpContract(GraphNode node) {
        String path = stringAttribute(node.attributes(), "path");
        if (path == null || path.isBlank()) return null;
        String method = stringAttribute(node.attributes(), "httpMethod");
        return new HttpContract(normalizeMethod(method), normalizeHttpPath(path));
    }

    private String normalizeMethod(String value) {
        if (value == null || value.isBlank()) return "ANY";
        String normalized = value.strip().toUpperCase(Locale.ROOT);
        return "*".equals(normalized) ? "ANY" : normalized;
    }

    private boolean httpMethodsCompatible(String left, String right) {
        return "ANY".equals(left) || "ANY".equals(right) || left.equals(right);
    }

    private String normalizeHttpPath(String raw) {
        String path = raw.strip();
        int scheme = path.indexOf("://");
        if (scheme >= 0) {
            int slash = path.indexOf('/', scheme + 3);
            path = slash < 0 ? "/" : path.substring(slash);
        }
        int query = path.indexOf('?');
        if (query >= 0) path = path.substring(0, query);
        int fragment = path.indexOf('#');
        if (fragment >= 0) path = path.substring(0, fragment);
        path = path.replace('\\', '/').replaceAll("/+", "/");
        if (!path.startsWith("/")) path = "/" + path;
        path = path.replaceAll("\\$\\{[^/{}]+}", "{}")
                .replaceAll("\\{[^/{}]+}", "{}")
                .replaceAll("(?<=/):[A-Za-z_][A-Za-z0-9_]*(?=/|$)", "{}");
        if (path.length() > 1 && path.endsWith("/")) path = path.substring(0, path.length() - 1);
        return path;
    }

    private MessageContract messageContract(GraphNode node) {
        for (String attribute : MESSAGE_CONTRACT_ATTRIBUTES) {
            String value = stringAttribute(node.attributes(), attribute);
            if (value == null || value.isBlank()) continue;
            String normalized = value.strip().toLowerCase(Locale.ROOT);
            return new MessageContract(attribute, value.strip(), attribute + "\u001f" + normalized,
                    messageRole(node));
        }
        return null;
    }

    private MessageRole messageRole(GraphNode node) {
        String text = String.join(" ",
                node.type() == null ? "" : node.type(),
                node.label() == null ? "" : node.label(),
                attributesText(node.attributes(), "role", "messagingRole", "direction", "ownerType")
        ).toLowerCase(Locale.ROOT);
        boolean producerFlag = booleanAttribute(node.attributes(), "producer");
        boolean consumerFlag = booleanAttribute(node.attributes(), "consumer");
        if (producerFlag || containsAny(text, "producer", "publisher", "outbound", "send")) {
            return MessageRole.PRODUCER;
        }
        if (consumerFlag || containsAny(text, "consumer", "subscriber", "listener", "inbound", "receive")) {
            return MessageRole.CONSUMER;
        }
        return MessageRole.UNKNOWN;
    }

    private ExactColumnEvidence exactColumnEvidence(
            TableInfo table,
            String tableId,
            ColumnInfo column,
            Map<String, List<GraphNode>> columnNodes,
            Map<String, List<GraphEdge>> touching,
            Map<String, GraphNode> nodes
    ) {
        String tableKey = TableIdentity.key(table.schema(), table.name());
        String columnKey = normalizeIdentifier(column.name());
        LinkedHashSet<GraphNode> matchedNodes = new LinkedHashSet<>();
        matchedNodes.addAll(columnNodes.getOrDefault(tableId + "\u001f" + columnKey, List.of()));
        matchedNodes.addAll(columnNodes.getOrDefault(tableKey + "\u001f" + columnKey, List.of()));
        matchedNodes.addAll(columnNodes.getOrDefault(normalizeIdentifier(table.name())
                + "\u001f" + columnKey, List.of()));
        LinkedHashSet<String> seeds = new LinkedHashSet<>();
        List<Evidence> evidence = matchedNodes.stream()
                .flatMap(node -> node.evidence().stream())
                .collect(Collectors.toCollection(ArrayList::new));
        for (GraphNode columnNode : matchedNodes) {
            List<GraphEdge> columnEdges = touching.getOrDefault(columnNode.id(), List.of()).stream()
                    .filter(edge -> !CONTAINS.equals(edge.type()))
                    .toList();
            if (!columnEdges.isEmpty()) {
                seeds.add(columnNode.id());
                columnEdges.forEach(edge -> evidence.addAll(edge.evidence()));
            }
        }
        Pattern token = Pattern.compile("(?i)(?<![A-Za-z0-9_])"
                + Pattern.quote(column.name()) + "(?![A-Za-z0-9_])");
        for (GraphEdge edge : touching.getOrDefault(tableId, List.of())) {
            if (!Set.of(READS, WRITES).contains(edge.type())) continue;
            List<Evidence> matching = edge.evidence().stream()
                    .filter(item -> item.excerpt() != null && token.matcher(item.excerpt()).find())
                    .toList();
            if (matching.isEmpty()) continue;
            String upstream = tableId.equals(edge.target()) ? edge.source() : edge.target();
            if (nodes.containsKey(upstream)) seeds.add(upstream);
            evidence.addAll(matching);
        }
        return new ExactColumnEvidence(!seeds.isEmpty(), Set.copyOf(seeds), limitEvidence(evidence));
    }

    private String messageIdentity(MessageRef value) {
        return value.project().id() + "\u001f" + value.node().id();
    }

    private Map<String, List<GraphNode>> indexColumnNodes(List<GraphNode> nodes) {
        Map<String, List<GraphNode>> result = new LinkedHashMap<>();
        for (GraphNode node : nodes) {
            if (!COLUMN.equals(node.type())) continue;
            String column = firstAttribute(node, "columnName", "column", "name");
            if (column == null || column.isBlank()) column = node.label();
            if (column == null || column.isBlank()) continue;
            String table = firstAttribute(node, "tableId", "tableName", "table", "parentTableId");
            String qualified = node.qualifiedName();
            if ((table == null || table.isBlank()) && qualified != null) {
                int separator = qualified.lastIndexOf('.');
                if (separator > 0) table = qualified.substring(0, separator);
            }
            if (table == null || table.isBlank()) continue;
            String key = normalizeIdentifier(table) + "\u001f" + normalizeIdentifier(column);
            result.computeIfAbsent(key, ignored -> new ArrayList<>()).add(node);
        }
        return result;
    }

    private Traversal traverseUpstream(
            Set<String> seeds,
            Map<String, List<GraphEdge>> incoming,
            Map<String, GraphNode> nodes
    ) {
        Queue<NodeDepth> queue = new ArrayDeque<>();
        seeds.forEach(seed -> queue.add(new NodeDepth(seed, 0)));
        Set<String> visited = new LinkedHashSet<>();
        Set<String> operations = new LinkedHashSet<>();
        List<Evidence> evidence = new ArrayList<>();
        while (!queue.isEmpty() && visited.size() < properties.maxLineageTraversalNodes()) {
            NodeDepth current = queue.remove();
            if (!visited.add(current.nodeId()) || current.depth() >= properties.maxLineageDepth()) {
                continue;
            }
            GraphNode node = nodes.get(current.nodeId());
            if (node != null) evidence.addAll(node.evidence());
            for (GraphEdge edge : incoming.getOrDefault(current.nodeId(), List.of())) {
                if (Set.of(READS, WRITES, EXECUTES).contains(edge.type())) operations.add(edge.type());
                evidence.addAll(edge.evidence());
                if (visited.size() + queue.size() < properties.maxLineageTraversalNodes()) {
                    queue.add(new NodeDepth(edge.source(), current.depth() + 1));
                }
            }
        }
        return new Traversal(Set.copyOf(visited), Set.copyOf(operations), limitEvidence(evidence));
    }

    private Set<String> reviewEvidencePaths(
            Path root,
            List<GraphNode> selected,
            List<GraphEdge> edges
    ) {
        Set<String> selectedIds = selected.stream().map(GraphNode::id).collect(Collectors.toSet());
        LinkedHashSet<String> paths = selected.stream()
                .flatMap(node -> node.evidence().stream())
                .map(Evidence::relativePath)
                .map(this::normalizeRelativePath)
                .filter(path -> !path.isBlank())
                .collect(Collectors.toCollection(LinkedHashSet::new));
        edges.stream()
                .filter(edge -> selectedIds.contains(edge.source()) || selectedIds.contains(edge.target()))
                .flatMap(edge -> edge.evidence().stream())
                .map(Evidence::relativePath)
                .map(this::normalizeRelativePath)
                .filter(path -> !path.isBlank())
                .forEach(paths::add);
        return paths.stream()
                .filter(path -> isAllowedEvidenceFile(root, path))
                .limit(properties.maxReviewTestFiles())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private boolean isAllowedEvidenceFile(Path root, String relativePath) {
        try {
            Path resolved = sourcePathPolicy.resolveFile(root, relativePath);
            return sourcePathPolicy.isWorkspaceEntryVisible(root, resolved);
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private List<CodeOwnerRule> loadCodeOwnerRules(Path root) {
        for (String relative : CODEOWNERS_LOCATIONS) {
            Path candidate = root.resolve(relative).normalize();
            if (!candidate.startsWith(root)
                    || !Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS)
                    || Files.isSymbolicLink(candidate)) {
                continue;
            }
            try {
                List<CodeOwnerRule> rules = new ArrayList<>();
                Path allowed = sourcePathPolicy.resolveFile(root, relative);
                String content = readBounded(allowed, properties.maxReviewFileBytes());
                int lineNumber = 0;
                for (String rawLine : content.lines().toList()) {
                    lineNumber++;
                    String line = rawLine.strip();
                    if (line.isBlank() || line.startsWith("#")) continue;
                    String[] fields = line.split("\\s+");
                    if (fields.length < 2 || fields[0].startsWith("!")) continue;
                    List<String> owners = java.util.Arrays.stream(fields).skip(1)
                            .filter(owner -> !owner.isBlank())
                            .distinct()
                            .toList();
                    if (owners.isEmpty()) continue;
                    try {
                        rules.add(new CodeOwnerRule(
                                fields[0], codeownersPattern(fields[0]), owners, relative, lineNumber
                        ));
                    } catch (PatternSyntaxException ignored) {
                        // A malformed optional rule cannot make local review routing unavailable.
                    }
                }
                return List.copyOf(rules);
            } catch (IllegalArgumentException | IOException ignored) {
                // An unreadable CODEOWNERS location is omitted and disclosed through the message.
            }
        }
        return List.of();
    }

    private Pattern codeownersPattern(String rawPattern) {
        String glob = rawPattern.strip().replace('\\', '/');
        boolean anchored = glob.startsWith("/");
        if (anchored) glob = glob.substring(1);
        boolean directory = glob.endsWith("/");
        if (directory) glob = glob + "**";
        StringBuilder regex = new StringBuilder("^");
        if (!anchored && !glob.contains("/")) regex.append("(?:.*/)?");
        for (int index = 0; index < glob.length(); index++) {
            char current = glob.charAt(index);
            if (current == '*') {
                boolean doubleStar = index + 1 < glob.length() && glob.charAt(index + 1) == '*';
                if (doubleStar) {
                    index++;
                    if (index + 1 < glob.length() && glob.charAt(index + 1) == '/') {
                        index++;
                        regex.append("(?:.*/)?");
                    } else {
                        regex.append(".*");
                    }
                } else {
                    regex.append("[^/]*");
                }
            } else if (current == '?') {
                regex.append("[^/]");
            } else {
                if (".[]{}()+-^$|".indexOf(current) >= 0) regex.append('\\');
                regex.append(current);
            }
        }
        return Pattern.compile(regex.append('$').toString());
    }

    private List<ReviewTestCandidate> recommendTests(
            Path root,
            SourceAnalysisContext context,
            List<GraphNode> selected,
            Set<String> evidencePaths
    ) {
        Set<String> symbols = reviewSymbols(selected);
        if (symbols.isEmpty()) return List.of();
        List<Path> testFiles = context.files().stream()
                .filter(sourcePathPolicy::isCodeFile)
                .filter(path -> sourcePathPolicy.isAutomaticAssistantContextAllowed(root, path))
                .filter(path -> isTestPath(normalizeRelativePath(root.relativize(path).toString())))
                .limit(properties.maxReviewTestFiles())
                .toList();
        List<ReviewTestCandidate> result = new ArrayList<>();
        for (Path file : testFiles) {
            String relative = normalizeRelativePath(root.relativize(file).toString());
            String source;
            try {
                source = readBounded(file, Math.min(
                        properties.maxReviewFileBytes(), sourcePathPolicy.maxReadableFileBytes()
                ));
            } catch (IOException ignored) {
                continue;
            }
            String lowerSource = source.toLowerCase(Locale.ROOT);
            List<String> matches = symbols.stream()
                    .filter(symbol -> symbol.length() >= 3)
                    .filter(symbol -> lowerSource.contains(symbol.toLowerCase(Locale.ROOT)))
                    .sorted(Comparator.comparingInt(String::length).reversed().thenComparing(String::compareTo))
                    .toList();
            int proximity = pathProximity(relative, evidencePaths);
            if (matches.isEmpty() && proximity == 0) continue;
            int score = Math.min(100, matches.stream().mapToInt(symbol -> Math.min(15, 4 + symbol.length())).sum()
                    + proximity);
            String reason = matches.isEmpty()
                    ? "The test is located near selected source evidence."
                    : "Matched " + matches.size() + " selected graph symbol"
                    + (matches.size() == 1 ? "" : "s")
                    + (proximity > 0 ? " and nearby source evidence." : ".");
            result.add(new ReviewTestCandidate(relative, score, matches, reason));
        }
        return result.stream()
                .sorted(Comparator.comparingInt(ReviewTestCandidate::score).reversed()
                        .thenComparing(ReviewTestCandidate::path))
                .limit(properties.maxReviewTestCandidates())
                .toList();
    }

    private Set<String> reviewSymbols(List<GraphNode> nodes) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        for (GraphNode node : nodes) {
            addSymbols(result, node.label());
            addQualifiedSymbols(result, node.qualifiedName());
            for (String attribute : List.of("methodName", "functionName", "ownerFqcn", "signature")) {
                addSymbols(result, stringAttribute(node.attributes(), attribute));
            }
        }
        return result.stream()
                .filter(symbol -> symbol.length() >= 3)
                .filter(symbol -> !GENERIC_SYMBOLS.contains(symbol.toLowerCase(Locale.ROOT)))
                .limit(256)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private void addSymbols(Set<String> target, String value) {
        if (value == null || value.isBlank()) return;
        for (String token : value.split("[^A-Za-z0-9_$]+")) {
            String symbol = token.replace("$", "").strip();
            if (symbol.length() >= 3 && !Character.isDigit(symbol.charAt(0))) target.add(symbol);
        }
    }

    private void addQualifiedSymbols(Set<String> target, String value) {
        if (value == null || value.isBlank()) return;
        int methodSeparator = value.indexOf('#');
        String owner = methodSeparator < 0 ? value : value.substring(0, methodSeparator);
        int ownerSeparator = Math.max(owner.lastIndexOf('.'), owner.lastIndexOf('$'));
        addSymbols(target, ownerSeparator < 0 ? owner : owner.substring(ownerSeparator + 1));
        if (methodSeparator >= 0 && methodSeparator + 1 < value.length()) {
            addSymbols(target, value.substring(methodSeparator + 1));
        }
    }

    private int pathProximity(String testPath, Set<String> sourcePaths) {
        int best = 0;
        List<String> testParts = List.of(testPath.toLowerCase(Locale.ROOT).split("/"));
        String testName = fileStem(testPath);
        for (String sourcePath : sourcePaths) {
            String sourceName = fileStem(sourcePath);
            if (!sourceName.isBlank() && testName.contains(sourceName)) best = Math.max(best, 30);
            List<String> sourceParts = List.of(sourcePath.toLowerCase(Locale.ROOT).split("/"));
            long shared = sourceParts.stream()
                    .filter(part -> part.length() >= 3)
                    .filter(part -> !GENERIC_PATH_SEGMENTS.contains(part))
                    .filter(testParts::contains)
                    .count();
            best = Math.max(best, (int) Math.min(20, shared * 4));
        }
        return best;
    }

    private String routingMessage(
            int selected,
            int unknown,
            int evidencePaths,
            List<CodeOwnerRule> rules,
            List<ReviewOwner> owners,
            List<ReviewTestCandidate> tests
    ) {
        if (selected == 0) {
            return unknown == 0
                    ? "Select analyzed graph nodes to calculate local owners and test candidates."
                    : "None of the requested node IDs exist in the latest snapshot.";
        }
        String ownerSummary = rules.isEmpty()
                ? "No readable standard CODEOWNERS file was found."
                : owners.isEmpty()
                ? "CODEOWNERS was read, but no rule matched the selected evidence paths."
                : "Matched " + owners.size() + " owner" + (owners.size() == 1 ? "" : "s") + ".";
        return "Routed " + selected + " selected node" + (selected == 1 ? "" : "s")
                + " across " + evidencePaths + " local evidence path" + (evidencePaths == 1 ? "" : "s")
                + ". " + ownerSummary + " Recommended " + tests.size() + " local test candidate"
                + (tests.size() == 1 ? "." : "s.")
                + (unknown > 0 ? " " + unknown + " requested node ID(s) were unknown." : "");
    }

    private boolean isTestPath(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        String filename = lower.substring(lower.lastIndexOf('/') + 1);
        int extension = filename.lastIndexOf('.');
        String stem = extension < 0 ? filename : filename.substring(0, extension);
        return lower.contains("/test/")
                || lower.startsWith("test/")
                || lower.contains("/tests/")
                || lower.startsWith("tests/")
                || lower.contains("/__tests__/")
                || stem.endsWith("test")
                || stem.endsWith("tests")
                || stem.endsWith("spec");
    }

    private String readBounded(Path file, long configuredMaximum) throws IOException {
        long maximum = Math.max(1, configuredMaximum);
        int readLimit = (int) Math.min(Integer.MAX_VALUE - 8L, maximum);
        try (InputStream input = Files.newInputStream(file)) {
            return new String(input.readNBytes(readLimit), StandardCharsets.UTF_8);
        }
    }

    private AnalysisSnapshot snapshot(String projectId) {
        project(projectId);
        return ownedSnapshot(projectId);
    }

    private Project project(String projectId) {
        return store.findProject(projectId)
                .orElseThrow(() -> new IllegalArgumentException("Project not found."));
    }

    private AnalysisSnapshot ownedSnapshot(String projectId) {
        AnalysisSnapshot snapshot = store.findSnapshot(projectId)
                .orElseThrow(() -> new IllegalStateException("Analysis snapshot is not ready."));
        if (!projectId.equals(snapshot.projectId())) {
            throw new IllegalStateException("Analysis snapshot does not belong to project " + projectId + ".");
        }
        return snapshot;
    }

    private List<Evidence> mergeEvidence(List<Evidence> first, List<Evidence> second) {
        List<Evidence> result = new ArrayList<>();
        if (first != null) result.addAll(first);
        if (second != null) result.addAll(second);
        return limitEvidence(result);
    }

    private List<Evidence> limitEvidence(List<Evidence> evidence) {
        if (evidence == null) return List.of();
        return evidence.stream()
                .filter(Objects::nonNull)
                .distinct()
                .limit(properties.maxEvidencePerResult())
                .toList();
    }

    private String nodeLabel(GraphNode node, String fallback) {
        if (node == null || node.label() == null || node.label().isBlank()) return fallback;
        return node.label();
    }

    private String firstAttribute(GraphNode node, String... names) {
        for (String name : names) {
            String value = stringAttribute(node.attributes(), name);
            if (value != null && !value.isBlank()) return value;
        }
        return null;
    }

    private String attributesText(Map<String, Object> attributes, String... names) {
        List<String> values = new ArrayList<>();
        for (String name : names) {
            String value = stringAttribute(attributes, name);
            if (value != null) values.add(value);
        }
        return String.join(" ", values);
    }

    private String stringAttribute(Map<String, Object> attributes, String name) {
        Object value = attributes.get(name);
        if (value == null) return null;
        String text = String.valueOf(value).strip();
        return text.isBlank() || "null".equalsIgnoreCase(text) ? null : text;
    }

    private boolean booleanAttribute(Map<String, Object> attributes, String name) {
        Object value = attributes.get(name);
        if (value instanceof Boolean bool) return bool;
        return value != null && Boolean.parseBoolean(String.valueOf(value));
    }

    private long longAttribute(Map<String, Object> attributes, String name) {
        Object value = attributes.get(name);
        if (value instanceof Number number) return Math.max(0, number.longValue());
        try {
            return value == null ? 0 : Math.max(0, Long.parseLong(String.valueOf(value)));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private int intAttribute(Map<String, Object> attributes, String name) {
        return (int) Math.min(Integer.MAX_VALUE, longAttribute(attributes, name));
    }

    private Instant instantAttribute(Map<String, Object> attributes, String name) {
        String value = stringAttribute(attributes, name);
        if (value == null) return null;
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    private int runtimePriority(String status) {
        return switch (status) {
            case "runtime_only" -> 0;
            case "static_only" -> 1;
            default -> 2;
        };
    }

    private boolean containsAny(String value, String... candidates) {
        for (String candidate : candidates) {
            if (value.contains(candidate)) return true;
        }
        return false;
    }

    private String normalizeIdentifier(String value) {
        return value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
    }

    private String normalizeRelativePath(String value) {
        if (value == null) return "";
        String normalized = value.strip().replace('\\', '/').replaceAll("^\\./+", "");
        return normalized.startsWith("/") ? normalized.substring(1) : normalized;
    }

    private String fileStem(String path) {
        String normalized = normalizeRelativePath(path).toLowerCase(Locale.ROOT);
        String filename = normalized.substring(normalized.lastIndexOf('/') + 1);
        int extension = filename.lastIndexOf('.');
        String stem = extension < 0 ? filename : filename.substring(0, extension);
        return stem.replaceAll("(tests?|spec)$", "");
    }

    private String sha256(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder encoded = new StringBuilder(hash.length * 2);
            for (byte item : hash) encoded.append(String.format("%02x", item));
            return encoded.substring(0, 24);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
    }

    private record ProjectSnapshot(Project project, AnalysisSnapshot snapshot) {
    }

    private record NodeRef(Project project, GraphNode node) {
    }

    private record HttpContract(String method, String path) {
    }

    private record HttpTarget(NodeRef target, HttpContract contract) {
    }

    private enum MessageRole { PRODUCER, CONSUMER, UNKNOWN }

    private record MessageContract(
            String attribute,
            String value,
            String key,
            MessageRole role
    ) {
    }

    private record MessageRef(Project project, GraphNode node, MessageContract contract) {
    }

    private record ExactColumnEvidence(
            boolean exact,
            Set<String> seedNodeIds,
            List<Evidence> evidence
    ) {
    }

    private record NodeDepth(String nodeId, int depth) {
    }

    private record Traversal(
            Set<String> nodeIds,
            Set<String> operations,
            List<Evidence> evidence
    ) {
    }

    private record CodeOwnerRule(
            String rawPattern,
            Pattern pattern,
            List<String> owners,
            String source,
            int line
    ) {
    }
}
