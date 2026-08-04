package io.systemgraph.viewer.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;

/** Uses the target repository's own ignore rules when Git is available. */
final class GitSourceDiscovery {
    private static final Duration COMMAND_TIMEOUT = Duration.ofSeconds(10);

    Optional<List<Path>> discover(Path requestedRoot) {
        Path root = requestedRoot.toAbsolutePath().normalize();
        Optional<CommandResult> topLevel = run(List.of(
                "git", "-C", root.toString(), "rev-parse", "--show-toplevel"
        ), null);
        if (topLevel.isEmpty() || topLevel.get().exitCode() != 0) {
            return Optional.empty();
        }

        String topLevelText = new String(topLevel.get().stdout(), StandardCharsets.UTF_8).strip();
        if (topLevelText.isBlank()) {
            return Optional.empty();
        }
        Path gitRoot = Path.of(topLevelText).toAbsolutePath().normalize();
        if (!root.startsWith(gitRoot)) {
            return Optional.empty();
        }
        String pathspec = gitRoot.equals(root) ? "." : portable(gitRoot.relativize(root));
        Optional<CommandResult> listed = run(List.of(
                "git", "-C", gitRoot.toString(), "ls-files", "-z",
                "--cached", "--others", "--exclude-standard", "--", pathspec
        ), null);
        if (listed.isEmpty() || listed.get().exitCode() != 0) {
            return Optional.empty();
        }

        List<String> repositoryPaths = nulSeparated(listed.get().stdout());
        if (repositoryPaths.isEmpty()) {
            return Optional.of(List.of());
        }
        Set<String> ignored = ignoredTrackedPaths(gitRoot, repositoryPaths);
        List<Path> result = new ArrayList<>();
        for (String repositoryPath : repositoryPaths) {
            if (ignored.contains(repositoryPath)) {
                continue;
            }
            Path candidate = gitRoot.resolve(repositoryPath).normalize();
            if (candidate.startsWith(root)) {
                result.add(candidate);
            }
        }
        result.sort(Path::compareTo);
        return Optional.of(List.copyOf(result));
    }

    private Set<String> ignoredTrackedPaths(Path gitRoot, List<String> paths) {
        ByteArrayOutputStream input = new ByteArrayOutputStream();
        try {
            for (String path : paths) {
                input.write(path.getBytes(StandardCharsets.UTF_8));
                input.write(0);
            }
        } catch (IOException impossible) {
            return Set.of();
        }
        Optional<CommandResult> checked = run(List.of(
                "git", "-C", gitRoot.toString(), "check-ignore", "--no-index", "-z", "--stdin"
        ), input.toByteArray());
        if (checked.isEmpty() || (checked.get().exitCode() != 0 && checked.get().exitCode() != 1)) {
            return Set.of();
        }
        return Set.copyOf(new LinkedHashSet<>(nulSeparated(checked.get().stdout())));
    }

    private Optional<CommandResult> run(List<String> command, byte[] stdin) {
        Process process = null;
        try {
            process = new ProcessBuilder(command)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            if (stdin != null) {
                process.getOutputStream().write(stdin);
            }
            process.getOutputStream().close();
            Process running = process;
            CompletableFuture<byte[]> output = CompletableFuture.supplyAsync(() -> {
                try {
                    return running.getInputStream().readAllBytes();
                } catch (IOException exception) {
                    throw new CompletionException(exception);
                }
            });
            if (!process.waitFor(COMMAND_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                return Optional.empty();
            }
            return Optional.of(new CommandResult(process.exitValue(), output.join()));
        } catch (IOException exception) {
            return Optional.empty();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (CompletionException exception) {
            return Optional.empty();
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    private List<String> nulSeparated(byte[] bytes) {
        List<String> result = new ArrayList<>();
        int start = 0;
        for (int index = 0; index <= bytes.length; index++) {
            if (index == bytes.length || bytes[index] == 0) {
                if (index > start) {
                    result.add(new String(bytes, start, index - start, StandardCharsets.UTF_8));
                }
                start = index + 1;
            }
        }
        return result;
    }

    private String portable(Path path) {
        return path.toString().replace('\\', '/');
    }

    private record CommandResult(int exitCode, byte[] stdout) {
    }
}
