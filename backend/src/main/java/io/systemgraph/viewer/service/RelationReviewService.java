package io.systemgraph.viewer.service;

import io.systemgraph.viewer.config.FindingProperties;
import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.GraphModels.Evidence;
import io.systemgraph.viewer.domain.GraphModels.GraphEdge;
import io.systemgraph.viewer.domain.GraphModels.RelationInfo;
import io.systemgraph.viewer.domain.GraphModels.TableInfo;
import io.systemgraph.viewer.domain.RelationReviewModels.RelationReview;
import io.systemgraph.viewer.domain.RelationReviewModels.RelationReviewDecision;
import io.systemgraph.viewer.domain.RelationReviewModels.RelationReviewListResponse;
import io.systemgraph.viewer.domain.RelationReviewModels.RelationReviewState;
import io.systemgraph.viewer.domain.RelationReviewModels.RelationReviewView;
import io.systemgraph.viewer.repository.PersistentStateStore;
import io.systemgraph.viewer.repository.ProjectStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class RelationReviewService {
    private final ProjectStore store;
    private final FindingProperties properties;
    private final Clock clock;

    @Autowired
    public RelationReviewService(ProjectStore store, FindingProperties properties) {
        this(store, properties, Clock.systemUTC());
    }

    RelationReviewService(ProjectStore store, FindingProperties properties, Clock clock) {
        this.store = store;
        this.properties = properties;
        this.clock = clock;
    }

    public Map<String, RelationReview> reviews(String projectId) {
        if (projectId == null || projectId.isBlank()) {
            return Map.of();
        }
        return store.findRelationReviews(projectId)
                .map(RelationReviewState::reviews)
                .orElseGet(Map::of);
    }

    public RelationReviewDecision effectiveDecision(RelationReview review) {
        return review == null
                ? RelationReviewDecision.DEFAULT
                : review.effectiveDecisionAt(clock.instant());
    }

    public boolean isHidden(RelationReview review) {
        return effectiveDecision(review) == RelationReviewDecision.HIDDEN;
    }

    public boolean isExpired(RelationReview review) {
        return review != null && review.expiredAt(clock.instant());
    }

    public AnalysisSnapshot applyVisibility(AnalysisSnapshot snapshot) {
        Map<String, RelationReview> reviews = reviews(snapshot.projectId());
        if (reviews.isEmpty()) {
            return snapshot;
        }
        Instant now = clock.instant();
        List<GraphEdge> edges = snapshot.edges().stream()
                .filter(edge -> !RelationIdentity.isInferred(edge.derivation())
                        || visible(reviews.get(edge.id()), now))
                .toList();
        Map<String, String> tableIds = TableIdentity.ids(snapshot.nodes(), snapshot.tables());
        List<TableInfo> tables = snapshot.tables().stream()
                .map(table -> visibleTable(table, tableIds, reviews, now))
                .toList();
        boolean edgesChanged = edges.size() != snapshot.edges().size();
        boolean tablesChanged = java.util.stream.IntStream.range(0, tables.size())
                .anyMatch(index -> tables.get(index) != snapshot.tables().get(index));
        if (!edgesChanged && !tablesChanged) {
            return snapshot;
        }
        return new AnalysisSnapshot(
                snapshot.id(),
                snapshot.projectId(),
                snapshot.status(),
                snapshot.generatedAt(),
                snapshot.nodes(),
                edges,
                tables,
                snapshot.flows(),
                snapshot.features(),
                snapshot.findings(),
                snapshot.coverage(),
                snapshot.diagnostics(),
                snapshot.analyzerRuns(),
                snapshot.timingsMillis()
        );
    }

    public RelationReviewListResponse list(String projectId) {
        String normalizedProjectId = requireProject(projectId);
        AnalysisSnapshot snapshot = latestSnapshot(normalizedProjectId);
        Map<String, RelationReview> reviews = reviews(normalizedProjectId);
        List<RelationReviewView> relations = descriptors(snapshot).values().stream()
                .sorted(Comparator
                        .comparing(RelationDescriptor::sourceNodeId)
                        .thenComparing(RelationDescriptor::targetNodeId)
                        .thenComparing(RelationDescriptor::kind)
                        .thenComparing(RelationDescriptor::relationId))
                .map(descriptor -> view(descriptor, reviews.get(descriptor.relationId())))
                .toList();
        return new RelationReviewListResponse(normalizedProjectId, relations);
    }

    public synchronized RelationReviewView update(
            String projectId,
            String relationId,
            RelationReviewDecision decision,
            String note,
            Instant expiresAt
    ) {
        String normalizedProjectId = requireProject(projectId);
        String normalizedRelationId = required(relationId, "relationId");
        if (decision == null) {
            throw new IllegalArgumentException("A relation review decision is required.");
        }
        Instant updatedAt = clock.instant();
        if (decision == RelationReviewDecision.DEFAULT && expiresAt != null) {
            throw new IllegalArgumentException("A default relation decision cannot have an expiry.");
        }
        if (expiresAt != null && !expiresAt.isAfter(updatedAt)) {
            throw new IllegalArgumentException("A relation review expiry must be in the future.");
        }
        RelationDescriptor descriptor = descriptors(latestSnapshot(normalizedProjectId))
                .get(normalizedRelationId);
        if (descriptor == null) {
            throw new IllegalArgumentException(
                    "Inferred relation not found in the latest snapshot."
            );
        }
        String normalizedNote = normalizeNote(note);
        RelationReview review = new RelationReview(
                normalizedRelationId,
                decision,
                normalizedNote,
                updatedAt,
                expiresAt
        );
        Map<String, RelationReview> reviews = new LinkedHashMap<>(reviews(normalizedProjectId));
        if (decision == RelationReviewDecision.DEFAULT && normalizedNote == null) {
            reviews.remove(normalizedRelationId);
        } else {
            reviews.put(normalizedRelationId, review);
        }
        Map<String, RelationReview> bounded = reviews.values().stream()
                .sorted(Comparator
                        .comparing(RelationReview::updatedAt)
                        .reversed()
                        .thenComparing(RelationReview::relationId))
                .limit(properties.maxStoredReviews())
                .collect(
                        LinkedHashMap::new,
                        (result, item) -> result.put(item.relationId(), item),
                        LinkedHashMap::putAll
                );
        store.saveRelationReviews(new RelationReviewState(
                PersistentStateStore.SCHEMA_VERSION,
                normalizedProjectId,
                bounded
        ));
        return view(descriptor, review);
    }

    private String requireProject(String projectId) {
        String normalized = required(projectId, "projectId");
        store.findRegistration(normalized)
                .orElseThrow(() -> new IllegalArgumentException("Project not found."));
        return normalized;
    }

    private AnalysisSnapshot latestSnapshot(String projectId) {
        return store.findSnapshot(projectId)
                .filter(snapshot -> projectId.equals(snapshot.projectId()))
                .orElseThrow(() -> new IllegalStateException("Analysis snapshot is not ready."));
    }

    private String normalizeNote(String note) {
        String normalized = note == null || note.isBlank() ? null : note.strip();
        if (normalized != null && normalized.length() > properties.maxReviewNoteChars()) {
            throw new IllegalArgumentException(
                    "Relation review notes cannot exceed "
                            + properties.maxReviewNoteChars() + " characters."
            );
        }
        return normalized;
    }

    private TableInfo visibleTable(
            TableInfo table,
            Map<String, String> tableIds,
            Map<String, RelationReview> reviews,
            Instant now
    ) {
        List<RelationInfo> relations = table.relations().stream()
                .filter(relation -> !RelationIdentity.isInferred(relation.derivation())
                        || visible(
                                reviews.get(RelationIdentity.tableRelationId(
                                        table,
                                        relation,
                                        tableIds
                                )),
                                now
                        ))
                .toList();
        if (relations.size() == table.relations().size()) {
            return table;
        }
        return new TableInfo(
                table.schema(),
                table.name(),
                table.type(),
                table.remarks(),
                table.columns(),
                relations
        );
    }

    private boolean visible(RelationReview review, Instant now) {
        return review == null
                || review.effectiveDecisionAt(now) != RelationReviewDecision.HIDDEN;
    }

    private Map<String, RelationDescriptor> descriptors(AnalysisSnapshot snapshot) {
        Map<String, RelationDescriptor> result = new LinkedHashMap<>();
        snapshot.edges().stream()
                .filter(edge -> RelationIdentity.isInferred(edge.derivation()))
                .sorted(Comparator.comparing(GraphEdge::id))
                .forEach(edge -> result.putIfAbsent(edge.id(), descriptor(edge)));

        Map<String, String> tableIds = TableIdentity.ids(snapshot.nodes(), snapshot.tables());
        for (TableInfo table : snapshot.tables()) {
            for (RelationInfo relation : table.relations()) {
                if (!RelationIdentity.isInferred(relation.derivation())) {
                    continue;
                }
                String id = RelationIdentity.tableRelationId(table, relation, tableIds);
                String source = TableIdentity.resolve(
                        table.schema(),
                        relation.sourceTable(),
                        tableIds
                );
                String target = TableIdentity.resolve(
                        table.schema(),
                        relation.targetTable(),
                        tableIds
                );
                RelationDescriptor candidate = new RelationDescriptor(
                        id,
                        source,
                        target,
                        relation.type(),
                        relation.derivation(),
                        relation.confidence(),
                        relation.evidence()
                );
                result.merge(id, candidate, this::merge);
            }
        }
        return Map.copyOf(result);
    }

    private RelationDescriptor descriptor(GraphEdge edge) {
        return new RelationDescriptor(
                edge.id(),
                edge.source(),
                edge.target(),
                edge.type(),
                edge.derivation(),
                edge.confidence(),
                edge.evidence()
        );
    }

    private RelationDescriptor merge(RelationDescriptor first, RelationDescriptor second) {
        List<Evidence> evidence = new ArrayList<>(first.evidence());
        second.evidence().stream().filter(item -> !evidence.contains(item)).forEach(evidence::add);
        return new RelationDescriptor(
                first.relationId(),
                first.sourceNodeId(),
                first.targetNodeId(),
                first.kind(),
                first.derivation(),
                Math.max(first.confidence(), second.confidence()),
                evidence
        );
    }

    private RelationReviewView view(RelationDescriptor descriptor, RelationReview stored) {
        RelationReview review = stored == null
                ? RelationReview.defaults(descriptor.relationId())
                : stored;
        Instant now = clock.instant();
        boolean expired = review.expiredAt(now);
        return new RelationReviewView(
                descriptor.relationId(),
                descriptor.sourceNodeId(),
                descriptor.targetNodeId(),
                descriptor.kind(),
                descriptor.derivation(),
                descriptor.confidence(),
                review.effectiveDecisionAt(now),
                review.decision(),
                review.note(),
                Instant.EPOCH.equals(review.updatedAt()) ? null : review.updatedAt(),
                review.expiresAt(),
                expired,
                descriptor.evidence().stream()
                        .filter(Objects::nonNull)
                        .distinct()
                        .limit(properties.maxEvidencePerFinding())
                        .toList()
        );
    }

    private String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required.");
        }
        return value.strip();
    }

    private record RelationDescriptor(
            String relationId,
            String sourceNodeId,
            String targetNodeId,
            String kind,
            String derivation,
            double confidence,
            List<Evidence> evidence
    ) {
        private RelationDescriptor {
            sourceNodeId = Objects.toString(sourceNodeId, "");
            targetNodeId = Objects.toString(targetNodeId, "");
            kind = Objects.toString(kind, "relation");
            derivation = Objects.toString(derivation, "inference");
            confidence = Math.max(0, Math.min(1, confidence));
            evidence = evidence == null ? List.of() : List.copyOf(evidence);
        }
    }
}
