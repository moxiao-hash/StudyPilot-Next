package com.moxiao.studypilot.plugin;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PluginIsolationSecurityTest {
    @TempDir Path temporary;
    private Path root;
    private PluginStorageService storage;

    @BeforeEach
    void configureStorage() {
        root = temporary.resolve("plugins");
        storage = new PluginStorageService(root.toString(), temporary.resolve("examples").toString());
    }

    @Test
    void rejectsTraversalAndAbsolutePathsForEitherIdentifier() throws Exception {
        Path victim = Files.writeString(temporary.resolve("victim"), "protected");
        for (String id : List.of(".", "..", "../victim", "../b/../victim", "a/b", "a\\b",
                "%2e%2e", temporary.toString(), "C:\\temp")) {
            assertThatThrownBy(() -> storage.createBundle(id, "plugin")).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> storage.createBundle("owner", id)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> storage.deleteBundle(id, "plugin")).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> storage.deleteBundle("owner", id)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(root).doesNotExist();
        assertThat(victim).hasContent("protected");
    }

    @Test
    void refusesSymlinkedOwnerAndFrontendAndDeletesNestedLinksWithoutFollowingThem() throws Exception {
        Path outside = Files.createDirectories(temporary.resolve("outside"));
        Path victim = Files.writeString(outside.resolve("index.html"), "protected");
        Files.createDirectories(root);
        Files.createSymbolicLink(root.resolve("fake-owner"), outside);

        assertThatThrownBy(() -> storage.createBundle("fake-owner", "plugin")).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> storage.deleteBundle("fake-owner", "plugin")).isInstanceOf(IOException.class);

        Path bundle = storage.createBundle("owner", "plugin");
        Path other = storage.createBundle("other", "plugin");
        Files.createSymbolicLink(bundle.resolve("frontend"), outside);
        Path database = Files.createDirectories(bundle.resolve("storage")).resolve("plugin.sqlite3");
        Files.writeString(database, "sqlite fixture");
        assertThatThrownBy(() -> storage.readFile(bundle, "frontend/index.html", 1024))
                .isInstanceOf(IOException.class);

        storage.deleteBundle("owner", "plugin");
        storage.deleteBundle("owner", "plugin");
        assertThat(bundle).doesNotExist();
        assertThat(other).isDirectory();
        assertThat(victim).hasContent("protected");
    }

    @Test
    void stagedUninstallCanRestoreTheBundleOrFinishWithoutResidue() throws IOException {
        Path bundle = storage.createBundle("owner", "plugin");
        Path db = Files.createDirectory(bundle.resolve("storage")).resolve("plugin.sqlite3");
        Files.writeString(db, "plugin data");

        Path pending = storage.stageUninstall("owner", "plugin");
        assertThat(bundle).doesNotExist();
        storage.restoreUninstall("owner", "plugin", pending);
        assertThat(db).hasContent("plugin data");

        assertThat(storage.stageUninstall("owner", "plugin")).isEqualTo(pending);
        assertThat(storage.finishUninstall("owner", "plugin")).isTrue();
        assertThat(pending).doesNotExist();
        assertThat(bundle).doesNotExist();
    }

    @Test
    void rejectsTraversalInManifestFrontendEntry() {
        ObjectMapper mapper = new ObjectMapper();
        for (String entry : List.of("frontend/../../index.html", "/frontend/index.html",
                "frontend\\index.html", "frontend/./index.html", "frontend/%2e%2e/index.html")) {
            var manifest = mapper.readTree("""
                    {"schemaVersion":"1.0","slug":"some-plugin","name":"Plugin","version":"1.0.0",
                     "description":"Plugin","pluginType":"FULLSTACK_SANDBOX",
                     "permissions":{"network":"none","storage":"isolated-sqlite"},
                     "backend":{"runtime":"python-sqlite","entry":"backend/handler.py","routes":[]}}
                    """);
            ((tools.jackson.databind.node.ObjectNode) manifest).set("frontend",
                    mapper.createObjectNode().put("mode", "IFRAME_BUNDLE").put("entry", entry));
            assertThatThrownBy(() -> PluginManifest.parse(manifest))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("frontend.entry");
        }
    }

    @Test
    void resolvesExamplesAndRuntimeFromBothRepositoryEntrypoints() throws IOException {
        Path repo = Files.createDirectory(temporary.resolve("repo"));
        Path runtime = Files.createDirectory(repo.resolve("plugin-runtime"));
        Path examples = Files.createDirectory(runtime.resolve("examples"));
        for (Path cwd : List.of(repo, Files.createDirectory(repo.resolve("backend")))) {
            assertThat(PluginStorageService.resolveProjectDirectory(cwd, "plugin-runtime")).isEqualTo(runtime);
            assertThat(PluginStorageService.resolveProjectDirectory(cwd, "plugin-runtime/examples")).isEqualTo(examples);
        }
    }
}
