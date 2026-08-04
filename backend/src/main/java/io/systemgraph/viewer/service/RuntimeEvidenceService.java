package io.systemgraph.viewer.service;

import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalyzerCategory;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalyzerDescriptor;
import io.systemgraph.viewer.analyzer.AnalyzerContracts.RuntimeEvidenceProvider;
import io.systemgraph.viewer.config.RuntimeEvidenceProperties;
import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.GraphModels.Diagnostic;
import io.systemgraph.viewer.domain.GraphModels.DiagnosticSeverity;
import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.GraphNode;
import io.systemgraph.viewer.domain.RuntimeEvidenceModels.RuntimeEvidenceBatch;
import io.systemgraph.viewer.domain.RuntimeEvidenceModels.RuntimeEvidenceState;
import io.systemgraph.viewer.domain.RuntimeEvidenceModels.RuntimeRelationInput;
import io.systemgraph.viewer.domain.RuntimeEvidenceModels.RuntimeRelationObservation;
import io.systemgraph.viewer.repository.PersistentStateStore;
import io.systemgraph.viewer.repository.ProjectStore;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static io.systemgraph.viewer.domain.GraphModels.Derivations.RUNTIME_TRACE;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.CALLS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.DEPENDS_ON;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.EXECUTES;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.READS;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.ROUTES_TO;
import static io.systemgraph.viewer.domain.GraphModels.EdgeTypes.WRITES;

@Service
public class RuntimeEvidenceService implements RuntimeEvidenceProvider {
    private static final String ID = "runtime-evidence-ingest";
    private static final Set<String> ALLOWED_KINDS = Set.of(
            ROUTES_TO,
            CALLS,
            EXECUTES,
            READS,
            WRITES,
            DEPENDS_ON
    );

    private final ProjectStore projects;
    private final PersistentStateStore stateStore;
    private final RuntimeEvidenceProperties properties;

    public RuntimeEvidenceService(
            ProjectStore projects,
            PersistentStateStore stateStore,
            RuntimeEvidenceProperties properties
    ) {
        this.projects = projects;
        this.stateStore = stateStore;
        this.properties = properties;
    }

    @Override
    public AnalyzerDescriptor descriptor() {
        return new AnalyzerDescriptor(
                ID,
                "Runtime evidence",
                "1.0.0",
                AnalyzerCategory.RUNTIME,
                Set.of("runtime-calls", "observed-data-access", "idempotent-batches", "local-ingest"),
                false,
                0,
                Map.of(
                        "type", "object",
                        "required", List.of("batchId", "producer", "relations"),
                        "properties", Map.of(
                                "batchId", Map.of("type", "string"),
                                "producer", Map.of("type", "string"),
                                "relations", Map.of("type", "array")
                        )
                )
        );
    }

    public synchronized IngestOutcome ingest(String projectId, RuntimeEvidenceBatch batch) {
        if (!properties.enabled()) {
            throw new IllegalStateException("Runtime evidence ingestion is disabled.");
        }
        if (batch == null) {
            throw new IllegalArgumentException("A runtime evidence batch is required.");
        }
        String batchId = required(batch.batchId(), "batchId", 160);
        String producer = required(batch.producer(), "producer", 120);
        if (batch.relations().isEmpty()) {
            throw new IllegalArgumentException("Runtime evidence must contain at least one relation.");
        }
        if (batch.relations().size() > properties.maxBatchSize()) {
            throw new IllegalArgumentException(
                    "Runtime evidence exceeds the configured batch size of "
                            + properties.maxBatchSize() + "."
            );
        }

        RuntimeEvidenceState current = stateStore.loadRuntimeEvidence(projectId)
                .orElseGet(() -> emptyState(projectId));
        if (current.acceptedBatchIds().contains(batchId)) {
            return new IngestOutcome(batchId, true, 0, current.observations().size());
        }

        AnalysisSnapshot snapshot = projects.findSnapshot(projectId)
                .orElseThrow(() -> new IllegalStateException("Analysis snapshot is not ready."));
        Map<String, GraphNode> nodes = new LinkedHashMap<>();
        snapshot.nodes().forEach(node -> nodes.put(node.id(), node));
        Map<String, RuntimeRelationObservation> observations =
                new LinkedHashMap<>(current.observations());
        Instant receivedAt = Instant.now();
        for (RuntimeRelationInput input : batch.relations()) {
            String source = resolveNode(
                    nodes,
                    input.sourceNodeId(),
                    input.sourceQualifiedName(),
                    "source"
            );
            String target = resolveNode(
                    nodes,
                    input.targetNodeId(),
                    input.targetQualifiedName(),
                    "target"
            );
            String kind = normalizeKind(input.kind());
            long count = input.observedCount() <= 0 ? 1 : input.observedCount();
            Instant firstSeen = input.firstSeen() == null ? receivedAt : input.firstSeen();
            Instant lastSeen = input.lastSeen() == null ? receivedAt : input.lastSeen();
            if (firstSeen.isAfter(lastSeen)) {
                throw new IllegalArgumentException("Runtime relation firstSeen must not be after lastSeen.");
            }
            String traceReference = optional(input.traceReference(), 240);
            RuntimeRelationObservation incoming = new RuntimeRelationObservation(
                    source,
                    target,
                    kind,
                    count,
                    firstSeen,
                    lastSeen,
                    producer,
                    traceReference
            );
            String key = observationKey(incoming);
            observations.merge(key, incoming, this::mergeObservation);
        }

        List<String> accepted = new ArrayList<>(current.acceptedBatchIds());
        accepted.add(batchId);
        int excess = accepted.size() - properties.maxRetainedBatchIds();
        if (excess > 0) {
            accepted = new ArrayList<>(accepted.subList(excess, accepted.size()));
        }
        RuntimeEvidenceState updated = new RuntimeEvidenceState(
                PersistentStateStore.SCHEMA_VERSION,
                projectId,
                accepted,
                Map.copyOf(observations),
                receivedAt
        );
        stateStore.saveRuntimeEvidence(updated);
        return new IngestOutcome(batchId, false, batch.relations().size(), observations.size());
    }

