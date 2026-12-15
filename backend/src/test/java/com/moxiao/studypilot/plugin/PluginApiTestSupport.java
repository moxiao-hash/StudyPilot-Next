package com.moxiao.studypilot.plugin;

import org.junit.jupiter.api.AfterAll;
import org.springframework.util.FileSystemUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
abstract class PluginApiTestSupport {
    static final String API = "/api/plugins";
    static final Path ROOT = temporaryDirectory();
    static final Path EXAMPLES = temporaryDirectory();

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired PluginAuditLogRepository audits;
    @MockitoBean PluginRuntime runtime;

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry registry) {
        registry.add("studypilot.plugins.storage-root", ROOT::toString);
        registry.add("studypilot.plugins.examples-dir", EXAMPLES::toString);
    }

    @AfterAll
    static void deleteTestDirectories() throws IOException {
        FileSystemUtils.deleteRecursively(ROOT);
        FileSystemUtils.deleteRecursively(EXAMPLES);
    }

    void stubSuccessfulVerification() {
        doAnswer(call -> new PluginRuntime.Verification(true, List.of(), List.of(),
                mapper.readTree(Files.readString(call.<Path>getArgument(1).resolve("manifest.json")))))
                .when(runtime).verify(any(), any());
    }

    ResultActions install(User owner, JsonNode request) throws Exception {
        return mvc.perform(post(API + "/install").header("Authorization", owner.bearer())
                .contentType(MediaType.APPLICATION_JSON).content(request.toString()));
    }

    ResultActions command(User owner, String path) throws Exception {
        return mvc.perform(post(path).header("Authorization", owner.bearer()));
    }

    ResultActions invoke(User owner, String path, String route) throws Exception {
        return mvc.perform(post(path + "/invoke").header("Authorization", owner.bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.createObjectNode().put("method", "GET").put("path", route).toString()));
    }

    ObjectNode bundle(String slug) {
        return (ObjectNode) mapper.readTree("""
                {"manifest":{"schemaVersion":"1.0","slug":"%s","name":"Cards","version":"1.0.0",
                  "description":"Study cards","icon":"🃏","pluginType":"FULLSTACK_SANDBOX",
                  "frontend":{"mode":"IFRAME_BUNDLE","entry":"frontend/index.html"},
                  "backend":{"runtime":"python-sqlite","entry":"backend/handler.py",
                    "routes":[{"method":"GET","path":"/cards","summary":"List cards"}]},
                  "permissions":{"storage":"isolated-sqlite","network":"none"}},
                 "backendCode":"def handle(request, db): pass","frontendHtml":"<h1>Cards</h1>"}
                """.formatted(slug));
    }

    User register() throws Exception {
        JsonNode body = read(mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.createObjectNode().put("email", UUID.randomUUID() + "@example.com")
                        .put("password", "Password123!").put("displayName", "Plugin tester").toString()))
                .andExpect(status().isCreated()));
        return new User(body.path("user").path("id").asText(), "Bearer " + body.path("accessToken").asText());
    }

    JsonNode read(ResultActions actions) throws Exception {
        return mapper.readTree(actions.andReturn().getResponse().getContentAsByteArray());
    }

    static Path temporaryDirectory() {
        try {
            return Files.createTempDirectory("studypilot-plugins-test-");
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    record User(String id, String bearer) {}
}
