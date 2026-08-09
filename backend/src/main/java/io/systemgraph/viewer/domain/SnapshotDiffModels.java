package io.systemgraph.viewer.domain;

import io.systemgraph.viewer.domain.GraphModels.Evidence;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class SnapshotDiffModels {
    private SnapshotDiffModels() {
    }

    public enum EntityType {
        NODE, EDGE, TABLE, FLOW
    }

    public enum ChangeType {
        ADDED, REMOVED, MODIFIED
    }

    public record SnapshotRef(
            String id,
            Instant generatedAt,
            String status
    ) {
    }

    public record ChangeCounts(
            int total,
            int added,
            int removed,
            int modified
    ) {
        public static ChangeCounts empty() {
            return new ChangeCounts(0, 0, 0, 0);
        }
    }

    public record DiffSummary(
            int total,
            int added,
            int removed,
            int modified,
            Map<EntityType, ChangeCounts> byEntityType
    ) {
        public DiffSummary {
            byEntityType = byEntityType == null ? Map.of() : Map.copyOf(byEntityType);
        }

        public static DiffSummary empty() {
            Map<EntityType, ChangeCounts> counts = new LinkedHashMap<>();
            for (EntityType entityType : EntityType.values()) {
                counts.put(entityType, ChangeCounts.empty());
            }
            return new DiffSummary(0, 0, 0, 0, counts);
        }
    }

    public record SnapshotChange(
            String id,
            EntityType entityType,
            String entityId,
            ChangeType changeType,
            String title,
            String detail,
            List<String> changedFields,
            Map<String, Object> before,
            Map<String, Object> after,
            List<Evidence> beforeEvidence,
            List<Evidence> afterEvidence,
            List<String> affectedNodeIds
    ) {
        public SnapshotChange {
            changedFields = changedFields == null ? List.of() : List.copyOf(changedFields);
            before = immutableNullableMap(before);
            after = immutableNullableMap(after);
            beforeEvidence = beforeEvidence == null ? List.of() : List.copyOf(beforeEvidence);
            afterEvidence = afterEvidence == null ? List.of() : List.copyOf(afterEvidence);
            affectedNodeIds = affectedNodeIds == null ? List.of() : List.copyOf(affectedNodeIds);
        }
    }

    public record SnapshotDiffResponse(
            String projectId,
            boolean comparable,
            String message,
            SnapshotRef base,
            SnapshotRef target,
            List<SnapshotRef> availableSnapshots,
            DiffSummary summary,
            List<SnapshotChange> changes
    ) {
        public SnapshotDiffResponse {
            availableSnapshots = availableSnapshots == null ? List.of() : List.copyOf(availableSnapshots);
            summary = summary == null ? DiffSummary.empty() : summary;
            changes = changes == null ? List.of() : List.copyOf(changes);
        }
    }

    private static Map<String, Object> immutableNullableMap(Map<String, Object> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(source));
    }
}
