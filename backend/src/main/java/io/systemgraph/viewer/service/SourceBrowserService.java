package io.systemgraph.viewer.service;

import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;

@Service
public class SourceBrowserService {
    private final SourcePathPolicy pathPolicy;

    public SourceBrowserService(SourcePathPolicy pathPolicy) {
        this.pathPolicy = pathPolicy;
    }

    public List<SourceRoot> roots() {
        return pathPolicy.canonicalAllowedRoots().stream()
                .sorted(Comparator.comparing(Path::toString, String.CASE_INSENSITIVE_ORDER))
                .map(root -> new SourceRoot(rootId(root), rootLabel(root)))
                .toList();
    }

    public SourceDirectory browse(String requestedRootId, String relativePath) {
        Path root = findRoot(requestedRootId);
        Path directory = resolveDirectory(requestedRootId, relativePath);
        int entryLimit = pathPolicy.maxWorkspaceEntries();
        List<Path> candidates;
        try (var stream = Files.list(directory)) {
            candidates = stream
                    .filter(path -> Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS))
                    .filter(path -> !isHidden(path))
                    .filter(path -> pathPolicy.isWorkspaceEntryVisible(root, path))
                    .sorted(Comparator.comparing(
                            path -> path.getFileName().toString(),
                            String.CASE_INSENSITIVE_ORDER
                    ))
                    .limit((long) entryLimit + 1L)
                    .toList();
        } catch (IOException | SecurityException exception) {
            throw new IllegalArgumentException("The source directory could not be browsed.", exception);
        }

        boolean truncated = candidates.size() > entryLimit;
        List<SourceDirectoryEntry> entries = candidates.stream()
                .limit(entryLimit)
                .map(path -> new SourceDirectoryEntry(
                        portable(root.relativize(path)),
                        path.getFileName().toString()
                ))
                .toList();
        String selectedRelativePath = portable(root.relativize(directory));
        return new SourceDirectory(
                requestedRootId,
                rootLabel(root),
                selectedRelativePath,
                entries,
                truncated
        );
    }

    public Path resolveDirectory(String requestedRootId, String relativePath) {
        return pathPolicy.resolveDirectory(findRoot(requestedRootId), relativePath);
    }

    private Path findRoot(String requestedRootId) {
        if (requestedRootId == null || requestedRootId.isBlank()) {
            throw new IllegalArgumentException("A source root is required.");
        }
        return pathPolicy.canonicalAllowedRoots().stream()
                .filter(root -> rootId(root).equals(requestedRootId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("The source root is not available."));
    }

    private String rootId(Path root) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(root.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available.", exception);
        }
    }

    private String rootLabel(Path root) {
        Path filename = root.getFileName();
        return filename == null ? "Source root" : filename.toString();
    }

    private boolean isHidden(Path path) {
        try {
            return Files.isHidden(path);
        } catch (IOException | SecurityException exception) {
            return true;
        }
    }

    private String portable(Path path) {
        return path.toString().replace('\\', '/');
    }

    public record SourceRoot(String id, String name) {
    }

    public record SourceDirectoryEntry(String path, String name) {
    }

    public record SourceDirectory(
            String rootId,
            String rootName,
            String path,
            List<SourceDirectoryEntry> entries,
            boolean truncated
    ) {
        public SourceDirectory {
            entries = entries == null ? List.of() : List.copyOf(entries);
        }
    }
}
