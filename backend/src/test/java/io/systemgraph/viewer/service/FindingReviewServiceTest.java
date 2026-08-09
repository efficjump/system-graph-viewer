package io.systemgraph.viewer.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.systemgraph.viewer.config.FindingProperties;
import io.systemgraph.viewer.config.StateProperties;
import io.systemgraph.viewer.domain.FindingReviewModels.FindingReviewStatus;
import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.GraphModels.AnalysisStatus;
import io.systemgraph.viewer.domain.GraphModels.Finding;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.repository.ProjectStore;
import io.systemgraph.viewer.repository.PersistentStateStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FindingReviewServiceTest {
    private static final String PROJECT_ID = "project-1";
    private static final String FINDING_ID = "finding:cycle:orders";
    private static final Instant NOW = Instant.parse("2026-08-09T12:00:00Z");

    private ProjectStore store;

    @TempDir
    Path stateDirectory;

    @BeforeEach
    void setUp() {
        store = new ProjectStore();
        store.save(new Project(
                PROJECT_ID,
                "Fixture",
                "Finding review fixture",
                "/fixture",
                List.of(),
                NOW,
                "completed",
                100,
                2,
                1,
                List.of()
        ), null);
        store.saveSnapshot(new AnalysisSnapshot(
                "snapshot-1",
                PROJECT_ID,
                AnalysisStatus.COMPLETED,
                NOW,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(new Finding(
                        FINDING_ID,
                        "high",
                        "architecture",
                        "Cycle",
                        "A cycle was detected.",
                        List.of(),
                        List.of(),
                        "Break the cycle."
                )),
                null,
                List.of(),
                List.of()
        ));
    }

    @Test
    void preservesTheStoredDecisionAndReopensItWhenTheReviewExpires() {
        FindingReviewService service = serviceAt(NOW);
        Instant expiry = NOW.plusSeconds(3_600);

        var stored = service.update(
                PROJECT_ID,
                FINDING_ID,
                FindingReviewStatus.SUPPRESSED,
                "Accepted until the migration is complete.",
                expiry
        );

        assertThat(service.response(stored)).satisfies(response -> {
            assertThat(response.status()).isEqualTo(FindingReviewStatus.SUPPRESSED);
            assertThat(response.effectiveStatus()).isEqualTo(FindingReviewStatus.SUPPRESSED);
            assertThat(response.expired()).isFalse();
            assertThat(response.expiresAt()).isEqualTo(expiry);
        });

        FindingReviewService afterExpiry = serviceAt(expiry.plusSeconds(1));
        assertThat(afterExpiry.response(afterExpiry.review(PROJECT_ID, FINDING_ID)))
                .satisfies(response -> {
                    assertThat(response.status()).isEqualTo(FindingReviewStatus.SUPPRESSED);
                    assertThat(response.effectiveStatus()).isEqualTo(FindingReviewStatus.OPEN);
                    assertThat(response.expired()).isTrue();
                    assertThat(response.note()).contains("migration");
                });
    }

    @Test
    void supportsAcknowledgementResolutionAndExplicitReopen() {
        FindingReviewService service = serviceAt(NOW);

        service.update(
                PROJECT_ID,
                FINDING_ID,
                FindingReviewStatus.ACKNOWLEDGED,
                "Triaged by the platform team.",
                null
        );
        assertThat(service.review(PROJECT_ID, FINDING_ID).status())
                .isEqualTo(FindingReviewStatus.ACKNOWLEDGED);

        service.update(
                PROJECT_ID,
                FINDING_ID,
                FindingReviewStatus.RESOLVED,
                "Dependency removed.",
                null
        );
        assertThat(service.review(PROJECT_ID, FINDING_ID).status())
                .isEqualTo(FindingReviewStatus.RESOLVED);

        service.update(PROJECT_ID, FINDING_ID, FindingReviewStatus.OPEN, null, null);
        assertThat(store.findFindingReviews(PROJECT_ID).orElseThrow().reviews())
                .doesNotContainKey(FINDING_ID);
        assertThat(service.review(PROJECT_ID, FINDING_ID).status())
                .isEqualTo(FindingReviewStatus.OPEN);
    }

    @Test
    void rejectsInvalidExpiryAndUnknownFindings() {
        FindingReviewService service = serviceAt(NOW);

        assertThatThrownBy(() -> service.update(
                PROJECT_ID,
                FINDING_ID,
                FindingReviewStatus.ACKNOWLEDGED,
                null,
                NOW
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("future");

        assertThatThrownBy(() -> service.update(
                PROJECT_ID,
                "finding:missing",
                FindingReviewStatus.RESOLVED,
                null,
                null
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("latest snapshot");
    }

    @Test
    void preservesAStableFindingReviewAcrossReanalysisAndProcessRestart() {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        StateProperties stateProperties = new StateProperties(
                true,
                stateDirectory.toString(),
                true,
                5,
                8_000_000
        );
        ProjectStore firstStore = new ProjectStore(
                new PersistentStateStore(mapper, stateProperties)
        );
        firstStore.save(project(), null);
        firstStore.saveSnapshot(snapshot("snapshot-before", NOW));
        FindingReviewService firstService = new FindingReviewService(
                firstStore,
                FindingProperties.defaults(),
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
        firstService.update(
                PROJECT_ID,
                FINDING_ID,
                FindingReviewStatus.RESOLVED,
                "The dependency was removed.",
                null
        );

        firstStore.saveSnapshot(snapshot("snapshot-after", NOW.plusSeconds(60)));
        ProjectStore restoredStore = new ProjectStore(
                new PersistentStateStore(mapper, stateProperties)
        );
        FindingReviewService restoredService = new FindingReviewService(
                restoredStore,
                FindingProperties.defaults(),
                Clock.fixed(NOW.plusSeconds(120), ZoneOffset.UTC)
        );

        assertThat(restoredStore.findSnapshot(PROJECT_ID)).map(AnalysisSnapshot::id)
                .contains("snapshot-after");
        assertThat(restoredService.review(PROJECT_ID, FINDING_ID)).satisfies(review -> {
            assertThat(review.status()).isEqualTo(FindingReviewStatus.RESOLVED);
            assertThat(review.note()).isEqualTo("The dependency was removed.");
        });
    }

    private Project project() {
        return new Project(
                PROJECT_ID,
                "Fixture",
                "Finding review fixture",
                "/fixture",
                List.of(),
                NOW,
                "completed",
                100,
                2,
                1,
                List.of()
        );
    }

    private AnalysisSnapshot snapshot(String id, Instant generatedAt) {
        return new AnalysisSnapshot(
                id,
                PROJECT_ID,
                AnalysisStatus.COMPLETED,
                generatedAt,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(new Finding(
                        FINDING_ID,
                        "high",
                        "architecture",
                        "Cycle",
                        "A cycle was detected.",
                        List.of(),
                        List.of(),
                        "Break the cycle."
                )),
                null,
                List.of(),
                List.of()
        );
    }

    private FindingReviewService serviceAt(Instant instant) {
        return new FindingReviewService(
                store,
                FindingProperties.defaults(),
                Clock.fixed(instant, ZoneOffset.UTC)
        );
    }
}
