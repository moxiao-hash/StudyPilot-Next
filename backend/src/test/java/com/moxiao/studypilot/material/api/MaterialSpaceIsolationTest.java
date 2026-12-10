package com.moxiao.studypilot.material.api;

import com.moxiao.studypilot.material.infrastructure.MaterialJpaRepository;
import com.moxiao.studypilot.material.infrastructure.MaterialProcessingJobJpaRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MaterialSpaceIsolationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MaterialJpaRepository materialRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private MaterialProcessingJobJpaRepository jobRepository;

    @Test
    void creationEndpointsBindToTheActiveSpace() throws Exception {
        String token = registerUser();
        String spaceId = currentSpace(token);

        assertBound(createMaterial(token, "通用资料", ""), spaceId);
        assertBound(postJson(token, "/api/materials/text", """
                {"title":"文本资料","content":"学习笔记","category":"PERSONAL_NOTE","privacyLevel":"NORMAL"}
                """), spaceId);
        assertBound(postJson(token, "/api/materials/web", """
                {"title":"网页资料","url":"https://192.0.2.1/guide","category":"REFERENCE","privacyLevel":"NORMAL"}
                """), spaceId);
        assertBound(upload(token, null), spaceId);
    }

    @Test
    void explicitSpaceOverridesActiveSpaceAndMustBelongToTheUser() throws Exception {
        String token = registerUser();
        String active = currentSpace(token);
        String ownInactive = createSpace(token, false);
        String foreign = currentSpace(registerUser());

        assertBound(createMaterial(token, "指定资料", spaceField(ownInactive)), ownInactive);
        assertBound(upload(token, ownInactive), ownInactive);
        createMaterial(token, "其他用户空间", spaceField(foreign)).andExpect(status().isNotFound());
        upload(token, foreign).andExpect(status().isNotFound());
        assertThat(currentSpace(token)).isEqualTo(active);
    }

    @Test
    void listsOnlyTheRequestedOrActiveSpaceAndShowsLegacyMaterialsInTheBuiltinSpace() throws Exception {
        String token = registerUser();
        String legacy = id(createMaterial(token, "历史资料", "").andExpect(status().isCreated()));
        String builtin = currentSpace(token);
        String builtinMaterial = assertBound(createMaterial(token, "默认空间资料", ""), builtin);
        String custom = createSpace(token, true);
        String customMaterial = assertBound(createMaterial(token, "自定义空间资料", ""), custom);
        String foreignToken = registerUser();
        String foreign = currentSpace(foreignToken);
        assertBound(createMaterial(foreignToken, "另一个用户资料", ""), foreign);

        mockMvc.perform(get("/api/materials").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", containsInAnyOrder(customMaterial)));
        mockMvc.perform(get("/api/materials").param("spaceId", custom).header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", containsInAnyOrder(customMaterial)));
        mockMvc.perform(get("/api/materials").param("spaceId", builtin).header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", containsInAnyOrder(legacy, builtinMaterial)));
        mockMvc.perform(get("/api/materials").param("spaceId", foreign).header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void claimReturnsTheMaterialsSpaceAndSubjectEvenWhenAnotherSpaceIsActive() throws Exception {
        jobRepository.deleteAllInBatch();
        String token = registerUser();
        String builtin = currentSpace(token);
        String rust = createSpace(token, false);
        String material = assertBound(postJson(token, "/api/materials/text", """
                {"title":"Rust 笔记","content":"所有权","category":"PERSONAL_NOTE","privacyLevel":"NORMAL",
                 "spaceId":"%s"}
                """.formatted(rust)), rust);
        assertThat(currentSpace(token)).isEqualTo(builtin);

        claim().andExpect(status().isOk())
                .andExpect(jsonPath("$.materialId").value(material))
                .andExpect(jsonPath("$.spaceId").value(rust))
                .andExpect(jsonPath("$.spaceSubject").value("Rust"));
    }

    @Test
    void claimAllowsLegacyMaterialsWithoutASpace() throws Exception {
        jobRepository.deleteAllInBatch();
        String token = registerUser();
        String material = id(postJson(token, "/api/materials/text", """
                {"title":"旧文本资料","content":"旧笔记","category":"PERSONAL_NOTE","privacyLevel":"NORMAL"}
                """).andExpect(status().isCreated()));

        claim().andExpect(status().isOk())
                .andExpect(jsonPath("$.materialId").value(material))
                .andExpect(jsonPath("$.spaceId").doesNotExist())
                .andExpect(jsonPath("$.spaceSubject").doesNotExist());
    }

    private String registerUser() throws Exception {
        return body(mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"material-space-%s@example.com","password":"MaterialTests123!",
                                 "displayName":"资料空间用户"}
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isCreated())).get("accessToken").asText();
    }

    private String currentSpace(String token) throws Exception {
        return id(mockMvc.perform(get("/api/learning-spaces/current").header("Authorization", bearer(token)))
                .andExpect(status().isOk()));
    }

    private String createSpace(String token, boolean activate) throws Exception {
        return id(postJson(token, "/api/learning-spaces", """
                {"name":"Rust 系统编程","subject":"Rust","activate":%s}
                """.formatted(activate)).andExpect(status().isCreated()));
    }

    private ResultActions createMaterial(String token, String title, String extraField) throws Exception {
        return postJson(token, "/api/materials", """
                {"title":"%s","materialType":"WEB_PAGE","category":"REFERENCE","privacyLevel":"NORMAL"%s}
                """.formatted(title, extraField));
    }

    private ResultActions upload(String token, String spaceId) throws Exception {
        var request = multipart("/api/materials/files")
                .file(new MockMultipartFile("file", "guide.md", "text/markdown", new byte[]{'#'}))
                .param("title", "上传资料")
                .param("category", "REFERENCE")
                .param("privacyLevel", "NORMAL")
                .header("Authorization", bearer(token));
        if (spaceId != null) {
            request.param("spaceId", spaceId);
        }
        return mockMvc.perform(request);
    }

    private ResultActions claim() throws Exception {
        return mockMvc.perform(post("/internal/material-processing-jobs/claim")
                .header("X-Internal-Service-Token", "test-internal-token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"workerId":"space-test-worker","leaseSeconds":60}
                        """));
    }

    private ResultActions postJson(String token, String path, String json) throws Exception {
        return mockMvc.perform(post(path).header("Authorization", bearer(token))
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String assertBound(ResultActions result, String spaceId) throws Exception {
        String materialId = id(result.andExpect(status().isCreated()).andExpect(jsonPath("$.spaceId").value(spaceId)));
        entityManager.flush();
        entityManager.clear();
        assertThat(materialRepository.findById(materialId).orElseThrow().getSpaceId()).isEqualTo(spaceId);
        return materialId;
    }

    private String id(ResultActions result) throws Exception {
        return body(result).get("id").asText();
    }

    private JsonNode body(ResultActions result) {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsByteArray());
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    private static String spaceField(String spaceId) {
        return ",\"spaceId\":\"" + spaceId + "\"";
    }
}
