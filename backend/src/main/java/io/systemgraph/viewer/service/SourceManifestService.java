package io.systemgraph.viewer.service;

import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalysisContext;
import io.systemgraph.viewer.domain.AnalysisCacheModels.SourceDelta;
import io.systemgraph.viewer.domain.AnalysisCacheModels.SourceFileFingerprint;
import io.systemgraph.viewer.domain.AnalysisCacheModels.SourceManifest;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

@Service
public class SourceManifestService {
    public SourceManifest create(SourceAnalysisContext context) {
        Map<String, SourceFileFingerprint> files = new LinkedHashMap<>();
        context.files().stream()
                .sorted()
                .forEach(file -> files.put(context.relative(file), fingerprint(file)));
        return new SourceManifest(manifestFingerprint(files), files);
    }

    public String inputFingerprint(
            SourceManifest manifest,
            String analyzerId,
            String analyzerVersion,
            Predicate<String> acceptsRelativePath
    ) {
        MessageDigest digest = digest();
        update(digest, analyzerId);
        update(digest, analyzerVersion);
        manifest.files().entrySet().stream()
                .filter(entry -> acceptsRelativePath.test(entry.getKey()))
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> {
                    update(digest, entry.getKey());
                    update(digest, entry.getValue().sha256());
                });
        return HexFormat.of().formatHex(digest.digest());
    }

    public SourceDelta diff(SourceManifest previous, SourceManifest current) {
        if (previous == null) {
            return new SourceDelta(current.files().keySet(), Set.of(), Set.of());
        }
        Set<String> added = new LinkedHashSet<>();
        Set<String> modified = new LinkedHashSet<>();
        Set<String> deleted = new LinkedHashSet<>();
        current.files().forEach((path, fingerprint) -> {
            SourceFileFingerprint old = previous.files().get(path);
            if (old == null) {
                added.add(path);
            } else if (!old.sha256().equals(fingerprint.sha256())) {
                modified.add(path);
            }
        });
        previous.files().keySet().stream()
                .filter(path -> !current.files().containsKey(path))
                .forEach(deleted::add);
        return new SourceDelta(added, modified, deleted);
    }

    public SourceAnalysisContext select(
            SourceAnalysisContext context,
            Predicate<Path> accepts
    ) {
        List<Path> files = context.files().stream().filter(accepts).toList();
        Map<String, io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceScope> scopes =
                new LinkedHashMap<>();
        files.forEach(file -> scopes.put(context.relative(file), context.scope(file)));
        return new SourceAnalysisContext(
                context.root(),
                files,
                context.maxFiles(),
                context.maxFileBytes(),
                scopes
        );
    }

    private SourceFileFingerprint fingerprint(Path file) {
        try {
            MessageDigest digest = digest();
            try (InputStream input = Files.newInputStream(file)) {
                byte[] buffer = new byte[16_384];
                int read;
                while ((read = input.read(buffer)) >= 0) {
                    if (read > 0) {
                        digest.update(buffer, 0, read);
                    }
                }
            }
            return new SourceFileFingerprint(
                    HexFormat.of().formatHex(digest.digest()),
                    Files.size(file),
                    Files.getLastModifiedTime(file).toMillis()
            );
        } catch (IOException exception) {
            throw new IllegalArgumentException("Could not fingerprint source file " + file, exception);
        }
    }

    private String manifestFingerprint(Map<String, SourceFileFingerprint> files) {
        MessageDigest digest = digest();
        files.forEach((path, fingerprint) -> {
            update(digest, path);
            update(digest, fingerprint.sha256());
        });
        return HexFormat.of().formatHex(digest.digest());
    }

    private MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
    }

    private void update(MessageDigest digest, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        digest.update((byte) (bytes.length >>> 24));
        digest.update((byte) (bytes.length >>> 16));
        digest.update((byte) (bytes.length >>> 8));
        digest.update((byte) bytes.length);
        digest.update(bytes);
    }
}
