package com.moxiao.studypilot.plugin;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.ObjectMapper;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SubprocessPluginRuntimeTest {
    @TempDir Path temporary;
    private final ObjectMapper mapper = new ObjectMapper();
    private Path runtimeDir;
    private Path bundle;
    private Path cli;
    private static final Path PROJECT_PYTHON = Path.of("/opt/anaconda3/envs/studypilot-next/bin/python");

    @BeforeEach
    void createRuntimeFixture() throws IOException {
        runtimeDir = Files.createDirectory(temporary.resolve("runtime"));
        bundle = Files.createDirectory(temporary.resolve("bundle with spaces"));
        cli = Files.createDirectories(runtimeDir.resolve("plugin_runtime")).resolve("cli.py");
        Files.createDirectories(bundle.resolve("plugin_runtime"));
        Files.writeString(bundle.resolve("plugin_runtime/cli.py"), "raise RuntimeError('untrusted module')");
    }

    @Test
    void usesOnlyTheAllowlistAndPassesTheRequestViaStdin() throws IOException {
        Files.writeString(cli, """
                import json, os, sys
                print(json.dumps({
                    "status": 201, "body": {
                        "env": dict(os.environ),
                        "request": json.load(sys.stdin),
                        "arguments": sys.argv[1:],
                        "cwd": os.getcwd()
                    }, "headers": {"content-type": "application/json"}, "logs": []
                }))
                """);
        PluginRuntime.Result result = runtime(5).invoke(bundle, request());
        assertThat(result.status()).isEqualTo(201);
        var environment = (tools.jackson.databind.node.ObjectNode) result.body().path("env");
        if (environment.has("LC_CTYPE")) {
            assertThat(environment.remove("LC_CTYPE").asText()).isIn("C.UTF-8", "C.utf8", "UTF-8");
        }
        assertThat(environment).isEqualTo(mapper.valueToTree(Map.of(
                "PATH", "/usr/bin:/bin", "PYTHONNOUSERSITE", "1", "PYTHONDONTWRITEBYTECODE", "1",
                "PYTHONPATH", runtimeDir.toString(), "PYTHONUTF8", "1",
                "STUDYPILOT_PLUGIN_ID", "plugin-1", "STUDYPILOT_PLUGIN_DIR", bundle.toString()
        )));
        assertThat(result.body().path("request")).isEqualTo(mapper.readTree("""
                {"method":"POST","path":"/cards","query":{},"body":{"term":"词语"},
                 "userId":"owner","pluginId":"plugin-1","spaceId":null}
                """));
        assertThat(result.body().path("arguments")).isEqualTo(mapper.readTree(
                mapper.writeValueAsString(new String[] {"invoke", "--bundle-dir", bundle.toString()})));
        assertThat(Path.of(result.body().path("cwd").asText()).toRealPath()).isEqualTo(runtimeDir.toRealPath());
    }

    @Test
    void acceptsStructuredVerificationFailureAndInitializesThroughTheCli() throws IOException {
        Files.writeString(cli, """
                import json, pathlib, sys
                operation, _, bundle = sys.argv[1:]
                if operation == "verify":
                    print(json.dumps({"ok": False, "errors": ["fixture rejected"], "warnings": [], "manifest": None}))
                    sys.exit(1)
                assert operation == "init"
                storage = pathlib.Path(bundle) / "storage"
                storage.mkdir()
                (storage / "plugin.sqlite3").touch()
                print(json.dumps({"status": 200, "body": None, "headers": {}, "logs": []}))
                """);
        PluginRuntime runtime = runtime(5);
        PluginRuntime.Verification result = runtime.verify("plugin-1", bundle);
        assertThat(result.ok()).isFalse();
        assertThat(result.errors()).containsExactly("fixture rejected");
        runtime.initialize("plugin-1", bundle);
        assertThat(bundle.resolve("storage/plugin.sqlite3")).isRegularFile();
    }

    @Test
    void passesSmokeFlagAndDecodesOptionalRuntimeFields() throws IOException {
        Files.writeString(cli, """
                import json, sys
                assert len(sys.argv) == 5 and sys.argv[4] == "--smoke"
                print(json.dumps({
                    "ok": False, "errors": ["fixture rejected"], "warnings": [], "manifest": None,
                    "diagnostics": [{"code": "SMOKE", "file": "backend/handler.py",
                                     "line": None, "message": "fixture rejected", "hint": "Check handler"}],
                    "smoke": {"ran": True, "ok": False, "route": "/cards", "status": 500, "error": "fixture rejected"}
                }))
                sys.exit(1)
                """);
        var result = runtime(5).verify("plugin-1", bundle, true);
        assertThat(result.diagnostics()).containsExactly(new PluginRuntime.Diagnostic(
                "SMOKE", "backend/handler.py", null, "fixture rejected", "Check handler"));
        assertThat(result.smoke()).isEqualTo(new PluginRuntime.Smoke(true, false, "/cards", 500, "fixture rejected"));
    }

    @Test
    void timesOutEvenWhenTheChildDoesNotReadStdin() throws IOException {
        Files.writeString(cli, "import time\nwhile True: time.sleep(30)\n");
        var requestWithLargeBody = new PluginRuntime.Invocation("POST", "/cards", mapper.createObjectNode(),
                mapper.createObjectNode().put("term", "X".repeat(300_000)), "owner", "plugin-1", null);
        assertThatThrownBy(() -> runtime(1).invoke(bundle, requestWithLargeBody))
                .isInstanceOfSatisfying(PluginRuntime.Failure.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT));
    }

    @Test
    void boundsBothOutputStreams() throws IOException {
        for (String stream : new String[]{"stdout", "stderr"}) {
            Files.writeString(cli, "import sys, time\nsys." + stream
                    + ".buffer.write(b'x' * 600_000)\nsys." + stream + ".flush()\ntime.sleep(30)\n");
            assertThatThrownBy(() -> runtime(5).invoke(bundle, request()))
                    .isInstanceOfSatisfying(PluginRuntime.Failure.class, failure -> {
                        assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
                        assertThat(failure.getReason()).contains("512 KiB");
                    });
        }
    }

    @Test
    void rejectsMalformedRuntimeOutput() throws IOException {
        Files.writeString(cli, "print('{\"status\": 200, \"headers\": {}, \"logs\": []} trailing')\n");
        assertThatThrownBy(() -> runtime(5).invoke(bundle, request()))
                .isInstanceOfSatisfying(PluginRuntime.Failure.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY));
    }

    private PluginRuntime.Invocation request() {
        return new PluginRuntime.Invocation("POST", "/cards", mapper.createObjectNode(),
                mapper.createObjectNode().put("term", "词语"), "owner", "plugin-1", null);
    }

    private SubprocessPluginRuntime runtime(long timeoutSeconds) {
        if (Files.isExecutable(PROJECT_PYTHON)) {
            return new SubprocessPluginRuntime(mapper, PROJECT_PYTHON.toString(), runtimeDir.toString(), timeoutSeconds);
        }
        String path = System.getenv().getOrDefault("PATH", "/usr/bin:/bin");
        Path python = Arrays.stream(path.split(File.pathSeparator)).filter(entry -> !entry.isBlank())
                .map(directory -> Path.of(directory, "python3"))
                .filter(Files::isExecutable)
                .findFirst().orElseThrow(() -> new IllegalStateException("Plugin tests require Python 3"));
        return new SubprocessPluginRuntime(mapper, python.toString(), runtimeDir.toString(), timeoutSeconds);
    }
}
