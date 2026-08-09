package io.systemgraph.viewer.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.systemgraph.viewer.config.StateProperties;
import io.systemgraph.viewer.domain.AnalysisCacheModels.AnalysisCacheState;
import io.systemgraph.viewer.domain.GraphModels.AnalysisSnapshot;
import io.systemgraph.viewer.domain.FindingReviewModels.FindingReviewState;
import io.systemgraph.viewer.domain.RelationReviewModels.RelationReviewState;
import io.systemgraph.viewer.domain.ProjectModels.AnalysisRun;
import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.domain.RuntimeEvidenceModels.RuntimeEvidenceState;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Local-only, atomic file storage for projects, snapshots, and incremental analyzer caches.
 * Database credentials are deliberately absent from every persisted record.
 */
@Component
public class PersistentStateStore {
    public static final int SCHEMA_VERSION = 1;
    private static final String INDEX_FILE = "state-index.json";
    private static final String CACHE_FILE = "analysis-cache.json.gz";
    private static final String RUNTIME_EVIDENCE_FILE = "runtime-evidence.json.gz";
    private static final String FINDING_REVIEWS_FILE = "finding-reviews.json.gz";
    private static final String RELATION_REVIEWS_FILE = "relation-reviews.json.gz";

    private final ObjectMapper mapper;
    private final StateProperties properties;
    private final Map<String, AnalysisCacheState> ephemeralCaches = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, RuntimeEvidenceState> memoryRuntimeEvidence = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, FindingReviewState> memoryFindingReviews = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, RelationReviewState> memoryRelationReviews = new java.util.concurrent.ConcurrentHashMap<>();
    private final Queue<String> warnings = new ConcurrentLinkedQueue<>();

    public PersistentStateStore(ObjectMapper mapper, StateProperties properties) {
        this.mapper = mapper;
        this.properties = properties;
        if (properties.enabled()) {
            initializeDirectory();
        }
    }

    public Optional<StateIndex> loadIndex() {
        if (!properties.enabled()) {
            return Optional.empty();
        }
        Path index = properties.directoryPath().resolve(INDEX_FILE);
        if (!Files.isRegularFile(index)) {
            return Optional.empty();
        }
        return read(index, StateIndex.class, false)
                .filter(state -> state.schemaVersion() == SCHEMA_VERSION);
    }

    public synchronized void saveIndex(StateIndex state) {
        if (!properties.enabled()) {
            return;
        }
        write(properties.directoryPath().resolve(INDEX_FILE), state, false);
    }

    public Optional<AnalysisSnapshot> loadSnapshot(String projectId, String snapshotId) {
        if (!properties.enabled() || snapshotId == null || snapshotId.isBlank()) {
            return Optional.empty();
        }
        return read(snapshotPath(projectId, snapshotId), AnalysisSnapshot.class, true);
    }

    public synchronized void saveSnapshot(AnalysisSnapshot snapshot) {
        if (!properties.enabled()) {
            return;
        }
        Path snapshotDirectory = projectDirectory(snapshot.projectId()).resolve("snapshots");
        createDirectories(snapshotDirectory);
        write(snapshotDirectory.resolve(snapshot.id() + ".json.gz"), snapshot, true);
        retainNewest(snapshotDirectory, properties.snapshotRetention());
    }

