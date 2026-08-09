package io.systemgraph.viewer.domain;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

public final class FindingReviewModels {
    private FindingReviewModels() {
    }

    public enum FindingReviewStatus {
        OPEN,
        ACKNOWLEDGED,
        RESOLVED,
        SUPPRESSED;

        @JsonCreator
        public static FindingReviewStatus parse(String value) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException("A finding review status is required.");
            }
            String normalized = value.strip().toUpperCase(Locale.ROOT);
            if ("REOPEN".equals(normalized) || "REOPENED".equals(normalized)) {
                return OPEN;
            }
            try {
                return valueOf(normalized);
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException(
                        "Finding status must be open, acknowledged, resolved, or suppressed.",
                        exception
                );
            }
        }

        @JsonValue
        public String wireValue() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public record FindingReview(
            String findingId,
            FindingReviewStatus status,
            String note,
            Instant updatedAt,
            Instant expiresAt
    ) {
        public FindingReview {
            if (findingId == null || findingId.isBlank()) {
                throw new IllegalArgumentException("A finding id is required.");
            }
            findingId = findingId.strip();
            status = status == null ? FindingReviewStatus.OPEN : status;
            note = note == null || note.isBlank() ? null : note.strip();
            updatedAt = updatedAt == null ? Instant.EPOCH : updatedAt;
        }

        public static FindingReview open(String findingId) {
            return new FindingReview(
                    findingId,
                    FindingReviewStatus.OPEN,
                    null,
                    Instant.EPOCH,
                    null
            );
        }

        public boolean expiredAt(Instant instant) {
            return expiresAt != null && !expiresAt.isAfter(instant);
        }

        public FindingReviewStatus effectiveStatusAt(Instant instant) {
            return expiredAt(instant) ? FindingReviewStatus.OPEN : status;
        }
    }

    public record FindingReviewState(
            int schemaVersion,
            String projectId,
            Map<String, FindingReview> reviews
    ) {
        public FindingReviewState {
            reviews = reviews == null
                    ? Map.of()
                    : Map.copyOf(new LinkedHashMap<>(reviews));
        }
    }

    public record UpdateFindingReviewRequest(
            @NotNull FindingReviewStatus status,
            String note,
            Instant expiresAt
    ) {
    }

    public record FindingReviewResponse(
            String findingId,
            FindingReviewStatus status,
            FindingReviewStatus effectiveStatus,
            String note,
            Instant updatedAt,
            Instant expiresAt,
            boolean expired
    ) {
    }
}
