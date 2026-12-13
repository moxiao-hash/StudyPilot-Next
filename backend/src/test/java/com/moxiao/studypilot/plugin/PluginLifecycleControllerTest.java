package com.moxiao.studypilot.plugin;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.util.FileSystemUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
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
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class PluginLifecycleControllerTest {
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

    @Test
    void requiresAuthenticationAndExposesCoreCapabilities() throws Exception {
        mvc.perform(get(API)).andExpect(status().isUnauthorized());
        mvc.perform(get(API + "/core-capabilities")).andExpect(status().isUnauthorized());
        mvc.perform(post(API + "/install").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());

        User owner = register();
        mvc.perform(get(API + "/core-capabilities").header("Authorization", owner.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].id").isNotEmpty());
    }

    @Test
    void ownerApprovesInvokesDisablesEnablesAndUninstalls() throws Exception {
        User owner = register();
        stubSuccessfulVerification();
        doAnswer(call -> {
            Path bundle = call.getArgument(1);
            Files.createDirectories(bundle.resolve("storage"));
            Files.writeString(bundle.resolve("storage/plugin.sqlite3"), "fixture");
            return null;
        }).when(runtime).initialize(any(), any());
        when(runtime.invoke(any(), any())).thenAnswer(call -> {
            PluginRuntime.Invocation request = call.getArgument(1);
            assertThat(request.userId()).isEqualTo(owner.id());
            assertThat(request.method()).isEqualTo("GET");
            return new PluginRuntime.Result(200, mapper.readTree("[1]"), Map.of(), List.of());
        });

        String id = read(install(owner, bundle("flash-cards")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))).path("id").asText();
        String endpoint = API + "/" + id;
        Path bundleDir = ROOT.resolve(owner.id()).resolve(id);
        assertThat(bundleDir.resolve("manifest.json")).exists();
        assertThat(bundleDir.resolve("storage/plugin.sqlite3")).doesNotExist();

        mvc.perform(get(endpoint + "/frontend").header("Authorization", owner.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.html").value("<h1>Cards</h1>"));
        command(owner, endpoint + "/enable").andExpect(status().isConflict());
        invoke(owner, endpoint, "/cards").andExpect(status().isForbidden());
        verify(runtime, never()).invoke(any(), any());

        command(owner, endpoint + "/approve").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ENABLED"))
                .andExpect(jsonPath("$.approvedAt").isNotEmpty());
        assertThat(bundleDir.resolve("storage/plugin.sqlite3")).exists();
        invoke(owner, endpoint, "/cards/extra").andExpect(status().isForbidden());
        verify(runtime, never()).invoke(any(), any());
        invoke(owner, endpoint, "/cards").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(200)).andExpect(jsonPath("$.body[0]").value(1));

        command(owner, endpoint + "/disable").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DISABLED"));
        mvc.perform(get(endpoint + "/frontend").header("Authorization", owner.bearer()))
                .andExpect(status().isForbidden());
        command(owner, endpoint + "/enable").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ENABLED"));
        mvc.perform(get(endpoint).header("Authorization", owner.bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.auditLogs[?(@.action == 'INVOKE' && @.status == 'DENIED')]", hasSize(2)));
        mvc.perform(delete(endpoint).header("Authorization", owner.bearer())).andExpect(status().isNoContent());
        assertThat(bundleDir).doesNotExist();
        mvc.perform(get(endpoint).header("Authorization", owner.bearer())).andExpect(status().isNotFound());
        assertThat(audits.findByOwnerIdAndPluginIdOrderByCreatedAtDescIdDesc(owner.id(), id))
                .anyMatch(log -> log.action == PluginDtos.Action.UNINSTALL && log.status == PluginDtos.AuditStatus.SUCCESS);
    }

    @Test
    void scopesAllPluginOperationsToOwner() throws Exception {
        User owner = register();
        User other = register();
        stubSuccessfulVerification();
        String id = read(install(owner, bundle("same-slug")).andExpect(status().isCreated())).path("id").asText();
        String endpoint = API + "/" + id;

        mvc.perform(get(API).header("Authorization", other.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        for (String path : List.of(endpoint, endpoint + "/frontend")) {
            mvc.perform(get(path).header("Authorization", other.bearer())).andExpect(status().isNotFound());
        }
        for (String path : List.of("approve", "enable", "disable")) {
            command(other, endpoint + "/" + path).andExpect(status().isNotFound());
        }
        invoke(other, endpoint, "/cards").andExpect(status().isNotFound());
        mvc.perform(post(endpoint + "/invoke").header("Authorization", other.bearer())
                .contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isNotFound());
        mvc.perform(delete(endpoint).header("Authorization", other.bearer())).andExpect(status().isNotFound());
        install(owner, bundle("same-slug")).andExpect(status().isConflict());
        String otherId = read(install(other, bundle("same-slug")).andExpect(status().isCreated())).path("id").asText();
        assertThat(otherId).isNotEqualTo(id);
        assertThat(ROOT.resolve(owner.id()).resolve(id)).exists();
        assertThat(ROOT.resolve(other.id()).resolve(otherId)).exists();
    }

    @Test
    void rejectsMalformedRequestsAndPersistsVerificationFailure() throws Exception {
        User owner = register();
        install(owner, mapper.createObjectNode()).andExpect(status().isBadRequest());
        mvc.perform(post(API + "/install").header("Authorization", owner.bearer())
                .contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest());
        ObjectNode missingPermissions = bundle("broken-fields");
        ((ObjectNode) missingPermissions.path("manifest")).remove("permissions");
        install(owner, missingPermissions).andExpect(status().isBadRequest());
        when(runtime.verify(any(), any())).thenReturn(new PluginRuntime.Verification(
                false, List.of("static verification failed"), List.of(), null));

        String id = read(install(owner, bundle("broken-plugin")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.auditLogs[?(@.action == 'VERIFY_FAILED')]", hasSize(1))))
                .path("id").asText();
        command(owner, API + "/" + id + "/approve").andExpect(status().isConflict());
        command(owner, API + "/" + id + "/enable").andExpect(status().isConflict());
        invoke(owner, API + "/" + id, "/cards").andExpect(status().isForbidden());
        verify(runtime, never()).initialize(any(), any());
    }

    @Test
    void runtimeFailureRollsBackInstallAndApprovalCanBeRetried() throws Exception {
        User owner = register();
        when(runtime.verify(any(), any())).thenThrow(new PluginRuntime.Failure(
                HttpStatus.GATEWAY_TIMEOUT, "fixture timeout"));
        install(owner, bundle("retry-plugin")).andExpect(status().isGatewayTimeout());
        try (var entries = Files.list(ROOT.resolve(owner.id()))) {
            assertThat(entries.count()).isZero();
        }
        mvc.perform(get(API).header("Authorization", owner.bearer()))
                .andExpect(jsonPath("$.length()").value(0));

        org.mockito.Mockito.reset(runtime);
        stubSuccessfulVerification();
        String id = read(install(owner, bundle("retry-plugin")).andExpect(status().isCreated())).path("id").asText();
        String endpoint = API + "/" + id;
        doThrow(new PluginRuntime.Failure(HttpStatus.BAD_GATEWAY, "fixture init error"))
                .doNothing().when(runtime).initialize(any(), any());
        command(owner, endpoint + "/approve").andExpect(status().isBadGateway());
        mvc.perform(get(endpoint).header("Authorization", owner.bearer()))
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.auditLogs[?(@.action == 'APPROVE' && @.status == 'FAILURE')]", hasSize(1)));
        command(owner, endpoint + "/approve").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ENABLED"));
    }

    @Test
    void installsAnAllowlistedExampleFromConfiguredDirectory() throws Exception {
        User owner = register();
        stubSuccessfulVerification();
        Path example = EXAMPLES.resolve("vocab-flashcards");
        Files.createDirectories(example.resolve("frontend"));
        Files.createDirectories(example.resolve("backend"));
        ObjectNode request = bundle("vocab-flashcards");
        Files.writeString(example.resolve("manifest.json"), request.path("manifest").toString());
        Files.writeString(example.resolve("frontend/index.html"), request.path("frontendHtml").asText());
        Files.writeString(example.resolve("backend/handler.py"), request.path("backendCode").asText());

        command(owner, API + "/install-example/unknown").andExpect(status().isNotFound());
        command(owner, API + "/install-example/vocab-flashcards").andExpect(status().isCreated())
                .andExpect(jsonPath("$.slug").value("vocab-flashcards"))
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"));
    }

    @Test
    void externalEmbedRequiresHttpsAndNeverCallsBackend() throws Exception {
        User owner = register();
        stubSuccessfulVerification();
        ObjectNode request = (ObjectNode) mapper.readTree("""
                {"manifest":{"schemaVersion":"1.0","slug":"external-console","name":"Console",
                  "version":"1.0.0","description":"Console plugin","pluginType":"EXTERNAL_EMBED",
                  "frontend":{"mode":"EXTERNAL_EMBED","externalUrl":"http://example.com"},
                  "permissions":{"network":"embed-only","storage":"none"}}}
                """);
        install(owner, request).andExpect(status().isBadRequest());
        ((ObjectNode) request.path("manifest").path("frontend")).put("externalUrl", "https://example.com");
        String id = read(install(owner, request).andExpect(status().isCreated())
                .andExpect(jsonPath("$.icon").value("🧩"))).path("id").asText();
        String endpoint = API + "/" + id;
        mvc.perform(get(endpoint + "/frontend").header("Authorization", owner.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("EXTERNAL_EMBED"))
                .andExpect(jsonPath("$.externalUrl").value("https://example.com"));
        command(owner, endpoint + "/approve").andExpect(status().isOk());
        invoke(owner, endpoint, "/cards").andExpect(status().isForbidden());
        verify(runtime, never()).initialize(any(), any());
        verify(runtime, never()).invoke(any(), any());
    }

    private void stubSuccessfulVerification() {
        when(runtime.verify(any(), any())).thenAnswer(call -> new PluginRuntime.Verification(
                true, List.of(), List.of(), mapper.readTree(Files.readString(
                        call.<Path>getArgument(1).resolve("manifest.json")))));
    }

    private ResultActions install(User owner, JsonNode request) throws Exception {
        return mvc.perform(post(API + "/install").header("Authorization", owner.bearer())
                .contentType(MediaType.APPLICATION_JSON).content(request.toString()));
    }

    private ResultActions command(User owner, String path) throws Exception {
        return mvc.perform(post(path).header("Authorization", owner.bearer()));
    }

    private ResultActions invoke(User owner, String path, String route) throws Exception {
        return mvc.perform(post(path + "/invoke").header("Authorization", owner.bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.createObjectNode().put("method", "GET").put("path", route).toString()));
    }

    private ObjectNode bundle(String slug) {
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

    private User register() throws Exception {
        JsonNode body = read(mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.createObjectNode().put("email", UUID.randomUUID() + "@example.com")
                        .put("password", "Password123!").put("displayName", "Plugin tester").toString()))
                .andExpect(status().isCreated()));
        return new User(body.path("user").path("id").asText(), "Bearer " + body.path("accessToken").asText());
    }

    private JsonNode read(ResultActions actions) throws Exception {
        return mapper.readTree(actions.andReturn().getResponse().getContentAsByteArray());
    }

    private static Path temporaryDirectory() {
        try {
            return Files.createTempDirectory("studypilot-plugins-test-");
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private record User(String id, String bearer) {}
}
