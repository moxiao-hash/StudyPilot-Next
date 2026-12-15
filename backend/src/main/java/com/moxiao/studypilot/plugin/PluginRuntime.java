package com.moxiao.studypilot.plugin;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public interface PluginRuntime {
    Verification verify(String pluginId, Path bundle);
    default Verification verify(String pluginId, Path bundle, boolean smoke) {
        return verify(pluginId, bundle);
    }
    void initialize(String pluginId, Path bundle);
    Result invoke(Path bundle, Invocation request);

    record Verification(boolean ok, List<String> errors, List<String> warnings, JsonNode manifest,
                        List<Diagnostic> diagnostics, Smoke smoke) {
        public Verification {
            diagnostics = diagnostics == null ? List.of() : diagnostics;
        }

        public Verification(boolean ok, List<String> errors, List<String> warnings, JsonNode manifest) {
            this(ok, errors, warnings, manifest, List.of(), null);
        }

        Report report() {
            return new Report(ok, errors, warnings, diagnostics, smoke);
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Report(boolean ok, List<String> errors, List<String> warnings, List<Diagnostic> diagnostics, Smoke smoke) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Diagnostic(String code, String file, Integer line, String message, String hint) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Smoke(boolean ran, boolean ok, String route, Integer status, String error) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Invocation(String method, String path, JsonNode query, JsonNode body,
                      String userId, String pluginId, String spaceId) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Result(int status, JsonNode body, Map<String, String> headers, List<String> logs) {}

    final class Failure extends ResponseStatusException {
        Failure(HttpStatus status, String reason) {
            super(status, reason);
        }

        Failure(HttpStatus status, String reason, Throwable cause) {
            super(status, reason, cause);
        }
    }
}
