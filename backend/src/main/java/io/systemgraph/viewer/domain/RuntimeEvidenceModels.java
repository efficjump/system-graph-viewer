package io.systemgraph.viewer.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class RuntimeEvidenceModels {
    private RuntimeEvidenceModels() {
    }

    public record RuntimeRelationInput(
            String sourceNodeId,
            String sourceQualifiedName,
            String targetNodeId,
            String targetQualifiedName,
            String kind,
            long observedCount,
            Instant firstSeen,
            Instant lastSeen,
            String traceReference
    ) {
    }

    public record RuntimeEvidenceBatch(
            String batchId,
            String producer,
            List<RuntimeRelationInput> relations
    ) {
        public RuntimeEvidenceBatch {
            relations = relations == null ? List.of() : List.copyOf(relations);
        }
    }

    public record RuntimeRelationObservation(
            String sourceNodeId,
            String targetNodeId,
            String kind,
            long observedCount,
            Instant firstSeen,
            Instant lastSeen,
            String producer,
            String traceReference
    ) {
    }

    public record RuntimeEvidenceState(
            int schemaVersion,
            String projectId,
            List<String> acceptedBatchIds,
            Map<String, RuntimeRelationObservation> observations,
            Instant updatedAt
    ) {
        public RuntimeEvidenceState {
            acceptedBatchIds = acceptedBatchIds == null ? List.of() : List.copyOf(acceptedBatchIds);
            observations = observations == null ? Map.of() : Map.copyOf(observations);
            updatedAt = updatedAt == null ? Instant.EPOCH : updatedAt;
        }
    }

    public record RuntimeIngestResult(
            String batchId,
            boolean duplicate,
            int acceptedRelations,
            int storedRelations,
            String snapshotId
    ) {
    }
}
