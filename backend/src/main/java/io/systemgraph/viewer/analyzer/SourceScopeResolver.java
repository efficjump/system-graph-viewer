package io.systemgraph.viewer.analyzer;

import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceScope;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Resolves the logical build module and source set that own each analyzed file.
 *
 * <p>The resolver uses build descriptors and the conventional {@code src/<source-set>} topology
 * present in the target itself. It does not depend on repository-specific directory names, so the
 * resulting scope is stable for Maven, Gradle, and mixed multi-module workspaces.</p>
 */
public final class SourceScopeResolver {
    private static final Set<String> BUILD_DESCRIPTORS = Set.of(
            "pom.xml",
            "build.gradle",
            "build.gradle.kts",
            "settings.gradle",
            "settings.gradle.kts"
    );

    private SourceScopeResolver() {
    }

    public static Map<String, SourceScope> resolve(Path root, List<Path> files) {
        Map<String, SourceScope> result = new LinkedHashMap<>();
        if (root == null || files == null) {
            return Map.of();
        }
        for (Path file : files) {
            String relative = portable(root.relativize(file));
            result.put(relative, resolve(root, file));
        }
        return Map.copyOf(result);
    }

    public static SourceScope resolve(Path root, Path file) {
        if (root == null || file == null) {
            return new SourceScope(".", "project");
        }
        Path normalizedRoot = root.toAbsolutePath().normalize();
        Path normalizedFile = file.toAbsolutePath().normalize();
        if (!normalizedFile.startsWith(normalizedRoot)) {
            return new SourceScope(".", "project");
        }

        Path relative = normalizedRoot.relativize(normalizedFile);
        String sourceSet = sourceSet(relative);
        Path moduleRoot = nearestBuildModule(normalizedRoot, normalizedFile.getParent());
        if (moduleRoot == null) {
            moduleRoot = inferredModuleRoot(normalizedRoot, relative);
        }
        String modulePath = moduleRoot == null || moduleRoot.equals(normalizedRoot)
                ? "."
                : portable(normalizedRoot.relativize(moduleRoot));
        return new SourceScope(modulePath, sourceSet);
    }

    private static Path nearestBuildModule(Path root, Path directory) {
        Path current = directory;
        while (current != null && current.startsWith(root)) {
            for (String descriptor : BUILD_DESCRIPTORS) {
                if (Files.isRegularFile(current.resolve(descriptor))) {
                    return current;
                }
            }
            if (current.equals(root)) {
                break;
            }
            current = current.getParent();
        }
        return null;
    }

    private static Path inferredModuleRoot(Path root, Path relative) {
        for (int index = 0; index < relative.getNameCount(); index++) {
            if ("src".equalsIgnoreCase(relative.getName(index).toString())) {
                return index == 0 ? root : root.resolve(relative.subpath(0, index));
            }
        }
        return root;
    }

    private static String sourceSet(Path relative) {
        for (int index = 0; index + 1 < relative.getNameCount(); index++) {
            if ("src".equalsIgnoreCase(relative.getName(index).toString())) {
                return relative.getName(index + 1).toString().toLowerCase(Locale.ROOT);
            }
        }
        return "project";
    }

    private static String portable(Path path) {
        String value = path.toString().replace('\\', '/');
        return value.isBlank() ? "." : value;
    }
}
