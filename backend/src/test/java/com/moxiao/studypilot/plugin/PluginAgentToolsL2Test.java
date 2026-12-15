package com.moxiao.studypilot.plugin;

import com.moxiao.studypilot.agent.tool.AgentToolRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import tools.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PluginAgentToolsL2Test extends PluginApiTestSupport {
    @Autowired AgentToolRegistry registry;

    @Test
    void scopesToolsByOwnerEnabledStatusAndDeclaration() throws Exception {
        assertThat(registry.catalog()).hasSize(50);
        User owner = register();
        User other = register();
        stubSuccessfulVerification();
        ObjectNode request = bundle("l2-cards");
        ((ObjectNode) request.path("manifest")).set("agentTools", mapper.readTree("""
                [{"name":"list_cards","description":"List cards","route":{"method":"GET","path":"/cards"},
                  "inputSchema":{"type":"object"}}]
                """));
        String id = read(install(owner, request).andExpect(status().isCreated())).path("id").asText();
        String endpoint = API + "/agent-tools";
        mvc.perform(get(endpoint).header("Authorization", owner.bearer())).andExpect(jsonPath("$.length()").value(0));
        call(owner, "list_cards").andExpect(status().isNotFound());
        command(owner, API + "/" + id + "/approve").andExpect(status().isOk());
        mvc.perform(get(endpoint).header("Authorization", other.bearer())).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get(endpoint).header("Authorization", owner.bearer()))
                .andExpect(jsonPath("$[0].pluginSlug").value("l2-cards"))
                .andExpect(jsonPath("$[0].name").value("list_cards"));
        call(other, "list_cards").andExpect(status().isNotFound());
        call(owner, "unknown").andExpect(status().isNotFound());
        verify(runtime, never()).invoke(any(), any());
        when(runtime.invoke(any(), any())).thenAnswer(call -> {
            PluginRuntime.Invocation invocation = call.getArgument(1);
            assertThat(invocation.userId()).isEqualTo(owner.id());
            assertThat(invocation.pluginId()).isEqualTo(id);
            assertThat(invocation.method()).isEqualTo("GET");
            assertThat(invocation.path()).isEqualTo("/cards");
            assertThat(invocation.query().path("limit").asInt()).isEqualTo(3);
            assertThat(invocation.body()).isNull();
            assertThat(invocation.spaceId()).isEqualTo("space-1");
            return new PluginRuntime.Result(200, mapper.readTree("[1]"), Map.of(), List.of());
        });
        call(owner, "list_cards").andExpect(status().isOk()).andExpect(jsonPath("$.body[0]").value(1));
        command(owner, API + "/" + id + "/disable").andExpect(status().isOk());
        call(owner, "list_cards").andExpect(status().isNotFound());
    }

    private org.springframework.test.web.servlet.ResultActions call(User user, String name) throws Exception {
        return mvc.perform(post(API + "/agent-tools/l2-cards/" + name + "/invoke")
                .header("Authorization", user.bearer()).contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"arguments":{"limit":3},"spaceId":"space-1"}
                        """));
    }
}
