package io.systemgraph.viewer.domain;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import io.systemgraph.viewer.domain.GraphModels.Evidence;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class RelationReviewModels {
    private RelationReviewModels() {
    }

    public enum RelationReviewDecision {
        DEFAULT,
        CONFIRMED,
        HIDDEN,
        ON_HOLD;

        @JsonCreator
        public static RelationReviewDecision parse(String value) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("A relation review decision is required.");
            }
            String normalized = value.strip()
                    .toUpperCase(Locale.ROOT)
                    .replace('-', '_')
                    .replace(' ', '_');
            if ("HOLD".equals(normalized) || "HELD".equals(normalized)) {
                normalized = "ON_HOLD";
            }
            try {
                return valueOf(normalized);
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException(
                        "Relation decision must be default, confirmed, hidden, or on_hold.",
                        exception
                );
            }
        }

        @JsonValue
        public String wireValue() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public record RelationReview(
            String relationId,
            RelationReviewDecision decision,
            String note,
            Instant updatedAt,
            Instant expiresAt
    ) {
        public RelationReview {
            if (relationId == null || relationId.isBlank()) {
                throw new IllegalArgumentException("A relation id is required.");
            }
            relationId = relationId.strip();
            decision = decision == null ? RelationReviewDecision.DEFAULT : decision;
            note = note == null || note.isBlank() ? null : note.strip();
            updatedAt = updatedAt == null ? Instant.EPOCH : updatedAt;
        }

        public static RelationReview defaults(String relationId) {
            return new RelationReview(
                    relationId,
                    RelationReviewDecision.DEFAULT,
                    null,
                    Instant.EPOCH,
                    null
            );
        }

        public boolean expiredAt(Instant instant) {
            return expiresAt != null && !expiresAt.isAfter(instant);
        }

        public RelationReviewDecision effectiveDecisionAt(Instant instant) {
            return expiredAt(instant) ? RelationReviewDecision.DEFAULT : decision;
        }
    }

    public record RelationReviewState(
            int schemaVersion,
            String projectId,
            Map<String, RelationReview> reviews
    ) {
        public RelationReviewState {
            reviews = reviews == null
                    ? Map.of()
                    : Map.copyOf(new LinkedHashMap<>(reviews));
        }
    }

    public record UpdateRelationReviewRequest(
            @NotNull RelationReviewDecision decision,
            String note,
            Instant expiresAt
    ) {
    }

    public record RelationReviewView(
            String relationId,
            String sourceNodeId,
            String targetNodeId,
            String kind,
            String derivation,
            double confidence,
            RelationReviewDecision decision,
            RelationReviewDecision storedDecision,
            String note,
            Instant updatedAt,
            Instant expiresAt,
            boolean expired,
            List<Evidence> evidence
    ) {
        public RelationReviewView {
            evidence = evidence == null ? List.of() : List.copyOf(evidence);
        }
    }

    public record RelationReviewListResponse(
            String projectId,
            List<RelationReviewView> relations
    ) {
        public RelationReviewListResponse {
            relations = relations == null ? List.of() : List.copyOf(relations);
        }
    }
}
