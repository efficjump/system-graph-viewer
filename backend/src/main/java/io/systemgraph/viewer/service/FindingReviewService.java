package io.systemgraph.viewer.service;

import io.systemgraph.viewer.config.FindingProperties;
import io.systemgraph.viewer.domain.FindingReviewModels.FindingReview;
import io.systemgraph.viewer.domain.FindingReviewModels.FindingReviewResponse;
import io.systemgraph.viewer.domain.FindingReviewModels.FindingReviewState;
import io.systemgraph.viewer.domain.FindingReviewModels.FindingReviewStatus;
import io.systemgraph.viewer.repository.PersistentStateStore;
import io.systemgraph.viewer.repository.ProjectStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class FindingReviewService {
    private final ProjectStore store;
    private final FindingProperties properties;
    private final Clock clock;

    @Autowired
    public FindingReviewService(ProjectStore store, FindingProperties properties) {
        this(store, properties, Clock.systemUTC());
    }

    FindingReviewService(ProjectStore store, FindingProperties properties, Clock clock) {
        this.store = store;
        this.properties = properties;
        this.clock = clock;
    }

    public Map<String, FindingReview> reviews(String projectId) {
        if (projectId == null || projectId.isBlank()) {
            return Map.of();
        }
        return store.findFindingReviews(projectId)
                .map(FindingReviewState::reviews)
                .orElseGet(Map::of);
    }

    public FindingReview review(String projectId, String findingId) {
        return reviews(projectId).getOrDefault(findingId, FindingReview.open(findingId));
    }

    public FindingReview update(
            String projectId,
            String findingId,
            FindingReviewStatus status,
            String note
    ) {
        return update(projectId, findingId, status, note, null);
    }

    public synchronized FindingReview update(
            String projectId,
            String findingId,
            FindingReviewStatus status,
            String note,
            Instant expiresAt
    ) {
        String normalizedProjectId = required(projectId, "projectId");
        String normalizedFindingId = required(findingId, "findingId");
        if (status == null) {
            throw new IllegalArgumentException("A finding review status is required.");
        }
        Instant updatedAt = clock.instant();
        if (status == FindingReviewStatus.OPEN && expiresAt != null) {
            throw new IllegalArgumentException("An open finding cannot have an expiry.");
        }
        if (expiresAt != null && !expiresAt.isAfter(updatedAt)) {
            throw new IllegalArgumentException("A finding review expiry must be in the future.");
        }
        store.findRegistration(normalizedProjectId)
                .orElseThrow(() -> new IllegalArgumentException("Project not found."));
        boolean findingExists = store.findSnapshot(normalizedProjectId)
                .orElseThrow(() -> new IllegalStateException("Analysis snapshot is not ready."))
                .findings().stream()
                .anyMatch(finding -> finding.id().equals(normalizedFindingId));
        if (!findingExists) {
            throw new IllegalArgumentException("Finding not found in the latest snapshot.");
        }

        String normalizedNote = note == null || note.isBlank() ? null : note.strip();
        if (normalizedNote != null && normalizedNote.length() > properties.maxReviewNoteChars()) {
            throw new IllegalArgumentException(
                    "Finding review notes cannot exceed "
                            + properties.maxReviewNoteChars() + " characters."
            );
        }
        FindingReview review = new FindingReview(
                normalizedFindingId,
                status,
                normalizedNote,
                updatedAt,
                expiresAt
        );
        Map<String, FindingReview> reviews = new LinkedHashMap<>(reviews(normalizedProjectId));
        if (status == FindingReviewStatus.OPEN && normalizedNote == null) {
            reviews.remove(normalizedFindingId);
        } else {
            reviews.put(normalizedFindingId, review);
        }
        Map<String, FindingReview> bounded = reviews.values().stream()
                .sorted(Comparator
                        .comparing(FindingReview::updatedAt)
                        .reversed()
                        .thenComparing(FindingReview::findingId))
                .limit(properties.maxStoredReviews())
                .collect(
                        LinkedHashMap::new,
                        (result, item) -> result.put(item.findingId(), item),
                        LinkedHashMap::putAll
                );
        store.saveFindingReviews(new FindingReviewState(
                PersistentStateStore.SCHEMA_VERSION,
                normalizedProjectId,
                bounded
        ));
        return review;
    }

    private String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required.");
        }
        return value.strip();
    }

    public FindingReviewResponse response(FindingReview review) {
        Instant now = clock.instant();
        boolean expired = review.expiredAt(now);
        return new FindingReviewResponse(
                review.findingId(),
                review.status(),
                review.effectiveStatusAt(now),
                review.note(),
                review.updatedAt(),
                review.expiresAt(),
                expired
        );
    }
}