    public Optional<Set<String>> retainedSnapshotIds(String projectId) {
        if (!properties.enabled()) {
            return Optional.empty();
        }
        Path directory = projectDirectory(projectId).resolve("snapshots");
        if (!Files.isDirectory(directory)) {
            return Optional.empty();
        }
        try (var files = Files.list(directory)) {
            Set<String> retained = files
                    .filter(Files::isRegularFile)
                    .map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith(".json.gz"))
                    .map(name -> name.substring(0, name.length() - ".json.gz".length()))
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
            return Optional.of(retained);
        } catch (IOException exception) {
            warn("Could not inspect retained analysis snapshots.");
            return Optional.empty();
        }
    }

    public Optional<AnalysisCacheState> loadAnalysisCache(String projectId) {
        if (!properties.enabled()) {
            return Optional.ofNullable(ephemeralCaches.get(projectId));
        }
        return read(
                projectDirectory(projectId).resolve(CACHE_FILE),
                AnalysisCacheState.class,
                true
        ).filter(state -> state.schemaVersion() == SCHEMA_VERSION);
    }

    public synchronized void saveAnalysisCache(AnalysisCacheState state) {
        if (!properties.enabled()) {
            ephemeralCaches.put(state.projectId(), state);
            return;
        }
        Path directory = projectDirectory(state.projectId());
        createDirectories(directory);
        write(directory.resolve(CACHE_FILE), state, true);
    }

    public Optional<RuntimeEvidenceState> loadRuntimeEvidence(String projectId) {
        RuntimeEvidenceState cached = memoryRuntimeEvidence.get(projectId);
        if (cached != null) {
            return Optional.of(cached);
        }
        if (!properties.enabled()) {
            return Optional.empty();
        }
        Optional<RuntimeEvidenceState> loaded = read(
                projectDirectory(projectId).resolve(RUNTIME_EVIDENCE_FILE),
                RuntimeEvidenceState.class,
                true
        ).filter(state -> state.schemaVersion() == SCHEMA_VERSION);
        loaded.ifPresent(state -> memoryRuntimeEvidence.put(projectId, state));
        return loaded;
    }

    public synchronized void saveRuntimeEvidence(RuntimeEvidenceState state) {
        memoryRuntimeEvidence.put(state.projectId(), state);
        if (!properties.enabled()) {
            return;
        }
        Path directory = projectDirectory(state.projectId());
        createDirectories(directory);
        write(directory.resolve(RUNTIME_EVIDENCE_FILE), state, true);
    }

    public Optional<FindingReviewState> loadFindingReviews(String projectId) {
        FindingReviewState cached = memoryFindingReviews.get(projectId);
        if (cached != null) {
            return Optional.of(cached);
        }
        if (!properties.enabled()) {
            return Optional.empty();
        }
        Optional<FindingReviewState> loaded = read(
                projectDirectory(projectId).resolve(FINDING_REVIEWS_FILE),
                FindingReviewState.class,
                true
        ).filter(state -> state.schemaVersion() == SCHEMA_VERSION);
        loaded.ifPresent(state -> memoryFindingReviews.put(projectId, state));
        return loaded;
    }

    public synchronized void saveFindingReviews(FindingReviewState state) {
        memoryFindingReviews.put(state.projectId(), state);
        if (!properties.enabled()) {
            return;
        }
        Path directory = projectDirectory(state.projectId());
        createDirectories(directory);
        write(directory.resolve(FINDING_REVIEWS_FILE), state, true);
    }

    public Optional<RelationReviewState> loadRelationReviews(String projectId) {
        RelationReviewState cached = memoryRelationReviews.get(projectId);
        if (cached != null) {
            return Optional.of(cached);
        }
        if (!properties.enabled()) {
            return Optional.empty();
        }
        Optional<RelationReviewState> loaded = read(
                projectDirectory(projectId).resolve(RELATION_REVIEWS_FILE),
                RelationReviewState.class,
                true
        ).filter(state -> state.schemaVersion() == SCHEMA_VERSION);
        loaded.ifPresent(state -> memoryRelationReviews.put(projectId, state));
        return loaded;
    }

    public synchronized void saveRelationReviews(RelationReviewState state) {
        memoryRelationReviews.put(state.projectId(), state);
        if (!properties.enabled()) {
            return;
        }
        Path directory = projectDirectory(state.projectId());
        createDirectories(directory);
        write(directory.resolve(RELATION_REVIEWS_FILE), state, true);
    }

    public synchronized void deleteProject(String projectId) {
        ephemeralCaches.remove(projectId);
        memoryRuntimeEvidence.remove(projectId);
        memoryFindingReviews.remove(projectId);
        memoryRelationReviews.remove(projectId);
        if (!properties.enabled()) {
            return;
        }
        Path directory = projectDirectory(projectId);
        if (!directory.startsWith(properties.directoryPath()) || !Files.exists(directory)) {
            return;
        }
        try (var paths = Files.walk(directory)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException exception) {
                    warn("Could not delete persisted state for project " + projectId + ".");
                }
            });
        } catch (IOException exception) {
            warn("Could not enumerate persisted state for project " + projectId + ".");
        }
    }

    public List<String> drainWarnings() {
        List<String> drained = new ArrayList<>();
        String warning;
        while ((warning = warnings.poll()) != null) {
            drained.add(warning);
        }
        return List.copyOf(drained);
    }

    public boolean incrementalEnabled() {
        return properties.incrementalEnabled();
    }

    private void initializeDirectory() {
        createDirectories(properties.directoryPath());
        setDirectoryPermissions(properties.directoryPath());
    }

    private Path projectDirectory(String projectId) {
        return properties.directoryPath().resolve("projects").resolve(stableKey(projectId));
    }

    private Path snapshotPath(String projectId, String snapshotId) {
        return projectDirectory(projectId)
                .resolve("snapshots")
                .resolve(snapshotId + ".json.gz");
    }

    private <T> Optional<T> read(Path path, Class<T> type, boolean compressed) {
        if (!Files.isRegularFile(path)) {
            return Optional.empty();
        }
        try {
            long storedSize = Files.size(path);
            if (storedSize > properties.maxStateFileBytes()) {
                throw new IOException("Persisted state file exceeds the configured size limit.");
            }
            try (InputStream file = Files.newInputStream(path);
                 InputStream decoded = compressed ? new GZIPInputStream(file) : file;
                 InputStream bounded = new BoundedInputStream(decoded, properties.maxStateFileBytes())) {
                return Optional.of(mapper.readValue(bounded, type));
            }
        } catch (IOException | RuntimeException exception) {
            warn("Could not restore local state file " + path.getFileName() + ".");
            return Optional.empty();
        }
    }

    private void write(Path target, Object value, boolean compressed) {
        try {
            byte[] json = mapper.writeValueAsBytes(value);
            if (json.length > properties.maxStateFileBytes()) {
                throw new IOException("Persisted state payload exceeds the configured size limit.");
            }
            byte[] payload = compressed ? gzip(json) : json;
            createDirectories(target.getParent());
            Path temporary = Files.createTempFile(target.getParent(), target.getFileName().toString(), ".tmp");
            try {
                Files.write(temporary, payload);
                setFilePermissions(temporary);
                atomicReplace(temporary, target);
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException | RuntimeException exception) {
            warn("Could not persist local state file " + target.getFileName() + ".");
        }
    }

    private byte[] gzip(byte[] json) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(output)) {
            gzip.write(json);
        }
        return output.toByteArray();
    }

    private void atomicReplace(Path source, Path target) throws IOException {
        try {
            Files.move(
                    source,
                    target,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
            );
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void retainNewest(Path directory, int retention) {
        try (var files = Files.list(directory)) {
            List<Path> snapshots = files
                    .filter(Files::isRegularFile)
                    .sorted(Comparator.comparing(this::lastModified)
                            .thenComparing(path -> path.getFileName().toString())
                            .reversed())
                    .toList();
            snapshots.stream().skip(retention).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException exception) {
                    warn("Could not prune old analysis snapshot " + path.getFileName() + ".");
                }
            });
        } catch (IOException exception) {
            warn("Could not inspect snapshot retention state.");
        }
    }

    private Instant lastModified(Path path) {
        try {
            return Files.getLastModifiedTime(path).toInstant();
        } catch (IOException exception) {
            return Instant.EPOCH;
        }
    }

    private String stableKey(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
    }

    private void createDirectories(Path directory) {
        try {
            Files.createDirectories(directory);
            setDirectoryPermissions(directory);
        } catch (IOException | SecurityException exception) {
            warn("Could not prepare the local state directory.");
        }
    }

    private void setDirectoryPermissions(Path directory) {
        try {
            Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"));
        } catch (IOException | UnsupportedOperationException ignored) {
            // Non-POSIX file systems retain their platform defaults.
        }
    }

    private void setFilePermissions(Path file) {
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        } catch (IOException | UnsupportedOperationException ignored) {
            // Non-POSIX file systems retain their platform defaults.
        }
    }

    private void warn(String message) {
        warnings.add(message);
    }

    public record StateIndex(
            int schemaVersion,
            List<Project> projects,
            List<AnalysisRun> runs,
            Map<String, String> latestSnapshotIds,
            Map<String, String> snapshotProjectIds
    ) {
        public StateIndex {
            projects = projects == null ? List.of() : List.copyOf(projects);
            runs = runs == null ? List.of() : List.copyOf(runs);
            latestSnapshotIds = latestSnapshotIds == null ? Map.of() : Map.copyOf(latestSnapshotIds);
            snapshotProjectIds = snapshotProjectIds == null ? Map.of() : Map.copyOf(snapshotProjectIds);
        }

        public static StateIndex empty() {
            return new StateIndex(SCHEMA_VERSION, List.of(), List.of(), Map.of(), Map.of());
        }
    }

    private static final class BoundedInputStream extends FilterInputStream {
        private final long limit;
        private long consumed;

        private BoundedInputStream(InputStream input, long limit) {
            super(input);
            this.limit = limit;
        }

        @Override
        public int read() throws IOException {
            int value = super.read();
            if (value >= 0) {
                account(1);
            }
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int read = super.read(buffer, offset, length);
            if (read > 0) {
                account(read);
            }
            return read;
        }

        private void account(int bytes) throws IOException {
            consumed += bytes;
            if (consumed > limit) {
                throw new IOException("Persisted state expands beyond the configured size limit.");
            }
        }
    }
}
