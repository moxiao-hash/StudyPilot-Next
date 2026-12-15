package com.moxiao.studypilot.plugin;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.ObjectNode;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PluginAtomicUpdateRollbackTest extends PluginApiTestSupport {
    @Autowired PluginService plugins;
    @Autowired TransactionTemplate transactions;
    @Test
    void rejectedUpdateKeepsEnabledPackageAndAcceptedUpdatePreservesStorage() throws Exception {
        User owner = register();
        User other = register();
        stubSuccessfulVerification();
        ObjectNode input = bundle("update-cards");
        String id = read(install(owner, input).andExpect(status().isCreated())).path("id").asText();
        String endpoint = API + "/" + id;
        command(owner, endpoint + "/approve").andExpect(status().isOk());
        Path bundle = ROOT.resolve(owner.id()).resolve(id);
        Path data = Files.createDirectories(bundle.resolve("storage")).resolve("plugin.sqlite3");
        Files.writeString(data, "existing data");
        String original = Files.readString(bundle.resolve("manifest.json"));

        ((ObjectNode) input.path("manifest")).put("version", "2.0.0");
        input.put("frontendHtml", "<h1>Updated</h1>");
        doReturn(new PluginRuntime.Verification(false, List.of("invalid handler"), List.of(), null,
                List.of(new PluginRuntime.Diagnostic("AST", "backend/handler.py", 1, "invalid handler", "Fix handler")), null))
                .when(runtime).verify(anyString(), any());
        update(other, endpoint, input).andExpect(status().isNotFound());
        update(owner, endpoint, input).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.diagnostics[0].hint").value("Fix handler"));
        assertThat(Files.readString(bundle.resolve("manifest.json"))).isEqualTo(original);
        assertThat(Files.readString(data)).isEqualTo("existing data");
        mvc.perform(get(endpoint).header("Authorization", owner.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ENABLED"));
        mvc.perform(get(endpoint + "/frontend").header("Authorization", owner.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.html").value("<h1>Cards</h1>"));

        stubSuccessfulVerification();
        update(owner, endpoint, input).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.version").value("2.0.0"))
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.approvedAt").doesNotExist())
                .andExpect(jsonPath("$.auditLogs[0].action").value("UPDATE"));
        assertThat(Files.readString(data)).isEqualTo("existing data");
        assertThat(Files.readString(bundle.resolve("frontend/index.html"))).isEqualTo("<h1>Updated</h1>");
    }

    @Test
    void restoresSnapshotWhenDatabaseTransactionRollsBackAfterPublication() throws Exception {
        User owner = register();
        stubSuccessfulVerification();
        ObjectNode input = bundle("transaction-cards");
        String id = read(install(owner, input).andExpect(status().isCreated())).path("id").asText();
        String endpoint = API + "/" + id;
        command(owner, endpoint + "/approve").andExpect(status().isOk());
        Path bundle = ROOT.resolve(owner.id()).resolve(id);
        Path data = Files.createDirectories(bundle.resolve("storage")).resolve("plugin.sqlite3");
        Files.writeString(data, "existing data");
        ObjectNode manifest = (ObjectNode) input.path("manifest");
        manifest.put("version", "2.0.0");

        transactions.executeWithoutResult(transaction -> {
            var view = plugins.update(owner.id(), id, () -> new PluginDtos.InstallRequest(
                    manifest, null, input.path("backendCode").asText(), "<h1>Updated</h1>"));
            assertThat(view.status()).isEqualTo(PluginDtos.Status.PENDING_APPROVAL);
            assertThat(bundle.resolve("frontend/index.html")).hasContent("<h1>Updated</h1>");
            transaction.setRollbackOnly();
        });

        mvc.perform(get(endpoint).header("Authorization", owner.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ENABLED"))
                .andExpect(jsonPath("$.version").value("1.0.0"))
                .andExpect(jsonPath("$.auditLogs[?(@.action == 'UPDATE')]").isEmpty());
        assertThat(bundle.resolve("frontend/index.html")).hasContent("<h1>Cards</h1>");
        assertThat(data).hasContent("existing data");
        try (var files = Files.list(bundle.getParent())) {
            assertThat(files.toList()).containsExactly(bundle);
        }
    }

    private org.springframework.test.web.servlet.ResultActions update(User user, String endpoint, ObjectNode input)
            throws Exception {
        return mvc.perform(put(endpoint).header("Authorization", user.bearer())
                .contentType(MediaType.APPLICATION_JSON).content(input.toString()));
    }
}
