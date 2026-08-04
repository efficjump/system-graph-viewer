package io.systemgraph.viewer.domain;

import io.systemgraph.viewer.analyzer.AnalyzerContracts.AnalysisContribution;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

public final class AnalysisCacheModels {
    private AnalysisCacheModels() {
    }

    public record SourceFileFingerprint(
            String sha256,
            long size,
            long modifiedAtMillis
    ) {
    }

    public record SourceManifest(
            String fingerprint,
            Map<String, SourceFileFingerprint> files
    ) {
        public SourceManifest {
            files = files == null ? Map.of() : Map.copyOf(files);
        }
    }

    public record SourceDelta(
            Set<String> added,
            Set<String> modified,
            Set<String> deleted
    ) {
        public SourceDelta {
            added = added == null ? Set.of() : Set.copyOf(added);
            modified = modified == null ? Set.of() : Set.copyOf(modified);
            deleted = deleted == null ? Set.of() : Set.copyOf(deleted);
        }

        public Set<String> changedPaths() {
            Set<String> changed = new LinkedHashSet<>(added);
            changed.addAll(modified);
            changed.addAll(deleted);
            return Set.copyOf(changed);
        }

        public int changedCount() {
            return added.size() + modified.size() + deleted.size();
        }
    }

    public record CachedAnalyzerResult(
            String analyzerId,
            String analyzerVersion,
            String inputFingerprint,
            boolean detected,
            double confidence,
            String detectionReason,
            AnalysisContribution contribution,
            Instant generatedAt
    ) {
        public CachedAnalyzerResult {
            contribution = contribution == null ? AnalysisContribution.empty() : contribution;
            generatedAt = generatedAt == null ? Instant.EPOCH : generatedAt;
        }
    }

    public record AnalysisCacheState(
            int schemaVersion,
            String projectId,
            String sourcePath,
            SourceManifest manifest,
            Map<String, CachedAnalyzerResult> analyzers,
            Instant generatedAt
    ) {
        public AnalysisCacheState {
            analyzers = analyzers == null ? Map.of() : Map.copyOf(analyzers);
            generatedAt = generatedAt == null ? Instant.EPOCH : generatedAt;
        }
    }
}
