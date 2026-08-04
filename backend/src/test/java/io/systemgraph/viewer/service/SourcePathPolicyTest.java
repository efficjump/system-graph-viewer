package io.systemgraph.viewer.service;

import io.systemgraph.viewer.config.AnalysisProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SourcePathPolicyTest {
    @TempDir
    Path allowed;

    @TempDir
    Path outside;

    @Test
    void onlyDiscoversSupportedNonSensitiveFilesInsideAllowedRoot() throws IOException {
        Files.createDirectories(allowed.resolve("src"));
        Files.createDirectories(allowed.resolve(".git"));
        Files.createDirectories(allowed.resolve("node_modules"));
        Files.writeString(allowed.resolve("src/App.java"), "class App {}");
        Files.writeString(allowed.resolve("src/app.ts"), "export const app = true");
        Files.writeString(allowed.resolve("src/mapper.xml"), "<mapper/>");
        Files.writeString(allowed.resolve("src/.env"), "PASSWORD=secret");
        Files.writeString(allowed.resolve(".git/config"), "ignored");
        Files.writeString(allowed.resolve("node_modules/package.json"), "{}");

        SourcePathPolicy policy = new SourcePathPolicy(new AnalysisProperties(
                List.of(allowed.toString()), 100, 4096, 10, ""
        ));

        var context = policy.createContext(policy.validateRoot(allowed.toString()));

        assertThat(context.files())
                .extracting(path -> context.root().relativize(path).toString())
                .containsExactlyInAnyOrder("src/App.java", "src/app.ts", "src/mapper.xml");
        assertThat(policy.isCodeFile(allowed.resolve("src/app.ts"))).isTrue();
    }

    @Test
    void rejectsAReadableDirectoryOutsideTheAllowlist() {
        SourcePathPolicy policy = new SourcePathPolicy(new AnalysisProperties(
                List.of(allowed.toString()), 100, 4096, 10, ""
        ));

        assertThatThrownBy(() -> policy.validateRoot(outside.toString()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("outside");
    }

    @Test
    void resolvesOnlyRelativeNonSymlinkWorkspacePaths() throws IOException {
        Files.createDirectories(allowed.resolve("src"));
        Files.writeString(allowed.resolve("src/SecretService.java"), "class SecretService {}");
        Files.writeString(outside.resolve("outside.java"), "class Outside {}");
        Files.createSymbolicLink(allowed.resolve("src/escape.java"), outside.resolve("outside.java"));
        Files.createSymbolicLink(allowed.resolve("src/escape-directory"), outside);
        SourcePathPolicy policy = new SourcePathPolicy(new AnalysisProperties(
                List.of(allowed.toString()), 100, 4096, 10, ""
        ));
        Path root = policy.validateRoot(allowed.toString());

        assertThat(policy.resolveFile(root, "src/SecretService.java"))
                .isEqualTo(allowed.resolve("src/SecretService.java").toRealPath());
        assertThatThrownBy(() -> policy.resolveFile(root, "../outside.java"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("traversal");
        assertThatThrownBy(() -> policy.resolveFile(root, "src/../src/SecretService.java"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("traversal");
        assertThatThrownBy(() -> policy.resolveFile(root, outside.resolve("outside.java").toString()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("relative");
        assertThatThrownBy(() -> policy.resolveFile(root, "C:\\Windows\\system.ini"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("relative");
        assertThatThrownBy(() -> policy.resolveFile(root, "src/escape.java"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Symbolic");
        assertThatThrownBy(() -> policy.resolveDirectory(root, "src/escape-directory"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Symbolic");
        assertThat(policy.isWorkspaceEntryVisible(root, allowed.resolve("src/escape-directory")))
                .isFalse();
    }

    @Test
    void keepsOrdinarySecretNamedTypesButExcludesCredentialFiles() throws IOException {
        Files.createDirectories(allowed.resolve("src"));
        Path ordinarySource = allowed.resolve("src/SecretService.java");
        Path credentialFile = allowed.resolve("src/secrets.yaml");
        Files.writeString(ordinarySource, "class SecretService {}");
        Files.writeString(credentialFile, "token: should-not-be-read");
        SourcePathPolicy policy = new SourcePathPolicy(new AnalysisProperties(
                List.of(allowed.toString()), 100, 4096, 10, ""
        ));
        Path root = policy.validateRoot(allowed.toString());

        assertThat(policy.isWorkspaceEntryVisible(root, ordinarySource)).isTrue();
        assertThat(policy.isWorkspaceEntryVisible(root, credentialFile)).isFalse();
    }

    @Test
    void honorsRepositoryIgnoreRulesEvenForPreviouslyTrackedBuildOutput() throws Exception {
        Path source = allowed.resolve("src/main/java/App.java");
        Path generated = allowed.resolve("generated/App.java");
        Files.createDirectories(source.getParent());
        Files.createDirectories(generated.getParent());
        Files.writeString(source, "class App {}");
        Files.writeString(generated, "class GeneratedApp {}");
        Files.writeString(allowed.resolve(".gitignore"), "generated/\n");
        assumeGitAvailable();
        runGit("init", "-q");
        runGit("add", "src/main/java/App.java");
        runGit("add", "-f", "generated/App.java");
        SourcePathPolicy policy = new SourcePathPolicy(new AnalysisProperties(
                List.of(allowed.toString()), 100, 4096, 10, ""
        ));

        var context = policy.createContext(policy.validateRoot(allowed.toString()));

        assertThat(context.files())
                .extracting(path -> context.relative(path))
                .containsExactly("src/main/java/App.java");
    }

    @Test
    void excludesStructurallyOverlappingSourceOnlyCopiesOfDeclaredModules() throws IOException {
        Path declaredModule = allowed.resolve("services/orders");
        Path shadowCopy = allowed.resolve("release/files/orders");
        Path distinctExample = allowed.resolve("examples/orders");
        Files.createDirectories(declaredModule.resolve("src/main/java/sample"));
        Files.createDirectories(declaredModule.resolve("src/main/resources/mapper"));
        Files.createDirectories(shadowCopy.resolve("src/main/java/sample"));
        Files.createDirectories(shadowCopy.resolve("src/main/resources/mapper"));
        Files.createDirectories(distinctExample.resolve("src/main/java/example"));
        Files.createDirectories(allowed.resolve("database"));
        Files.createDirectories(allowed.resolve("release/files/database"));
        Files.writeString(declaredModule.resolve("build.gradle"), "plugins { id 'java' }");
        Files.writeString(declaredModule.resolve("src/main/java/sample/OrderService.java"), "class CurrentOrderService {}");
        Files.writeString(declaredModule.resolve("src/main/java/sample/OrderMapper.java"), "interface CurrentOrderMapper {}");
        Files.writeString(declaredModule.resolve("src/main/resources/mapper/OrderMapper.xml"), "<mapper namespace=\"current\"/>");
        Files.writeString(shadowCopy.resolve("src/main/java/sample/OrderService.java"), "class ReleasedOrderService {}");
        Files.writeString(shadowCopy.resolve("src/main/java/sample/OrderMapper.java"), "interface ReleasedOrderMapper {}");
        Files.writeString(shadowCopy.resolve("src/main/resources/mapper/OrderMapper.xml"), "<mapper namespace=\"released\"/>");
        Files.writeString(distinctExample.resolve("src/main/java/example/Demo.java"), "class Demo {}");
        Files.writeString(allowed.resolve("database/migration.sql"), "CREATE TABLE example (id BIGINT);");
        Files.writeString(allowed.resolve("release/files/database/migration.sql"), "CREATE TABLE example (id BIGINT);");
        Files.writeString(allowed.resolve("release/files/database/seed.sql"), "INSERT INTO example VALUES (1);");
        SourcePathPolicy policy = new SourcePathPolicy(new AnalysisProperties(
                List.of(allowed.toString()), 100, 4096, 20, ""
        ));

        var context = policy.createContext(policy.validateRoot(allowed.toString()));

        assertThat(context.files())
                .extracting(context::relative)
                .contains(
                        "services/orders/src/main/java/sample/OrderService.java",
                        "services/orders/src/main/java/sample/OrderMapper.java",
                        "services/orders/src/main/resources/mapper/OrderMapper.xml",
                        "examples/orders/src/main/java/example/Demo.java",
                        "database/migration.sql",
                        "release/files/database/seed.sql"
                )
                .noneMatch(path -> path.startsWith("release/files/orders/")
                        || path.equals("release/files/database/migration.sql"));
    }

    @Test
    void recognizesWebPackageRootsWhenRemovingNestedSourceSnapshots() throws IOException {
        Path webModule = allowed.resolve("frontend");
        Path deployedSnapshot = allowed.resolve("release/files/frontend");
        for (String path : List.of("src/api/orders.ts", "src/api/users.ts", "src/pages/Orders.tsx")) {
            Files.createDirectories(webModule.resolve(path).getParent());
            Files.createDirectories(deployedSnapshot.resolve(path).getParent());
            Files.writeString(webModule.resolve(path), "export const current = true;");
            Files.writeString(deployedSnapshot.resolve(path), "export const released = true;");
        }
        Files.writeString(webModule.resolve("package.json"), "{\"name\":\"frontend\"}");
        SourcePathPolicy policy = new SourcePathPolicy(new AnalysisProperties(
                List.of(allowed.toString()), 100, 4096, 20, ""
        ));

        var context = policy.createContext(policy.validateRoot(allowed.toString()));

        assertThat(context.files())
                .extracting(context::relative)
                .contains("frontend/src/api/orders.ts", "frontend/src/api/users.ts", "frontend/src/pages/Orders.tsx")
                .noneMatch(path -> path.startsWith("release/files/frontend/"));
    }

    private void assumeGitAvailable() throws Exception {
        Process process = new ProcessBuilder("git", "--version").start();
        org.junit.jupiter.api.Assumptions.assumeTrue(process.waitFor(3, TimeUnit.SECONDS));
        org.junit.jupiter.api.Assumptions.assumeTrue(process.exitValue() == 0);
    }

    private void runGit(String... arguments) throws Exception {
        List<String> command = new java.util.ArrayList<>();
        command.add("git");
        command.add("-C");
        command.add(allowed.toString());
        command.addAll(List.of(arguments));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        assertThat(process.waitFor(5, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).isZero();
    }
}
