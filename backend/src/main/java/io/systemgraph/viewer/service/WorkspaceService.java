package io.systemgraph.viewer.service;

import io.systemgraph.viewer.domain.ProjectModels.Project;
import io.systemgraph.viewer.domain.WorkspaceModels.WorkspaceContent;
import io.systemgraph.viewer.domain.WorkspaceModels.WorkspaceEntry;
import io.systemgraph.viewer.domain.WorkspaceModels.WorkspaceEntryType;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import static io.systemgraph.viewer.domain.WorkspaceModels.extensionOf;

@Service
public class WorkspaceService {
    private static final Map<String, String> LANGUAGE_BY_EXTENSION = Map.ofEntries(
            Map.entry("java", "java"),
            Map.entry("kt", "kotlin"),
            Map.entry("kts", "kotlin"),
            Map.entry("groovy", "groovy"),
            Map.entry("scala", "scala"),
            Map.entry("xml", "xml"),
            Map.entry("sql", "sql"),
            Map.entry("gradle", "groovy"),
            Map.entry("properties", "properties"),
            Map.entry("yml", "yaml"),
            Map.entry("yaml", "yaml"),
            Map.entry("json", "json"),
            Map.entry("md", "markdown"),
            Map.entry("markdown", "markdown"),
            Map.entry("txt", "plaintext"),
            Map.entry("ts", "typescript"),
            Map.entry("tsx", "typescript"),
            Map.entry("js", "javascript"),
            Map.entry("jsx", "javascript"),
            Map.entry("mjs", "javascript"),
            Map.entry("cjs", "javascript"),
            Map.entry("css", "css"),
            Map.entry("scss", "scss"),
            Map.entry("sass", "sass"),
            Map.entry("less", "less"),
            Map.entry("html", "html"),
            Map.entry("htm", "html"),
            Map.entry("sh", "shell"),
            Map.entry("bash", "shell"),
            Map.entry("zsh", "shell"),
            Map.entry("py", "python"),
            Map.entry("go", "go"),
            Map.entry("rb", "ruby"),
            Map.entry("php", "php"),
            Map.entry("c", "c"),
            Map.entry("cc", "cpp"),
            Map.entry("cpp", "cpp"),
            Map.entry("cxx", "cpp"),
            Map.entry("h", "c"),
            Map.entry("hpp", "cpp"),
            Map.entry("cs", "csharp"),
            Map.entry("rs", "rust"),
            Map.entry("swift", "swift"),
            Map.entry("toml", "toml"),
            Map.entry("ini", "ini"),
            Map.entry("conf", "plaintext"),
            Map.entry("graphql", "graphql"),
            Map.entry("gql", "graphql"),
            Map.entry("proto", "protobuf"),
            Map.entry("vue", "vue"),
            Map.entry("svelte", "svelte")
    );

    private final ProjectService projectService;
    private final SourcePathPolicy pathPolicy;

    public WorkspaceService(ProjectService projectService, SourcePathPolicy pathPolicy) {
        this.projectService = projectService;
        this.pathPolicy = pathPolicy;
    }

    public List<WorkspaceEntry> list(String projectId, String relativePath) {
        Project project = projectService.find(projectId);
        Path root = pathPolicy.validateRoot(project.sourcePath());
        Path directory = pathPolicy.resolveDirectory(root, relativePath);
        try (Stream<Path> stream = Files.list(directory)) {
            return stream
                    .filter(path -> pathPolicy.isWorkspaceEntryVisible(root, path))
                    .limit(pathPolicy.maxWorkspaceEntries())
                    .map(path -> toEntry(root, path))
                    .sorted(Comparator
                            .comparing((WorkspaceEntry entry) -> entry.type() == WorkspaceEntryType.FILE)
                            .thenComparing(WorkspaceEntry::name, String.CASE_INSENSITIVE_ORDER)
                            .thenComparing(WorkspaceEntry::name))
                    .toList();
        } catch (IOException exception) {
            throw new IllegalArgumentException("The workspace directory could not be read.", exception);
        }
    }

