package com.moxiao.studypilot.courseimport;

import com.moxiao.studypilot.agent.application.AgentGatewayService;
import com.moxiao.studypilot.roadmap.application.RoadmapCatalogImporter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class CourseImportWorkflowTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired RoadmapCatalogImporter catalog;
    @MockitoBean AgentGatewayService gateway;

    @Test
    void persistsPreviewConfirmsOnceAndGeneratesLaterStagesOnDemand() throws Exception {
        String token = register();
        String other = register();
        catalog.importCatalog();
        send(post("/api/roadmap-enrollments"), token,
                "{\"roadmapCode\":\"studypilot-java-ai\",\"templateVersion\":2}", 201);
        JsonNode builtinMap = send(get("/api/roadmaps/current/map"), token, null, 200);
        JsonNode builtin = send(get("/api/learning-spaces/current"), token, null, 200);
        String builtinId = text(builtin, "id");
        when(gateway.post(eq("/internal/course-imports/preview"), any(), anyString()))
                .thenReturn(upstream(HttpStatus.OK, """
                        {"sourceMode":"AUTO_DISCOVERY","sources":[{"id":"s1","sourceType":"BILIBILI","title":"Rust","url":"https://www.bilibili.com/video/BV1abcdefghj","bvid":"BV1abcdefghj","selected":true,"summary":"Cargo notes"},
                                     {"id":"s2","sourceType":"WEB","title":"Reference","url":"https://example.org/rust","selected":true}],
                         "outline":{"title":"Rust route","stages":[
                           {"code":"S2","order":2,"title":"Async","modules":[{"code":"M2","order":1,"title":"Async module","nodes":[
                             {"code":"N2","order":1,"title":"Futures","sourceIds":["s1"]},
                             {"code":"N3","order":2,"title":"Tasks","sourceIds":["s2"]}]}]},
                           {"code":"S1","order":1,"title":"Basics","modules":[{"code":"M1","order":1,"title":"Basics module","nodes":[
                             {"code":"N1","order":1,"title":"Cargo","sourceIds":["s1"],"videoResources":[{"bvid":"BV1abcdefghj","page":1,"title":"Cargo"}]}]}]}]},
                         "warnings":["sample warning"]}
                        """));
        when(gateway.post(eq("/internal/course-imports/generate-content"), any(), anyString()))
                .thenAnswer(call -> {
                    JsonNode request = call.getArgument(1);
                    if (text(request, "nodeTitle").equals("Futures")) {
                        return upstream(HttpStatus.BAD_GATEWAY, "{}");
                    }
                    return upstream(HttpStatus.OK, "{\"lectureMarkdown\":\"# Lecture\"}");
                });
        String imports = "/api/course-imports";
        send(post(imports + "/preview"), other, "{\"topic\":\"Rust\",\"spaceId\":\"" + builtinId + "\"}", 404);
        JsonNode preview = send(post(imports + "/preview"), token, "{\"topic\":\"Rust\"}", 201);
        String url = imports + "/" + text(preview, "importId");
        assertThat(text(preview, "spaceId")).isEqualTo(builtinId);
        assertThat(text(preview, "status")).isEqualTo("WAITING_CONFIRMATION");
        assertThat(send(get(url), token, null, 200)).isEqualTo(preview);
        assertThat(send(get(imports), token, null, 200).get(0)).isEqualTo(preview);
        send(get(url), other, null, 404);
        send(post(url + "/confirm"), other, "{}", 404);
        send(post(url + "/confirm"), token, "{\"createNewSpaceIfBuiltin\":false}", 409);
        JsonNode confirmed = send(post(url + "/confirm"), token, "{\"selectedSourceIds\":[\"s1\"]}", 200);
        assertThat(send(post(url + "/confirm"), token, "{}", 200)).isEqualTo(confirmed);
        assertThat(confirmed.get("stage1ReadyNodeCount").asInt()).isEqualTo(1);
        assertThat(confirmed.get("pendingNodeCount").asInt()).isEqualTo(2);
        assertThat(confirmed.get("importedMaterialCount").asInt()).isEqualTo(1);
        String targetSpace = text(confirmed, "spaceId");
        assertThat(targetSpace).isNotEqualTo(builtinId);
        JsonNode current = send(get("/api/learning-spaces/current"), token, null, 200);
        assertThat(text(current, "id")).isEqualTo(targetSpace);
        assertThat(text(current, "spaceType")).isEqualTo("CUSTOM");
        send(post("/api/roadmap-enrollments"), other,
                "{\"roadmapCode\":\"import-" + text(confirmed, "templateId") + "\",\"templateVersion\":1}", 404);
        send(get(imports).param("spaceId", targetSpace), other, null, 404);
        JsonNode materialList = send(get("/api/materials").param("spaceId", targetSpace), token, null, 200);
        assertThat(materialList.values()).anySatisfy(material ->
                assertThat(text(material, "sourceUrl")).isEqualTo("https://www.bilibili.com/video/BV1abcdefghj"));
        assertThat(materialList.values()).noneSatisfy(material ->
                assertThat(text(material, "sourceUrl")).isEqualTo("https://example.org/rust"));
        assertThat(text(send(get(url), token, null, 200), "status")).isEqualTo("CONFIRMED");
        assertThat(text(send(get(imports), token, null, 200).get(0), "importId"))
                .isEqualTo(text(preview, "importId"));
        JsonNode map = send(get("/api/roadmaps/current/map"), token, null, 200);
        JsonNode basics = map.get("stages").get(0).get("nodes").get(0);
        assertThat(text(basics, "lectureMarkdown")).isEqualTo("# Lecture");
        assertThat(text(basics, "contentGenerationStatus")).isEqualTo("READY");
        assertThat(basics.get("videoResources")).hasSize(1);
        JsonNode later = map.get("stages").get(1);
        JsonNode nodes = later.get("nodes");
        assertThat(text(nodes.get(0), "contentGenerationStatus")).isEqualTo("PENDING");
        String firstNode = "/api/roadmaps/current/nodes/" + text(nodes.get(0), "id");
        String secondNode = "/api/roadmaps/current/nodes/" + text(nodes.get(1), "id");
        send(post(firstNode + "/generate-content"), other, null, 404);
        JsonNode generated = send(post("/api/roadmaps/current/stages/" + text(later, "id") + "/generate-content"),
                token, null, 200);
        assertThat(generated.get("failedNodeIds").get(0).asText()).isEqualTo(text(nodes.get(0), "id"));
        assertThat(generated.get("generatedNodeIds").get(0).asText()).isEqualTo(text(nodes.get(1), "id"));
        assertThat(text(send(get(firstNode), token, null, 200), "contentGenerationStatus")).isEqualTo("FAILED");
        assertThat(text(send(get(secondNode), token, null, 200), "contentGenerationStatus")).isEqualTo("READY");
        verify(gateway, times(3)).post(eq("/internal/course-imports/generate-content"), any(), anyString());
        doReturn(upstream(HttpStatus.OK, "{\"lectureMarkdown\":\"# Retried\"}"))
                .when(gateway).post(eq("/internal/course-imports/generate-content"), any(), anyString());
        assertThat(text(send(post(firstNode + "/generate-content"), token, null, 200), "lectureMarkdown"))
                .isEqualTo("# Retried");
        assertThat(text(send(get(firstNode), token, null, 200), "lectureMarkdown")).isEqualTo("# Retried");
        JsonNode restored = send(post("/api/learning-spaces/" + builtinId + "/activate"), token, null, 200);
        assertThat(text(restored, "spaceType")).isEqualTo("BUILTIN_TEMPLATE");
        assertThat(restored.get("templateId")).isEqualTo(builtin.get("templateId"));
        assertThat(send(get("/api/roadmaps/current/map"), token, null, 200)).isEqualTo(builtinMap);
    }

    @Test
    void updatesExistingCustomSpaceAndIsolatesFirstStageFailures() throws Exception {
        String token = register();
        JsonNode custom = send(post("/api/learning-spaces"), token,
                """
                {"name":"Existing space","subject":"Rust","activate":true}
                """, 201);
        String spaceId = text(custom, "id");
        when(gateway.post(eq("/internal/course-imports/preview"), any(), anyString()))
                .thenReturn(upstream(HttpStatus.OK, """
                        {"sourceMode":"SPECIFIED_SOURCES","sources":[],"outline":{"title":"Updated route","stages":[
                          {"code":"S1","order":1,"title":"Basics","modules":[
                             {"code":"M1","order":1,"title":"Core","nodes":[{"code":"N1","order":1,"title":"Failed"}]},
                             {"code":"M2","order":2,"title":"Practice","nodes":[{"code":"N2","order":1,"title":"Ready"}]}
                          ]}]}}
                        """));
        when(gateway.post(eq("/internal/course-imports/generate-content"), any(), anyString()))
                .thenReturn(upstream(HttpStatus.OK, "{\"lectureMarkdown\":\" \"}"),
                        upstream(HttpStatus.OK, "{\"lectureMarkdown\":\"# Ready\",\"quizBlueprint\":[]}"));
        JsonNode preview = send(post("/api/course-imports/preview"), token,
                """
                {"topic":"Rust","specifiedUrls":["https://example.org"]}
                """, 201);
        assertThat(text(preview, "sourceMode")).isEqualTo("SPECIFIED_SOURCES");
        String confirmation = "/api/course-imports/" + text(preview, "importId") + "/confirm";
        send(post(confirmation), token, "{\"selectedSourceIds\":[\"unknown\"]}", 400);
        JsonNode result = send(post(confirmation), token, null, 200);
        assertThat(text(result, "spaceId")).isEqualTo(spaceId);
        assertThat(result.path("stage1ReadyNodeCount").asInt()).isEqualTo(1);
        assertThat(result.path("pendingNodeCount").asInt()).isZero();
        assertThat(result.path("warnings").get(0).asText()).contains("Failed");
        JsonNode current = send(get("/api/learning-spaces/current"), token, null, 200);
        assertThat(text(current, "id")).isEqualTo(spaceId);
        assertThat(text(current, "userRoadmapId")).isEqualTo(text(result, "userRoadmapId"));
        JsonNode stage = send(get("/api/roadmaps/current/map"), token, null, 200).get("stages").get(0);
        assertThat(stage.get("nodes").values()).extracting(node -> text(node, "contentGenerationStatus"))
                .containsExactly("FAILED", "READY");
    }

    private AgentGatewayService.GatewayResponse upstream(HttpStatus status, String body) {
        return new AgentGatewayService.GatewayResponse(status, json.readTree(body));
    }

    private String register() throws Exception {
        return "Bearer " + text(send(post("/api/auth/register"), null, """
                {"email":"%s@example.org","password":"CourseImport-test-123","displayName":"Course tester"}
                """.formatted(UUID.randomUUID()), 201), "accessToken");
    }

    private JsonNode send(MockHttpServletRequestBuilder request, String token, String body, int code) throws Exception {
        if (token != null) {
            request.header("Authorization", token);
        }
        if (body != null) {
            request.contentType("application/json").content(body);
        }
        return json.readTree(mvc.perform(request).andExpect(status().is(code)).andReturn().getResponse().getContentAsString());
    }

    private static String text(JsonNode node, String field) {
        return node.path(field).asText();
    }
}
