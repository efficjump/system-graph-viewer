package io.systemgraph.viewer.service;

import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalysisContext;
import io.systemgraph.viewer.config.AnalysisProperties;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.FileVisitResult;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class SourcePathPolicy {
    private static final Set<String> EXCLUDED_SEGMENTS = Set.of(
            ".git", ".svn", ".hg", ".idea", ".vscode",
            "node_modules", "target", "build", "dist", "out",
            ".gradle", ".mvn", "coverage", "__pycache__"
    );
    private static final Set<String> SENSITIVE_FILENAMES = Set.of(
            ".env", ".env.local", "id_rsa", "id_ed25519",
            "credentials", "credentials.json", "secrets.yml", "secrets.yaml"
    );
    private static final Set<String> MODULE_DESCRIPTORS = Set.of(
            "pom.xml", "build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts",
            "package.json", "pyproject.toml", "go.mod", "Cargo.toml", "composer.json"
    );

    private final AnalysisProperties properties;
    private final Set<String> includedExtensions;
    private final Set<String> codeExtensions;
    private final GitSourceDiscovery gitSourceDiscovery = new GitSourceDiscovery();

    public SourcePathPolicy(AnalysisProperties properties) {
        this.properties = properties;
        this.includedExtensions = Set.copyOf(properties.includedExtensions());
        this.codeExtensions = Set.copyOf(properties.codeExtensions());
    }

    public Path validateRoot(String requestedPath) {
        if (requestedPath == null || requestedPath.isBlank()) {
            throw new IllegalArgumentException("A source path is required.");
        }
        try {
            Path requested = Path.of(requestedPath).toAbsolutePath().normalize().toRealPath();
            if (!Files.isDirectory(requested, LinkOption.NOFOLLOW_LINKS)) {
                throw new IllegalArgumentException("The source path must be a directory.");
            }
            List<Path> allowedRoots = canonicalAllowedRoots();
            boolean allowed = allowedRoots.stream().anyMatch(requested::startsWith);
            if (!allowed) {
                throw new IllegalArgumentException("The source path is outside the configured analysis roots.");
            }
            return requested;
        } catch (IOException | SecurityException exception) {
            throw new IllegalArgumentException("The source path cannot be read.", exception);
        }
    }

    public SourceAnalysisContext createContext(Path root) {
        List<Path> candidates = gitSourceDiscovery.discover(root)
                .orElseGet(() -> discoverFromFileSystem(root));
        List<Path> eligible = new ArrayList<>();
        for (Path file : candidates) {
            try {
                if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                        && !Files.isSymbolicLink(file)
                        && isInsideRoot(root, file)
                        && !isExcluded(root, file)
                        && hasSupportedExtension(file)
                        && Files.size(file) <= properties.maxFileBytes()) {
                    eligible.add(file);
                }
            } catch (IOException ignored) {
                // Unreadable candidates are skipped and analyzers remain isolated from them.
            }
        }
        List<Path> files = excludeNestedExactCopies(root, excludeShadowSourceTrees(root, eligible)).stream()
                .limit(properties.maxFiles())
                .toList();
        return new SourceAnalysisContext(root, List.copyOf(files), properties.maxFiles(), properties.maxFileBytes());
    }

    /**
     * Removes source-only copies of a real module when their source layout substantially overlaps
     * a same-named module that owns a Maven or Gradle descriptor. This catches unpacked release,
     * handoff, and deployment snapshots without naming any project-specific artifact directory.
     */
    private List<Path> excludeShadowSourceTrees(Path root, List<Path> files) {
        Map<Path, MutableSourceTree> trees = new LinkedHashMap<>();
        for (Path file : files) {
            sourceTree(root, file).ifPresent(tree -> trees
                    .computeIfAbsent(
                            tree.moduleRoot(),
                            ignored -> new MutableSourceTree(
                                    tree.moduleRoot(),
                                    tree.moduleName(),
                                    hasModuleDescriptor(tree.moduleRoot()),
                                    new LinkedHashSet<>()
                            )
                    )
                    .logicalPaths()
                    .add(tree.logicalPath()));
        }
        Map<String, List<MutableSourceTree>> byModuleName = trees.values().stream()
                .collect(Collectors.groupingBy(
                        MutableSourceTree::moduleName,
                        LinkedHashMap::new,
                        Collectors.toList()
                ));
        Set<Path> excludedRoots = new HashSet<>();
        for (List<MutableSourceTree> sameNamedTrees : byModuleName.values()) {
            if (sameNamedTrees.size() < 2) continue;
            Set<String> declaredPaths = sameNamedTrees.stream()
                    .filter(MutableSourceTree::declaredModule)
                    .flatMap(tree -> tree.logicalPaths().stream())
                    .collect(Collectors.toSet());
            if (declaredPaths.isEmpty()) continue;
            for (MutableSourceTree tree : sameNamedTrees) {
                if (tree.declaredModule() || tree.logicalPaths().isEmpty()) continue;
                long overlap = tree.logicalPaths().stream().filter(declaredPaths::contains).count();
                double overlapRatio = overlap / (double) tree.logicalPaths().size();
                if (overlap >= 3 && overlapRatio >= 0.5) {
                    excludedRoots.add(tree.moduleRoot());
                }
            }
        }
        if (excludedRoots.isEmpty()) return List.copyOf(files);
        return files.stream()
                .filter(file -> excludedRoots.stream().noneMatch(file::startsWith))
                .toList();
    }

    private Optional<SourceTreeFile> sourceTree(Path root, Path file) {
        Path relative = root.relativize(file);
        for (int index = 0; index + 2 < relative.getNameCount(); index++) {
            if (!"src".equalsIgnoreCase(relative.getName(index).toString())) continue;
            Path moduleRelative = index == 0 ? Path.of("") : relative.subpath(0, index);
            Path moduleRoot = root.resolve(moduleRelative).normalize();
            String moduleName = moduleRoot.equals(root)
                    ? root.getFileName().toString().toLowerCase(Locale.ROOT)
                    : moduleRoot.getFileName().toString().toLowerCase(Locale.ROOT);
            String logicalPath = relative.subpath(index, relative.getNameCount())
                    .toString()
                    .replace('\\', '/');
            return Optional.of(new SourceTreeFile(moduleRoot, moduleName, logicalPath));
        }
        return Optional.empty();
    }

    /**
     * Removes byte-identical files from an unpacked nested copy when the original repository path
     * is an exact suffix of the longer path. Same-named files in independent modules are retained.
     */
    private List<Path> excludeNestedExactCopies(Path root, List<Path> files) {
        List<Path> ordered = files.stream()
                .sorted(java.util.Comparator
                        .comparingInt((Path file) -> root.relativize(file).getNameCount())
                        .thenComparing(Path::toString))
                .toList();
        Map<FileSignature, List<Path>> acceptedBySignature = new LinkedHashMap<>();
        Set<Path> excluded = new HashSet<>();
        for (Path file : ordered) {
            try {
                FileSignature signature = new FileSignature(
                        file.getFileName().toString().toLowerCase(Locale.ROOT),
                        Files.size(file)
                );
                Path relative = root.relativize(file);
                boolean nestedDuplicate = acceptedBySignature.getOrDefault(signature, List.of()).stream()
                        .anyMatch(original -> relative.endsWith(root.relativize(original))
                                && identical(original, file));
                if (nestedDuplicate) {
                    excluded.add(file);
                } else {
                    acceptedBySignature.computeIfAbsent(signature, ignored -> new ArrayList<>()).add(file);
                }
            } catch (IOException ignored) {
                // Unreadable candidates remain available for analyzer-scoped diagnostics.
            }
        }
        if (excluded.isEmpty()) return List.copyOf(files);
        return files.stream().filter(file -> !excluded.contains(file)).toList();
    }

    private boolean identical(Path first, Path second) {
        try {
            return Files.mismatch(first, second) == -1;
        } catch (IOException ignored) {
            return false;
        }
    }

    private boolean hasModuleDescriptor(Path moduleRoot) {
        return MODULE_DESCRIPTORS.stream()
                .anyMatch(name -> Files.isRegularFile(moduleRoot.resolve(name), LinkOption.NOFOLLOW_LINKS));
    }

    private List<Path> discoverFromFileSystem(Path root) {
        List<Path> files = new ArrayList<>();
        try {
            Files.walkFileTree(root, Set.of(), properties.maxDepth(), new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(
                        Path directory,
                        BasicFileAttributes attributes
                ) {
                    if (!directory.equals(root)
                            && (Files.isSymbolicLink(directory)
                            || !isInsideRoot(root, directory)
                            || isExcluded(root, directory))) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                    if (files.size() >= properties.maxFiles() * 2L) {
                        return FileVisitResult.TERMINATE;
                    }
                    if (attributes.isRegularFile()
                            && !Files.isSymbolicLink(file)
                            && isInsideRoot(root, file)
                            && !isExcluded(root, file)
                            && hasSupportedExtension(file)) {
                        files.add(file);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exception)
                        throws IOException {
                    if (file.equals(root)) {
                        throw exception;
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException exception) {
            throw new IllegalArgumentException("The source directory could not be scanned.", exception);
        }
        return List.copyOf(files);
    }

    public Path resolveDirectory(Path root, String relativePath) {
        Path resolved = resolveWorkspacePath(root, relativePath);
        if (!Files.isDirectory(resolved, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("The workspace path must be a directory.");
        }
        return resolved;
    }

    public Path resolveFile(Path root, String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            throw new IllegalArgumentException("A workspace file path is required.");
        }
        Path resolved = resolveWorkspacePath(root, relativePath);
        if (!Files.isRegularFile(resolved, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("The workspace path must be a file.");
        }
        return resolved;
    }

    public boolean isWorkspaceEntryVisible(Path root, Path path) {
        return !Files.isSymbolicLink(path)
                && isInsideRoot(root, path)
                && !isExcluded(root, path);
    }

    public boolean isAutomaticAssistantContextAllowed(Path root, Path path) {
        if (!isWorkspaceEntryVisible(root, path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        String filename = path.getFileName().toString().toLowerCase(Locale.ROOT);
        int separator = filename.lastIndexOf('.');
        String extension = separator < 0 ? "" : filename.substring(separator + 1);
        return !Set.of("properties", "yml", "yaml", "toml", "ini", "conf").contains(extension);
    }

    public long maxReadableFileBytes() {
        return properties.maxFileBytes();
    }

    public int maxWorkspaceDepth() {
        return properties.maxDepth();
    }

    public int maxWorkspaceEntries() {
        return properties.maxFiles();
    }

    /** Returns whether a discovered artifact represents executable or query source code. */
    public boolean isCodeFile(Path path) {
        return codeExtensions.contains(extension(path));
    }

    /** Returns the normalized extension used by coverage and capability reporting. */
    public String extension(Path path) {
        String filename = path.getFileName().toString();
        int separator = filename.lastIndexOf('.');
        if (separator < 0 || separator == filename.length() - 1) {
            return "";
        }
        return filename.substring(separator + 1).toLowerCase(Locale.ROOT);
    }

    public List<Path> canonicalAllowedRoots() {
        Set<Path> roots = new HashSet<>();
        for (String configured : properties.allowedRoots()) {
            if (configured == null || configured.isBlank()) {
                continue;
            }
            for (String candidate : configured.split(",")) {
                if (candidate.isBlank()) {
                    continue;
                }
                try {
                    roots.add(Path.of(candidate.strip()).toAbsolutePath().normalize().toRealPath());
                } catch (IOException ignored) {
                    // Invalid configured roots are not silently treated as valid paths.
                }
            }
        }
        if (roots.isEmpty()) {
            throw new IllegalStateException("No readable analysis root is configured.");
        }
        return List.copyOf(roots);
    }

    private Path resolveWorkspacePath(Path configuredRoot, String requestedRelativePath) {
        Path root = validateRoot(configuredRoot.toString());
        String portablePath = requestedRelativePath == null
                ? ""
                : requestedRelativePath.strip().replace('\\', '/');
        if (portablePath.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("The workspace path is invalid.");
        }
        if (portablePath.matches("(?i)^[a-z]:/.*")) {
            throw new IllegalArgumentException("Workspace paths must be relative to the project root.");
        }

        Path relative;
        try {
            relative = portablePath.isBlank() ? Path.of("") : Path.of(portablePath);
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("The workspace path is invalid.", exception);
        }
        if (relative.isAbsolute()) {
            throw new IllegalArgumentException("Workspace paths must be relative to the project root.");
        }
        for (Path segment : relative) {
            if ("..".equals(segment.toString())) {
                throw new IllegalArgumentException("Workspace path traversal is not allowed.");
            }
        }
        Path normalized = relative.normalize();
        if (normalized.getNameCount() > properties.maxDepth()) {
            throw new IllegalArgumentException("The workspace path exceeds the configured depth.");
        }
        Path candidate = root.resolve(normalized).normalize();
        if (!candidate.startsWith(root)) {
            throw new IllegalArgumentException("The workspace path is outside the project root.");
        }

        Path current = root;
        for (Path segment : normalized) {
            current = current.resolve(segment);
            if (Files.isSymbolicLink(current)) {
                throw new IllegalArgumentException("Symbolic links cannot be opened from the workspace.");
            }
        }
        if (!Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("The workspace path does not exist.");
        }
        if (!isWorkspaceEntryVisible(root, candidate)) {
            throw new IllegalArgumentException("The workspace path is excluded by the source policy.");
        }
        try {
            Path canonical = candidate.toRealPath();
            if (!canonical.startsWith(root)) {
                throw new IllegalArgumentException("The workspace path is outside the project root.");
            }
            return canonical;
        } catch (IOException | SecurityException exception) {
            throw new IllegalArgumentException("The workspace path cannot be read.", exception);
        }
    }

    private boolean isInsideRoot(Path root, Path file) {
        try {
            return file.toRealPath().startsWith(root);
        } catch (IOException exception) {
            return false;
        }
    }

    private boolean isExcluded(Path root, Path path) {
        if (root.equals(path)) {
            return false;
        }
        Path relative = root.relativize(path);
        for (Path part : relative) {
            if (EXCLUDED_SEGMENTS.contains(part.toString().toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        String filename = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return SENSITIVE_FILENAMES.contains(filename)
                || filename.startsWith(".env.")
                || filename.endsWith(".pem")
                || filename.endsWith(".p12")
                || filename.endsWith(".pfx")
                || filename.endsWith(".jks")
                || filename.endsWith(".key")
                || filename.equals("secret")
                || filename.startsWith("secret.")
                || filename.equals("secrets")
                || filename.startsWith("secrets.")
                || filename.startsWith("credentials.");
    }

    private boolean hasSupportedExtension(Path path) {
        return includedExtensions.contains(extension(path));
    }

    private record SourceTreeFile(Path moduleRoot, String moduleName, String logicalPath) {
    }

    private record MutableSourceTree(
            Path moduleRoot,
            String moduleName,
            boolean declaredModule,
            Set<String> logicalPaths
    ) {
    }

    private record FileSignature(String filename, long size) {
    }

}
