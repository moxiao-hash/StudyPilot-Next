package com.moxiao.studypilot.plugin;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import tools.jackson.databind.node.ObjectNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PluginCreatorApiTest extends PluginApiTestSupport {
    @Test
    void discoversTopicsAndReturnsOnlyOwnedSource() throws Exception {
        User owner = register();
        User other = register();
        stubSuccessfulVerification();
        String id = read(install(owner, bundle("creator-owned")).andExpect(status().isCreated())).path("id").asText();
        mvc.perform(get(API + "/inspect/list").header("Authorization", owner.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.installedPlugins[0].id").value(id))
                .andExpect(jsonPath("$.templates.length()").value(2));
        var schema = read(query(owner, "manifest.v1").andExpect(status().isOk())).path("schema");
        assertThat(schema.path("properties").has("agentTools")).isTrue();
        Path canonicalSchema = Path.of("../contracts/plugins/plugin-manifest.v1.schema.json");
        if (Files.isRegularFile(canonicalSchema)) {
            assertThat(schema).isEqualTo(mapper.readTree(Files.readString(canonicalSchema)));
        }
        for (String key : List.of("manifest.v1", "python-db-api", "frontend-bridge-sdk",
                "external-embed-rules", "agent-tools-l2")) {
            query(owner, key).andExpect(status().isOk()).andExpect(jsonPath("$.topic").value(key));
        }
        for (String key : List.of(id, "creator-owned")) {
            query(owner, "plugin:" + key).andExpect(status().isOk())
                    .andExpect(jsonPath("$.backendCode").value("def handle(request, db): pass"));
            query(other, "plugin:" + key).andExpect(status().isNotFound());
        }
        query(owner, "missing").andExpect(status().isNotFound());
    }

    @Test
    void verifiesAndDeletesScratchBundleAndReturnsSmokeDiagnostics() throws Exception {
        User owner = register();
        Path[] scratch = new Path[1];
        when(runtime.verify(anyString(), any(), eq(true))).thenAnswer(call -> {
            scratch[0] = call.getArgument(1);
            assertThat(scratch[0].resolve("manifest.json")).exists();
            return new PluginRuntime.Verification(false, List.of("SQL error"), List.of(), null,
                    List.of(new PluginRuntime.Diagnostic("SQL", "schema.sql", 3, "SQL error", "Fix SQL")),
                    new PluginRuntime.Smoke(true, false, "/cards", 500, "SQL error"));
        });
        mvc.perform(post(API + "/verify").header("Authorization", owner.bearer())
                .contentType(MediaType.APPLICATION_JSON).content(bundle("scratch-plugin").put("smoke", true).toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ok").value(false))
                .andExpect(jsonPath("$.diagnostics[0].line").value(3))
                .andExpect(jsonPath("$.smoke.route").value("/cards"));
        assertThat(scratch[0]).doesNotExist();
        mvc.perform(post(API + "/verify").header("Authorization", owner.bearer())
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.diagnostics[0].file").value("manifest.json"));
        mvc.perform(get(API).header("Authorization", owner.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void inspectsAndInstallsPomodoroFromConfiguredExamples() throws Exception {
        User owner = register();
        stubSuccessfulVerification();
        Path example = EXAMPLES.resolve("pomodoro-timer");
        Files.createDirectories(example.resolve("frontend"));
        Files.createDirectories(example.resolve("backend"));
        ObjectNode request = bundle("pomodoro-timer");
        Files.writeString(example.resolve("manifest.json"), request.path("manifest").toString());
        Files.writeString(example.resolve("frontend/index.html"), request.path("frontendHtml").asText());
        Files.writeString(example.resolve("backend/handler.py"), request.path("backendCode").asText());
        query(owner, "template:pomodoro-timer").andExpect(status().isOk())
                .andExpect(jsonPath("$.manifest.slug").value("pomodoro-timer"));
        command(owner, API + "/install-example/pomodoro-timer").andExpect(status().isCreated())
                .andExpect(jsonPath("$.slug").value("pomodoro-timer"));
    }

    private org.springframework.test.web.servlet.ResultActions query(User user, String topic) throws Exception {
        return mvc.perform(get(API + "/inspect/query").param("topic", topic).header("Authorization", user.bearer()));
    }
}
