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
    void initialize(String pluginId, Path bundle);
    Result invoke(Path bundle, Invocation request);

    record Verification(boolean ok, List<String> errors, List<String> warnings, JsonNode manifest) {}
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