    public MergeResult apply(
            String projectId,
            Map<String, GraphNode> nodes,
            Map<String, GraphEdge> edges
    ) {
        RuntimeEvidenceState state = stateStore.loadRuntimeEvidence(projectId).orElse(null);
        if (state == null || state.observations().isEmpty()) {
            return new MergeResult(0, List.of());
        }

        Map<String, AggregatedObservation> aggregated = new LinkedHashMap<>();
        state.observations().values().forEach(observation -> aggregated.merge(
                relationKey(observation),
                AggregatedObservation.from(observation),
                AggregatedObservation::merge
        ));
        List<Diagnostic> diagnostics = new ArrayList<>();
        int applied = 0;
        for (AggregatedObservation observation : aggregated.values()) {
            if (!nodes.containsKey(observation.sourceNodeId())
                    || !nodes.containsKey(observation.targetNodeId())) {
                diagnostics.add(new Diagnostic(
                        DiagnosticSeverity.INFO,
                        "RUNTIME_EVIDENCE_STALE",
                        "A runtime relation references nodes that are no longer present in the latest snapshot.",
                        ID,
                        null
                ));
                continue;
            }
            GraphEdge existing = edges.values().stream()
                    .filter(edge -> edge.source().equals(observation.sourceNodeId()))
                    .filter(edge -> edge.target().equals(observation.targetNodeId()))
                    .filter(edge -> edge.type().equals(observation.kind()))
                    .min(Comparator.comparing(edge -> RUNTIME_TRACE.equals(edge.derivation()) ? 1 : 0))
                    .orElse(null);
            Evidence runtimeEvidence = new Evidence(
                    "runtime/" + safeProducer(observation.producers().stream().sorted().findFirst().orElse("local")),
                    null,
                    null,
                    "Observed " + observation.observedCount() + " time(s) between "
                            + observation.firstSeen() + " and " + observation.lastSeen(),
                    ID
            );
            Map<String, Object> attributes = new LinkedHashMap<>(
                    existing == null ? Map.of() : existing.attributes()
            );
            attributes.put("runtimeObserved", true);
            attributes.put("runtimeObservationCount", observation.observedCount());
            attributes.put("runtimeFirstSeen", observation.firstSeen().toString());
            attributes.put("runtimeLastSeen", observation.lastSeen().toString());
            attributes.put("runtimeProducerCount", observation.producers().size());
            List<Evidence> evidence = new ArrayList<>(existing == null ? List.of() : existing.evidence());
            if (!evidence.contains(runtimeEvidence)) {
                evidence.add(runtimeEvidence);
            }
            GraphEdge merged = new GraphEdge(
                    existing == null
                            ? "edge:" + observation.kind() + ":" + observation.sourceNodeId()
                            + "->" + observation.targetNodeId() + ":runtime"
                            : existing.id(),
                    observation.sourceNodeId(),
                    observation.targetNodeId(),
                    observation.kind(),
                    existing == null ? RUNTIME_TRACE : existing.derivation(),
                    1,
                    List.copyOf(evidence),
                    Map.copyOf(attributes)
            );
            if (existing != null) {
                edges.put(existing.id(), merged);
            } else {
                edges.put(merged.id(), merged);
            }
            applied++;
        }
        return new MergeResult(applied, List.copyOf(diagnostics));
    }

    private RuntimeEvidenceState emptyState(String projectId) {
        return new RuntimeEvidenceState(
                PersistentStateStore.SCHEMA_VERSION,
                projectId,
                List.of(),
                Map.of(),
                Instant.EPOCH
        );
    }

