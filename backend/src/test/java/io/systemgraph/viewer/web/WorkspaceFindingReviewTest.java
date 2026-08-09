package io.systemgraph.viewer.web;

import io.systemgraph.viewer.config.FindingProperties;
import io.systemgraph.viewer.config.SensitiveDataProperties;
import io.systemgraph.viewer.domain.FindingReviewModels.FindingReview;
import io.systemgraph.viewer.domain.FindingReviewModels.FindingReviewState;
import io.systemgraph.viewer.domain.FindingReviewModels.FindingReviewStatus;
import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.GraphModels.AnalysisStatus;
import io.systemgraph.viewer.domain.GraphModels.Coverage;
import io.systemgraph.viewer.domain.GraphModels.Finding;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.repository.PersistentStateStore;
import io.systemgraph.viewer.repository.ProjectStore;
import io.systemgraph.viewer.service.FindingReviewService;
import io.systemgraph.viewer.service.FlowProfileFactory;
import io.systemgraph.viewer.service.GraphQueryService;
import io.systemgraph.viewer.service.NodePresentationFactory;
import io.systemgraph.viewer.service.SensitiveColumnClassifier;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class WorkspaceFindingReviewTest {
    @Test
    void exposesStoredAndEffectiveFindingStatusAfterASuppressionExpires() {
        String projectId = "project-review-expiry";
        String findingId = "finding:stable-review";
        Instant generatedAt = Instant.parse("2026-08-09T00:00:00Z");
        Finding finding = new Finding(
                findingId,
                "medium",
                "architecture",
                "Reviewable dependency",
                "The dependency needs review.",
                List.of("node:a", "node:b"),
                List.of(),
                "Confirm whether the dependency is still required."
        );
        AnalysisSnapshot snapshot = new AnalysisSnapshot(
                "snapshot-review-expiry",
                projectId,
                AnalysisStatus.COMPLETED,
                generatedAt,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(finding),
                new Coverage(1, 1, 0, 0, 0, 1, 1, 0, 100),
                List.of(),
                List.of()
        );
        Project project = new Project(
                projectId,
                "Review fixture",
                "fixture",
                "/fixture",
                List.of(),
                generatedAt,
                "completed",
                100,
                0,
                0,
                List.of()
        );
        ProjectStore store = new ProjectStore();
        store.save(project, null);
        store.saveSnapshot(snapshot);
        Instant reviewedAt = Instant.parse("2026-08-01T00:00:00Z");
        Instant expiredAt = Instant.parse("2026-08-02T00:00:00Z");
        store.saveFindingReviews(new FindingReviewState(
                PersistentStateStore.SCHEMA_VERSION,
                projectId,
                Map.of(findingId, new FindingReview(
                        findingId,
                        FindingReviewStatus.SUPPRESSED,
                        "Temporary migration exception.",
                        reviewedAt,
                        expiredAt
                ))
        ));
        FindingReviewService reviewService = new FindingReviewService(
                store,
                FindingProperties.defaults()
        );
        FlowProfileFactory profiles = new FlowProfileFactory();
        WorkspaceViewFactory factory = new WorkspaceViewFactory(
                new GraphQueryService(),
                new SensitiveColumnClassifier(new SensitiveDataProperties(List.of(), List.of())),
                profiles,
                new NodePresentationFactory(profiles),
                reviewService,
                null
        );

        WorkspaceViewFactory.FindingView view = factory.create(project, snapshot, List.of())
                .findings()
                .getFirst();

        assertThat(view.status()).isEqualTo("open");
        assertThat(view.reviewStatus()).isEqualTo("suppressed");
        assertThat(view.reviewExpired()).isTrue();
        assertThat(view.reviewNote()).isEqualTo("Temporary migration exception.");
        assertThat(view.reviewExpiresAt()).isEqualTo(expiredAt);
        assertThat(view.affectedNodeIds()).containsExactly("node:a", "node:b");
        assertThat(view.recommendation()).isNotBlank();
    }
}