    public WorkspaceContent content(String projectId, String relativePath) {
        Project project = projectService.find(projectId);
        Path root = pathPolicy.validateRoot(project.sourcePath());
        Path file = pathPolicy.resolveFile(root, relativePath);
        int maximum = Math.toIntExact(Math.min(pathPolicy.maxReadableFileBytes(), Integer.MAX_VALUE - 1L));
        FilePrefix prefix = readPrefix(file, maximum);
        boolean truncated = prefix.size() > maximum;
        String content = decodeUtf8(prefix.bytes(), truncated);
        if (looksBinary(content)) {
            throw new IllegalArgumentException("Binary files cannot be opened in the source viewer.");
        }
        String name = file.getFileName().toString();
        return new WorkspaceContent(
                portableRelative(root, file),
                name,
                detectLanguage(name),
                content,
                lineCount(content),
                prefix.size(),
                truncated
        );
    }

    private WorkspaceEntry toEntry(Path root, Path path) {
        boolean directory = Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS);
        String name = path.getFileName().toString();
        return new WorkspaceEntry(
                portableRelative(root, path),
                name,
                directory ? WorkspaceEntryType.DIRECTORY : WorkspaceEntryType.FILE,
                directory ? "" : extensionOf(name),
                directory ? 0 : fileSize(path)
        );
    }

    private FilePrefix readPrefix(Path file, int maximum) {
        try (
                SeekableByteChannel channel = Files.newByteChannel(
                        file,
                        StandardOpenOption.READ,
                        LinkOption.NOFOLLOW_LINKS
                );
                InputStream input = Channels.newInputStream(channel)
        ) {
            return new FilePrefix(input.readNBytes(maximum), channel.size());
        } catch (IOException exception) {
            throw new IllegalArgumentException("The workspace file could not be read.", exception);
        }
    }

    private String decodeUtf8(byte[] bytes, boolean truncated) {
        if (containsNullByte(bytes)) {
            throw new IllegalArgumentException("Binary files cannot be opened in the source viewer.");
        }
        int attempts = truncated ? Math.min(3, bytes.length) : 0;
        for (int trim = 0; trim <= attempts; trim++) {
            try {
                ByteBuffer buffer = ByteBuffer.wrap(bytes, 0, bytes.length - trim);
                return StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(buffer)
                        .toString();
            } catch (CharacterCodingException exception) {
                if (trim == attempts) {
                    throw new IllegalArgumentException(
                            "Only valid UTF-8 text files can be opened in the source viewer."
                    );
                }
            }
        }
        throw new IllegalArgumentException("The workspace file could not be decoded.");
    }

    private boolean containsNullByte(byte[] bytes) {
        for (byte value : bytes) {
            if (value == 0) {
                return true;
            }
        }
        return false;
    }

    private boolean looksBinary(String content) {
        if (content.isEmpty()) {
            return false;
        }
        int controls = 0;
        int inspected = Math.min(content.length(), 8_192);
        for (int index = 0; index < inspected; index++) {
            char value = content.charAt(index);
            if (value < 0x20 && value != '\n' && value != '\r' && value != '\t' && value != '\f') {
                controls++;
            }
        }
        return controls > Math.max(2, inspected / 100);
    }

    private String detectLanguage(String filename) {
        String lower = filename.toLowerCase(Locale.ROOT);
        if (lower.equals("dockerfile") || lower.startsWith("dockerfile.")) {
            return "dockerfile";
        }
        if (lower.equals("makefile") || lower.startsWith("makefile.")) {
            return "makefile";
        }
        if (lower.equals("jenkinsfile")) {
            return "groovy";
        }
        return LANGUAGE_BY_EXTENSION.getOrDefault(extensionOf(filename), "plaintext");
    }

    private String portableRelative(Path root, Path path) {
        return root.relativize(path).toString().replace('\\', '/');
    }

    private long fileSize(Path path) {
        try {
            return Files.size(path);
        } catch (IOException exception) {
            throw new IllegalArgumentException("The workspace entry size could not be read.", exception);
        }
    }

    private int lineCount(String content) {
        if (content.isEmpty()) {
            return 0;
        }
        int count = 1;
        for (int index = 0; index < content.length(); index++) {
            if (content.charAt(index) == '\n') {
                count++;
            }
        }
        return count;
    }

    private record FilePrefix(byte[] bytes, long size) {
    }
}
