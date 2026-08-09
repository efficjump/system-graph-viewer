package io.systemgraph.viewer.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.systemgraph.viewer.config.ChangeReviewProperties;
import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.GraphModels.FlowInfo;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.domain.GraphModels.TableInfo;
import io.systemgraph.viewer.domain.ProjectModels.AnalysisRun;
import io.systemgraph.viewer.domain.SnapshotDiffModels.ChangeCounts;
import io.systemgraph.viewer.domain.SnapshotDiffModels.ChangeType;
import io.systemgraph.viewer.domain.SnapshotDiffModels.DiffSummary;
import io.systemgraph.viewer.domain.SnapshotDiffModels.EntityType;
import io.systemgraph.viewer.domain.SnapshotDiffModels.SnapshotChange;
import io.systemgraph.viewer.domain.SnapshotDiffModels.SnapshotDiffResponse;
import io.systemgraph.viewer.domain.SnapshotDiffModels.SnapshotRef;
import io.systemgraph.viewer.repository.ProjectStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class SnapshotDiffService {
    private final ProjectStore store;
    private final ObjectMapper mapper;
    private final ChangeReviewProperties properties;
    private final RelationReviewService relationReviewService;

    public SnapshotDiffService(ProjectStore store, ObjectMapper mapper) {
        this(store, mapper, ChangeReviewProperties.defaults(), null);
    }

    public SnapshotDiffService(
            ProjectStore store,
            ObjectMapper mapper,
            RelationReviewService relationReviewService
    ) {
        this(store, mapper, ChangeReviewProperties.defaults(), relationReviewService);
    }

    @Autowired
    public SnapshotDiffService(
            ProjectStore store,
            ObjectMapper mapper,
            ChangeReviewProperties properties,
            RelationReviewService relationReviewService
    ) {
        this.store = store;
        this.mapper = mapper;
        this.properties = properties;
        this.relationReviewService = relationReviewService;
    }

    public SnapshotDiffResponse compare(
            String projectId,
            String baseSnapshotId,
            String targetSnapshotId
    ) {
        String requestedProjectId = required(projectId, "projectId");
        store.findProject(requestedProjectId)
                .orElseThrow(() -> new IllegalArgumentException("Project not found."));
        AnalysisSnapshot latest = store.findSnapshot(requestedProjectId)
                .filter(snapshot -> requestedProjectId.equals(snapshot.projectId()))
                .orElse(null);
        LinkedHashMap<String, AnalysisSnapshot> availableById = retainedSnapshots(
                requestedProjectId,
                latest
        );

        AnalysisSnapshot requestedBase = resolveRequested(
                requestedProjectId,
                optionalId(baseSnapshotId),
                latest
        );
        AnalysisSnapshot requestedTarget = resolveRequested(
                requestedProjectId,
                optionalId(targetSnapshotId),
                latest
        );
        if (requestedBase != null) {
            availableById.putIfAbsent(requestedBase.id(), requestedBase);
        }
        if (requestedTarget != null) {
            availableById.putIfAbsent(requestedTarget.id(), requestedTarget);
        }

        List<AnalysisSnapshot> available = availableById.values().stream()
                .sorted(snapshotOrder())
                .toList();
        AnalysisSnapshot target = requestedTarget != null
                ? requestedTarget
                : latest != null ? latest : available.stream().findFirst().orElse(null);
        AnalysisSnapshot base = requestedBase != null
                ? requestedBase
                : previousSnapshot(target, available).orElse(null);
        List<SnapshotRef> availableRefs = available.stream().map(this::snapshotRef).toList();

        if (target == null) {
            return unavailable(
                    requestedProjectId,
                    "No retained analysis snapshots are available for this project.",
                    null,
                    null,
                    availableRefs
            );
        }
        if (base == null) {
            return unavailable(
                    requestedProjectId,
                    "At least two retained analysis snapshots are required for a comparison.",
                    null,
                    snapshotRef(target),
                    availableRefs
            );
        }
        if (base.id().equals(target.id())) {
            return unavailable(
                    requestedProjectId,
                    "Base and target snapshots must be different.",
                    snapshotRef(base),
                    snapshotRef(target),
                    availableRefs
            );
        }

        AnalysisSnapshot effectiveBase = effectiveSnapshot(base);
        AnalysisSnapshot effectiveTarget = effectiveSnapshot(target);
        GraphContext graph = GraphContext.combine(
                effectiveBase,
                effectiveTarget,
                properties.maxAffectedNodes(),
                properties.maxAffectedDepth()
        );
        List<SnapshotChange> changes = compareEntities(
                effectiveBase,
                effectiveTarget,
                graph
        );
        return new SnapshotDiffResponse(
                requestedProjectId,
                true,
                "Compared retained snapshots " + base.id() + " and " + target.id() + ".",
                snapshotRef(base),
                snapshotRef(target),
                availableRefs,
                summarize(changes),
                changes
        );
    }

    private AnalysisSnapshot effectiveSnapshot(AnalysisSnapshot snapshot) {
        return relationReviewService == null
                ? snapshot
                : relationReviewService.applyVisibility(snapshot);
    }

    private LinkedHashMap<String, AnalysisSnapshot> retainedSnapshots(
            String projectId,
            AnalysisSnapshot latest
    ) {
        LinkedHashMap<String, AnalysisSnapshot> result = new LinkedHashMap<>();
        if (latest != null) {
            result.put(latest.id(), latest);
        }
        for (AnalysisRun run : store.findRunsForProject(projectId)) {
            String snapshotId = optionalId(run.snapshotId());
            if (snapshotId == null || result.containsKey(snapshotId)) {
                continue;
            }
            store.findSnapshotById(snapshotId)
                    .filter(snapshot -> projectId.equals(snapshot.projectId()))
                    .ifPresent(snapshot -> result.put(snapshot.id(), snapshot));
        }
        return result;
    }

    private AnalysisSnapshot resolveRequested(
            String projectId,
            String snapshotId,
            AnalysisSnapshot latest
    ) {
        if (snapshotId == null) {
            return null;
        }
        AnalysisSnapshot snapshot = latest != null && snapshotId.equals(latest.id())
                ? latest
                : store.findSnapshotById(snapshotId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Snapshot was not found or is no longer retained: " + snapshotId
                ));
        if (!projectId.equals(snapshot.projectId())) {
            throw new IllegalArgumentException(
                    "Snapshot " + snapshotId + " does not belong to project " + projectId + "."
            );
        }
        return snapshot;
    }

    private Optional<AnalysisSnapshot> previousSnapshot(
            AnalysisSnapshot target,
            List<AnalysisSnapshot> available
    ) {
        if (target == null) {
            return Optional.empty();
        }
        for (int index = 0; index < available.size(); index++) {
            if (!target.id().equals(available.get(index).id())) {
                continue;
            }
            return available.stream()
                    .skip(index + 1L)
                    .filter(snapshot -> !target.id().equals(snapshot.id()))
                    .findFirst();
        }
        return Optional.empty();
    }

    private Comparator<AnalysisSnapshot> snapshotOrder() {
        return Comparator.comparing(
                        AnalysisSnapshot::generatedAt,
                        Comparator.nullsLast(Comparator.reverseOrder())
                )
                .thenComparing(AnalysisSnapshot::id);
    }

    private SnapshotDiffResponse unavailable(
            String projectId,
            String message,
            SnapshotRef base,
            SnapshotRef target,
            List<SnapshotRef> available
    ) {
        return new SnapshotDiffResponse(
                projectId,
                false,
                message,
                base,
                target,
                available,
                DiffSummary.empty(),
                List.of()
        );
    }

    private List<SnapshotChange> compareEntities(
            AnalysisSnapshot base,
            AnalysisSnapshot target,
            GraphContext graph
    ) {
        Map<EntityType, Map<String, SnapshotEntity>> before = entities(base);
        Map<EntityType, Map<String, SnapshotEntity>> after = entities(target);
        List<SnapshotChange> changes = new ArrayList<>();
        for (EntityType entityType : EntityType.values()) {
            Map<String, SnapshotEntity> beforeEntities = before.getOrDefault(entityType, Map.of());
            Map<String, SnapshotEntity> afterEntities = after.getOrDefault(entityType, Map.of());
            Set<String> ids = new TreeSet<>();
            ids.addAll(beforeEntities.keySet());
            ids.addAll(afterEntities.keySet());
            for (String id : ids) {
                SnapshotEntity previous = beforeEntities.get(id);
                SnapshotEntity current = afterEntities.get(id);
                SnapshotChange change = compareEntity(base, target, previous, current, graph);
                if (change != null) {
                    changes.add(change);
                }
            }
        }
        return List.copyOf(changes);
    }

    private SnapshotChange compareEntity(
            AnalysisSnapshot base,
            AnalysisSnapshot target,
            SnapshotEntity before,
            SnapshotEntity after,
            GraphContext graph
    ) {
        SnapshotEntity entity = after == null ? before : after;
        ChangeType changeType;
        List<String> changedFields;
        JsonNode beforeJson = before == null ? null : canonicalTree(before.value());
        JsonNode afterJson = after == null ? null : canonicalTree(after.value());
        if (before == null) {
            changeType = ChangeType.ADDED;
            changedFields = List.of();
        } else if (after == null) {
            changeType = ChangeType.REMOVED;
            changedFields = List.of();
        } else {
            changedFields = changedFields(beforeJson, afterJson);
            if (changedFields.isEmpty()) {
                return null;
            }
            changeType = ChangeType.MODIFIED;
        }

        List<String> affected = graph.expand(seedNodeIds(before, after));
        return new SnapshotChange(
                changeId(base.id(), target.id(), entity.entityType(), entity.entityId(), changeType),
                entity.entityType(),
                entity.entityId(),
                changeType,
                changeTitle(entity, changeType),
                changeDetail(entity, changeType, changedFields),
                changedFields,
                summaryMap(beforeJson),
                summaryMap(afterJson),
                boundedEvidence(before == null ? List.of() : before.evidence()),
                boundedEvidence(after == null ? List.of() : after.evidence()),
                affected
        );
    }

    private Map<EntityType, Map<String, SnapshotEntity>> entities(AnalysisSnapshot snapshot) {
        Map<EntityType, Map<String, SnapshotEntity>> result = new EnumMap<>(EntityType.class);
        result.put(EntityType.NODE, snapshot.nodes().stream().collect(Collectors.toMap(
                GraphNode::id,
                node -> new SnapshotEntity(
                        EntityType.NODE,
                        node.id(),
                        node,
                        firstNonBlank(node.label(), node.qualifiedName(), node.id()),
                        node.evidence(),
                        Set.of(node.id())
                ),
                (first, ignored) -> first,
                LinkedHashMap::new
        )));
        result.put(EntityType.EDGE, snapshot.edges().stream().collect(Collectors.toMap(
                GraphEdge::id,
                edge -> new SnapshotEntity(
                        EntityType.EDGE,
                        edge.id(),
                        edge,
                        edge.type() + " " + edge.source() + " -> " + edge.target(),
                        edge.evidence(),
                        orderedSet(edge.source(), edge.target())
                ),
                (first, ignored) -> first,
                LinkedHashMap::new
        )));
        result.put(EntityType.FLOW, snapshot.flows().stream().collect(Collectors.toMap(
                FlowInfo::id,
                flow -> new SnapshotEntity(
                        EntityType.FLOW,
                        flow.id(),
                        flow,
                        firstNonBlank(flow.name(), flow.trigger(), flow.id()),
                        flow.evidence(),
                        flow.steps().stream()
                                .map(step -> step.nodeId())
                                .filter(Objects::nonNull)
                                .filter(value -> !value.isBlank())
                                .collect(Collectors.toCollection(LinkedHashSet::new))
                ),
                (first, ignored) -> first,
                LinkedHashMap::new
        )));
        result.put(EntityType.TABLE, tableEntities(snapshot));
        return result;
    }

    private Map<String, SnapshotEntity> tableEntities(AnalysisSnapshot snapshot) {
        Map<String, String> tableIds = TableIdentity.ids(snapshot.nodes(), snapshot.tables());
        Map<String, GraphNode> nodeIndex = snapshot.nodes().stream().collect(Collectors.toMap(
                GraphNode::id,
                Function.identity(),
                (first, ignored) -> first,
                LinkedHashMap::new
        ));
        Map<String, SnapshotEntity> result = new LinkedHashMap<>();
        for (TableInfo table : snapshot.tables()) {
            String id = TableIdentity.id(table, tableIds);
            LinkedHashSet<Evidence> evidence = new LinkedHashSet<>();
            GraphNode tableNode = nodeIndex.get(id);
            if (tableNode != null) {
                evidence.addAll(tableNode.evidence());
            }
            table.relations().forEach(relation -> evidence.addAll(relation.evidence()));
            String qualifiedName = table.schema() == null || table.schema().isBlank()
                    ? table.name()
                    : table.schema() + "." + table.name();
            Set<String> seeds = tableNode == null ? Set.of() : Set.of(tableNode.id());
            result.putIfAbsent(id, new SnapshotEntity(
                    EntityType.TABLE,
                    id,
                    table,
                    qualifiedName,
                    List.copyOf(evidence),
                    seeds
            ));
        }
        return result;
    }

    private List<String> changedFields(JsonNode before, JsonNode after) {
        if (Objects.equals(before, after)) {
            return List.of();
        }
        if (before == null || after == null || !before.isObject() || !after.isObject()) {
            return List.of("value");
        }
        Set<String> names = new TreeSet<>();
        before.fieldNames().forEachRemaining(names::add);
        after.fieldNames().forEachRemaining(names::add);
        return names.stream()
                .filter(name -> !Objects.equals(before.get(name), after.get(name)))
                .toList();
    }

    private JsonNode canonicalTree(Object value) {
        return canonicalize(mapper.valueToTree(value));
    }

    private JsonNode canonicalize(JsonNode node) {
        if (node == null || node.isNull() || node.isValueNode()) {
            return node;
        }
        if (node.isArray()) {
            ArrayNode result = mapper.createArrayNode();
            node.forEach(item -> result.add(canonicalize(item)));
            return result;
        }
        ObjectNode result = mapper.createObjectNode();
        Set<String> fieldNames = new TreeSet<>();
        node.fieldNames().forEachRemaining(fieldNames::add);
        fieldNames.forEach(name -> result.set(name, canonicalize(node.get(name))));
        return result;
    }

    private Map<String, Object> summaryMap(JsonNode node) {
        if (node == null || node.isNull()) {
            return Map.of();
        }
        if (!node.isObject()) {
            return Map.of("value", summaryValue(node, 0));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        node.fields().forEachRemaining(entry -> {
            if (!"evidence".equals(entry.getKey())) {
                result.put(entry.getKey(), summaryValue(entry.getValue(), 0));
            }
        });
        return result;
    }

    private Object summaryValue(JsonNode node, int depth) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isTextual()) {
            String value = node.textValue();
            return value.length() <= properties.maxSummaryTextChars()
                    ? value
                    : value.substring(0, properties.maxSummaryTextChars() - 3) + "...";
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        if (node.isIntegralNumber()) {
            return node.longValue();
        }
        if (node.isFloatingPointNumber()) {
            return node.doubleValue();
        }
        if (depth >= properties.maxSummaryDepth()) {
            return node.isArray()
                    ? Map.of("count", node.size())
                    : Map.of("fieldCount", node.size());
        }
        if (node.isArray()) {
            List<Object> preview = new ArrayList<>();
            int previewSize = Math.min(node.size(), properties.maxSummaryCollectionItems());
            for (int index = 0; index < previewSize; index++) {
                preview.add(summaryValue(node.get(index), depth + 1));
            }
            if (node.size() <= properties.maxSummaryCollectionItems()) {
                return Collections.unmodifiableList(preview);
            }
            Map<String, Object> bounded = new LinkedHashMap<>();
            bounded.put("count", node.size());
            bounded.put("preview", Collections.unmodifiableList(preview));
            return Collections.unmodifiableMap(bounded);
        }
        Map<String, Object> object = new LinkedHashMap<>();
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        int displayed = Math.min(names.size(), properties.maxSummaryObjectFields());
        for (int index = 0; index < displayed; index++) {
            String name = names.get(index);
            object.put(name, summaryValue(node.get(name), depth + 1));
        }
        if (names.size() > displayed) {
            object.put("_omittedFieldCount", names.size() - displayed);
        }
        return Collections.unmodifiableMap(object);
    }

    private List<Evidence> boundedEvidence(List<Evidence> evidence) {
        if (evidence == null || evidence.isEmpty()) {
            return List.of();
        }
        return evidence.stream().filter(Objects::nonNull).distinct()
                .limit(properties.maxEvidencePerSide())
                .toList();
    }

    private Set<String> seedNodeIds(SnapshotEntity before, SnapshotEntity after) {
        Set<String> seeds = new TreeSet<>();
        if (before != null) {
            seeds.addAll(before.seedNodeIds());
        }
        if (after != null) {
            seeds.addAll(after.seedNodeIds());
        }
        return seeds;
    }

    private DiffSummary summarize(List<SnapshotChange> changes) {
        MutableCounts total = new MutableCounts();
        Map<EntityType, MutableCounts> byType = new EnumMap<>(EntityType.class);
        for (EntityType entityType : EntityType.values()) {
            byType.put(entityType, new MutableCounts());
        }
        for (SnapshotChange change : changes) {
            total.add(change.changeType());
            byType.get(change.entityType()).add(change.changeType());
        }
        Map<EntityType, ChangeCounts> frozen = new LinkedHashMap<>();
        byType.forEach((type, counts) -> frozen.put(type, counts.freeze()));
        ChangeCounts totals = total.freeze();
        return new DiffSummary(
                totals.total(),
                totals.added(),
                totals.removed(),
                totals.modified(),
                frozen
        );
    }

    private String changeTitle(SnapshotEntity entity, ChangeType changeType) {
        String action = switch (changeType) {
            case ADDED -> "Added";
            case REMOVED -> "Removed";
            case MODIFIED -> "Modified";
        };
        return action + " " + entity.entityType().name().toLowerCase(Locale.ROOT)
                + ": " + entity.title();
    }

    private String changeDetail(
            SnapshotEntity entity,
            ChangeType changeType,
            List<String> changedFields
    ) {
        if (changeType == ChangeType.ADDED) {
            return entity.entityId() + " exists only in the target snapshot.";
        }
        if (changeType == ChangeType.REMOVED) {
            return entity.entityId() + " exists only in the base snapshot.";
        }
        return entity.entityId() + " changed top-level field(s): "
                + String.join(", ", changedFields) + ".";
    }

    private String changeId(
            String baseSnapshotId,
            String targetSnapshotId,
            EntityType entityType,
            String entityId,
            ChangeType changeType
    ) {
        String identity = String.join(
                "\u001f",
                baseSnapshotId,
                targetSnapshotId,
                entityType.name(),
                entityId,
                changeType.name()
        );
        return "snapshot-change:" + UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8));
    }

    private SnapshotRef snapshotRef(AnalysisSnapshot snapshot) {
        return new SnapshotRef(
                snapshot.id(),
                snapshot.generatedAt(),
                snapshot.status().name().toLowerCase(Locale.ROOT)
        );
    }

    private String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required.");
        }
        return value.strip();
    }

    private String optionalId(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "unknown";
    }

    private Set<String> orderedSet(String... values) {
        Set<String> result = new LinkedHashSet<>();
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                result.add(value);
            }
        }
        return Set.copyOf(result);
    }

    private record SnapshotEntity(
            EntityType entityType,
            String entityId,
            Object value,
            String title,
            List<Evidence> evidence,
            Set<String> seedNodeIds
    ) {
        private SnapshotEntity {
            evidence = evidence == null ? List.of() : List.copyOf(evidence);
            seedNodeIds = seedNodeIds == null ? Set.of() : Set.copyOf(seedNodeIds);
        }
    }

    private static final class MutableCounts {
        private int added;
        private int removed;
        private int modified;

        private void add(ChangeType changeType) {
            switch (changeType) {
                case ADDED -> added++;
                case REMOVED -> removed++;
                case MODIFIED -> modified++;
            }
        }

        private ChangeCounts freeze() {
            return new ChangeCounts(added + removed + modified, added, removed, modified);
        }
    }

    private record NodeDepth(String nodeId, int depth) {
    }

    private record GraphContext(
            Set<String> nodeIds,
            Map<String, Set<String>> neighbors,
            int maxAffectedNodes,
            int maxAffectedDepth
    ) {
        private static GraphContext combine(
                AnalysisSnapshot base,
                AnalysisSnapshot target,
                int maxAffectedNodes,
                int maxAffectedDepth
        ) {
            Set<String> nodes = new TreeSet<>();
            base.nodes().forEach(node -> nodes.add(node.id()));
            target.nodes().forEach(node -> nodes.add(node.id()));
            Map<String, Set<String>> adjacency = new LinkedHashMap<>();
            List<GraphEdge> edges = new ArrayList<>(base.edges());
            edges.addAll(target.edges());
            for (GraphEdge edge : edges) {
                if (!nodes.contains(edge.source()) || !nodes.contains(edge.target())) {
                    continue;
                }
                adjacency.computeIfAbsent(edge.source(), ignored -> new TreeSet<>()).add(edge.target());
                adjacency.computeIfAbsent(edge.target(), ignored -> new TreeSet<>()).add(edge.source());
            }
            Map<String, Set<String>> frozen = new LinkedHashMap<>();
            adjacency.forEach((id, connected) -> frozen.put(id, Set.copyOf(connected)));
            return new GraphContext(
                    Set.copyOf(nodes),
                    Map.copyOf(frozen),
                    maxAffectedNodes,
                    maxAffectedDepth
            );
        }

        private List<String> expand(Collection<String> requestedSeeds) {
            if (requestedSeeds == null || requestedSeeds.isEmpty()) {
                return List.of();
            }
            Queue<NodeDepth> queue = new ArrayDeque<>();
            requestedSeeds.stream()
                    .filter(Objects::nonNull)
                    .filter(nodeIds::contains)
                    .sorted()
                    .limit(maxAffectedNodes)
                    .forEach(id -> queue.add(new NodeDepth(id, 0)));
            Set<String> visited = new LinkedHashSet<>();
            while (!queue.isEmpty() && visited.size() < maxAffectedNodes) {
                NodeDepth current = queue.remove();
                if (!visited.add(current.nodeId()) || current.depth() >= maxAffectedDepth) {
                    continue;
                }
                for (String neighbor : neighbors.getOrDefault(current.nodeId(), Set.of()).stream()
                        .sorted()
                        .toList()) {
                    if (!visited.contains(neighbor)
                            && visited.size() + queue.size() < maxAffectedNodes) {
                        queue.add(new NodeDepth(neighbor, current.depth() + 1));
                    }
                }
            }
            return List.copyOf(visited);
        }
    }
}
