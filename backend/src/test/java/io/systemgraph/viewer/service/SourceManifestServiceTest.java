package io.systemgraph.viewer.service;

import io.systemgraph.viewer.analyzer.AnalyzerContracts.SourceAnalysisContext;
import io.systemgraph.viewer.domain.AnalysisCacheModels.SourceManifest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SourceManifestServiceTest {
    @TempDir
    Path root;

    private final SourceManifestService service = new SourceManifestService();

    @Test
    void detectsContentChangesAndInvalidatesOnlyMatchingAnalyzerInputs() throws Exception {
        Path java = root.resolve("src/App.java");
        Path sql = root.resolve("db/schema.sql");
        Files.createDirectories(java.getParent());
        Files.createDirectories(sql.getParent());
        Files.writeString(java, "class App {}\n");
        Files.writeString(sql, "create table app(id int);\n");
        SourceAnalysisContext beforeContext = context(java, sql);
        SourceManifest before = service.create(beforeContext);
        String springBefore = input(before, ".java");
        String sqlBefore = input(before, ".sql");

        Files.writeString(java, "class Api {}\n");
        SourceManifest after = service.create(context(java, sql));

        assertThat(service.diff(before, after).modified()).containsExactly("src/App.java");
        assertThat(input(after, ".java")).isNotEqualTo(springBefore);
        assertThat(input(after, ".sql")).isEqualTo(sqlBefore);
    }

    @Test
    void reportsAddedAndDeletedPaths() throws Exception {
        Path original = root.resolve("original.java");
        Files.writeString(original, "class Original {}\n");
        SourceManifest before = service.create(context(original));

        Files.delete(original);
        Path added = root.resolve("added.java");
        Files.writeString(added, "class Added {}\n");
        SourceManifest after = service.create(context(added));

        assertThat(service.diff(before, after).added()).containsExactly("added.java");
        assertThat(service.diff(before, after).deleted()).containsExactly("original.java");
    }

    private SourceAnalysisContext context(Path... files) {
        return new SourceAnalysisContext(root, List.of(files), 100, 1_000_000);
    }

    private String input(SourceManifest manifest, String suffix) {
        return service.inputFingerprint(
                manifest,
                suffix,
                "1",
                path -> path.endsWith(suffix)
        );
    }
}