    private String resolveNode(
            Map<String, GraphNode> nodes,
            String nodeId,
            String qualifiedName,
            String role
    ) {
        if (nodeId != null && !nodeId.isBlank()) {
            String resolved = nodeId.strip();
            if (!nodes.containsKey(resolved)) {
                throw new IllegalArgumentException("Runtime " + role + " node ID was not found.");
            }
            return resolved;
        }
        String requested = required(qualifiedName, role + "QualifiedName", 1_024);
        List<String> matches = nodes.values().stream()
                .filter(node -> node.qualifiedName() != null)
                .filter(node -> node.qualifiedName().equalsIgnoreCase(requested))
                .map(GraphNode::id)
                .toList();
        if (matches.size() != 1) {
            throw new IllegalArgumentException(
                    "Runtime " + role + " qualified name resolved to " + matches.size()
                            + " nodes; provide an exact node ID."
            );
        }
        return matches.getFirst();
    }

    private String normalizeKind(String kind) {
        String normalized = required(kind, "kind", 80)
                .toLowerCase(Locale.ROOT)
                .replace('_', '-');
        if (!ALLOWED_KINDS.contains(normalized)) {
            throw new IllegalArgumentException("Runtime relation kind is not supported: " + normalized);
        }
        return normalized;
    }

    private RuntimeRelationObservation mergeObservation(
            RuntimeRelationObservation current,
            RuntimeRelationObservation incoming
    ) {
        return new RuntimeRelationObservation(
                current.sourceNodeId(),
                current.targetNodeId(),
                current.kind(),
                saturatedAdd(current.observedCount(), incoming.observedCount()),
                current.firstSeen().isBefore(incoming.firstSeen()) ? current.firstSeen() : incoming.firstSeen(),
                current.lastSeen().isAfter(incoming.lastSeen()) ? current.lastSeen() : incoming.lastSeen(),
                current.producer(),
                incoming.traceReference() == null ? current.traceReference() : incoming.traceReference()
        );
    }

    private long saturatedAdd(long first, long second) {
        if (second > 0 && first > Long.MAX_VALUE - second) {
            return Long.MAX_VALUE;
        }
        return first + second;
    }

    private String observationKey(RuntimeRelationObservation observation) {
        return relationKey(observation) + "\u001f" + observation.producer();
    }

    private String relationKey(RuntimeRelationObservation observation) {
        return String.join(
                "\u001f",
                observation.sourceNodeId(),
                observation.targetNodeId(),
                observation.kind()
        );
    }

    private String required(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Runtime evidence " + field + " is required.");
        }
        String normalized = value.strip();
        if (normalized.length() > maxLength) {
            throw new IllegalArgumentException("Runtime evidence " + field + " is too long.");
        }
        return normalized;
    }

    private String optional(String value, int maxLength) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.strip();
        return normalized.length() <= maxLength ? normalized : normalized.substring(0, maxLength);
    }

    private String safeProducer(String producer) {
        String safe = producer.replaceAll("[^A-Za-z0-9._-]+", "-")
                .replaceAll("(^-+|-+$)", "");
        return safe.isBlank() ? "local" : safe;
    }

    public record IngestOutcome(
            String batchId,
            boolean duplicate,
            int acceptedRelations,
            int storedRelations
    ) {
    }

    public record MergeResult(int appliedRelations, List<Diagnostic> diagnostics) {
        public MergeResult {
            diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
        }
    }

    private record AggregatedObservation(
            String sourceNodeId,
            String targetNodeId,
            String kind,
            long observedCount,
            Instant firstSeen,
            Instant lastSeen,
            Set<String> producers
    ) {
        private static AggregatedObservation from(RuntimeRelationObservation observation) {
            return new AggregatedObservation(
                    observation.sourceNodeId(),
                    observation.targetNodeId(),
                    observation.kind(),
                    observation.observedCount(),
                    observation.firstSeen(),
                    observation.lastSeen(),
                    Set.of(observation.producer())
            );
        }

        private AggregatedObservation merge(AggregatedObservation other) {
            Set<String> mergedProducers = new LinkedHashSet<>(producers);
            mergedProducers.addAll(other.producers);
            return new AggregatedObservation(
                    sourceNodeId,
                    targetNodeId,
                    kind,
                    observedCount > Long.MAX_VALUE - other.observedCount
                            ? Long.MAX_VALUE
                            : observedCount + other.observedCount,
                    firstSeen.isBefore(other.firstSeen) ? firstSeen : other.firstSeen,
                    lastSeen.isAfter(other.lastSeen) ? lastSeen : other.lastSeen,
                    Set.copyOf(mergedProducers)
            );
        }
    }
}
