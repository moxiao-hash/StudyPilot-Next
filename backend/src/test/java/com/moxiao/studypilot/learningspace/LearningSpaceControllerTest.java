package com.moxiao.studypilot.learningspace;

import com.moxiao.studypilot.roadmap.domain.RoadmapPublicationStatus;
import com.moxiao.studypilot.roadmap.domain.UserRoadmapStatus;
import com.moxiao.studypilot.roadmap.infrastructure.RoadmapModuleJpaRepository;
import com.moxiao.studypilot.roadmap.infrastructure.RoadmapNodeJpaRepository;
import com.moxiao.studypilot.roadmap.infrastructure.RoadmapStageJpaRepository;
import com.moxiao.studypilot.roadmap.infrastructure.RoadmapTemplateJpaRepository;
import com.moxiao.studypilot.roadmap.infrastructure.UserRoadmapJpaRepository;
import com.moxiao.studypilot.roadmap.infrastructure.UserRoadmapNodeJpaRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class LearningSpaceControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private LearningSpaceJpaRepository spaceRepository;

    @Autowired
    private RoadmapTemplateJpaRepository templateRepository;

    @Autowired
    private RoadmapStageJpaRepository stageRepository;

    @Autowired
    private RoadmapModuleJpaRepository moduleRepository;

    @Autowired
    private RoadmapNodeJpaRepository nodeRepository;

    @Autowired
    private UserRoadmapJpaRepository userRoadmapRepository;

    @Autowired
    private UserRoadmapNodeJpaRepository userRoadmapNodeRepository;

    @Test
    void requiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/learning-spaces")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/learning-spaces/current")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/learning-spaces")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void listAutoBootstrapsBuiltinSpaceOnce() throws Exception {
        String token = registerUser().accessToken();

        mockMvc.perform(get("/api/learning-spaces").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].name").value("Java + AI 全栈路线"))
                .andExpect(jsonPath("$[0].subject").value("Java + AI"))
                .andExpect(jsonPath("$[0].spaceType").value("BUILTIN_TEMPLATE"))
                .andExpect(jsonPath("$[0].active").value(true))
                .andExpect(jsonPath("$[0].archived").value(false));

        // 第二次调用不应重复引导。
        mockMvc.perform(get("/api/learning-spaces").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void currentReturnsBuiltinSpaceAfterBootstrap() throws Exception {
        String token = registerUser().accessToken();

        mockMvc.perform(get("/api/learning-spaces/current").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.spaceType").value("BUILTIN_TEMPLATE"))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.id").isNotEmpty());
    }

    @Test
    void createsCustomSpaceWithTemplateStageModuleNodeAndUserRoadmap() throws Exception {
        RegisteredUser user = registerUser();

        MvcResult created = mockMvc.perform(post("/api/learning-spaces")
                        .header("Authorization", "Bearer " + user.accessToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Rust 系统编程",
                                  "subject": "Rust",
                                  "description": "从所有权到异步网络编程",
                                  "scopeKeywords": "Rust, Cargo, Tokio, Async"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Rust 系统编程"))
                .andExpect(jsonPath("$.subject").value("Rust"))
                .andExpect(jsonPath("$.spaceType").value("CUSTOM"))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.archived").value(false))
                .andExpect(jsonPath("$.templateId").isNotEmpty())
                .andExpect(jsonPath("$.userRoadmapId").isNotEmpty())
                .andReturn();

        JsonNode body = objectMapper.readTree(created.getResponse().getContentAsString());
        String spaceId = body.get("id").asText();
        String templateId = body.get("templateId").asText();
        String userRoadmapId = body.get("userRoadmapId").asText();

        var template = templateRepository.findById(templateId).orElseThrow();
        assertThat(template.getOwnerId()).isEqualTo(user.userId());
        assertThat(template.getSpaceId()).isEqualTo(spaceId);
        assertThat(template.getRoadmapCode()).startsWith("custom-");
        assertThat(template.getTemplateVersion()).isEqualTo(1);
        assertThat(template.getPublicationStatus()).isEqualTo(RoadmapPublicationStatus.PUBLISHED);

        assertThat(stageRepository.findAllByTemplateIdOrderByStageOrderAsc(templateId))
                .extracting("stageCode").containsExactly("S1");
        assertThat(moduleRepository.findAllByTemplateIdOrderByStageIdAscModuleOrderAsc(templateId))
                .extracting("moduleCode").containsExactly("M1");
        assertThat(nodeRepository.findAllByTemplateIdOrderByStageIdAscNodeOrderAsc(templateId))
                .extracting("nodeCode").containsExactly("N1");

        var userRoadmap = userRoadmapRepository.findById(userRoadmapId).orElseThrow();
        assertThat(userRoadmap.getStatus()).isEqualTo(UserRoadmapStatus.ACTIVE);
        assertThat(userRoadmap.getActiveSlot()).isEqualTo("CURRENT");
        assertThat(userRoadmap.getSpaceId()).isEqualTo(spaceId);
        assertThat(userRoadmapNodeRepository.findAllByUserRoadmapId(userRoadmapId)).hasSize(1);

        // 激活切换后旧默认空间应失活，current 指向新空间。
        mockMvc.perform(get("/api/learning-spaces/current").header("Authorization", "Bearer " + user.accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(spaceId))
                .andExpect(jsonPath("$.active").value(true));
    }

    @Test
    void createsInactiveCustomSpaceWhenActivateFalse() throws Exception {
        String token = registerUser().accessToken();

        mockMvc.perform(post("/api/learning-spaces")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "Go 后端",
                                  "subject": "Go",
                                  "activate": false
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.active").value(false))
                .andExpect(jsonPath("$.spaceType").value("CUSTOM"));

        mockMvc.perform(get("/api/learning-spaces/current").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.spaceType").value("BUILTIN_TEMPLATE"))
                .andExpect(jsonPath("$.name").value("Java + AI 全栈路线"));
    }

    @Test
    void rejectsInvalidCreateRequest() throws Exception {
        String token = registerUser().accessToken();

        mockMvc.perform(post("/api/learning-spaces")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "  ", "subject": "Rust"}
                                """))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/learning-spaces")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "Rust", "subject": "  "}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void activatesSpaceAndSyncsUserRoadmapActiveSlot() throws Exception {
        RegisteredUser user = registerUser();
        String token = user.accessToken();

        MvcResult created = mockMvc.perform(post("/api/learning-spaces")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "Python 数据", "subject": "Python", "activate": false}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode body = objectMapper.readTree(created.getResponse().getContentAsString());
        String spaceId = body.get("id").asText();
        String userRoadmapId = body.get("userRoadmapId").asText();

        // 未激活时其路线应为归档且无 active_slot。
        var before = userRoadmapRepository.findById(userRoadmapId).orElseThrow();
        assertThat(before.getStatus()).isEqualTo(UserRoadmapStatus.ARCHIVED);
        assertThat(before.getActiveSlot()).isNull();

        mockMvc.perform(post("/api/learning-spaces/{spaceId}/activate", spaceId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(spaceId))
                .andExpect(jsonPath("$.active").value(true));

        var after = userRoadmapRepository.findById(userRoadmapId).orElseThrow();
        assertThat(after.getStatus()).isEqualTo(UserRoadmapStatus.ACTIVE);
        assertThat(after.getActiveSlot()).isEqualTo("CURRENT");
        assertThat(userRoadmapRepository.findByOwnerIdAndActiveSlot(user.userId(), "CURRENT"))
                .map(r -> r.getId()).contains(userRoadmapId);

        mockMvc.perform(get("/api/learning-spaces/current").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(spaceId));
    }

    @Test
    void updatesSpaceMetaAndIsolatesByOwner() throws Exception {
        String token = registerUser().accessToken();
        String otherToken = registerUser().accessToken();

        MvcResult created = mockMvc.perform(post("/api/learning-spaces")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "原名称", "subject": "Rust", "activate": false}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        String spaceId = objectMapper.readTree(created.getResponse().getContentAsString())
                .get("id").asText();

        mockMvc.perform(patch("/api/learning-spaces/{spaceId}", spaceId)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "新名称", "subject": "Rust 异步", "description": "新简介", "scopeKeywords": "Tokio"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(spaceId))
                .andExpect(jsonPath("$.name").value("新名称"))
                .andExpect(jsonPath("$.subject").value("Rust 异步"))
                .andExpect(jsonPath("$.description").value("新简介"))
                .andExpect(jsonPath("$.scopeKeywords").value("Tokio"));

        // 其他用户看不到也改不了该空间。
        mockMvc.perform(patch("/api/learning-spaces/{spaceId}", spaceId)
                        .header("Authorization", "Bearer " + otherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "越权名称"}
                                """))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/learning-spaces/{spaceId}/activate", spaceId)
                        .header("Authorization", "Bearer " + otherToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void archiveCustomSpaceAndRejectsBuiltinOrLastSpace() throws Exception {
        String token = registerUser().accessToken();

        MvcResult list = mockMvc.perform(get("/api/learning-spaces")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        String builtinId = objectMapper.readTree(list.getResponse().getContentAsString())
                .get(0).get("id").asText();

        // 默认空间不可归档。
        mockMvc.perform(delete("/api/learning-spaces/{spaceId}", builtinId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isConflict());

        MvcResult created = mockMvc.perform(post("/api/learning-spaces")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "临时空间", "subject": "Temp", "activate": false}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        String customId = objectMapper.readTree(created.getResponse().getContentAsString())
                .get("id").asText();

        mockMvc.perform(delete("/api/learning-spaces/{spaceId}", customId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());

        assertThat(spaceRepository.findById(customId)).map(LearningSpaceEntity::isArchived).contains(true);

        mockMvc.perform(get("/api/learning-spaces").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(builtinId));
    }

    @Test
    void archivingActiveSpaceFallsBackToAnotherSpace() throws Exception {
        String token = registerUser().accessToken();

        MvcResult created = mockMvc.perform(post("/api/learning-spaces")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name": "活动空间", "subject": "Active", "activate": true}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        String customId = objectMapper.readTree(created.getResponse().getContentAsString())
                .get("id").asText();

        mockMvc.perform(delete("/api/learning-spaces/{spaceId}", customId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/learning-spaces/current").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.spaceType").value("BUILTIN_TEMPLATE"))
                .andExpect(jsonPath("$.active").value(true));
    }

    private record RegisteredUser(String accessToken, String userId) {
    }

    private RegisteredUser registerUser() throws Exception {
        String email = "space-owner-%d@example.com".formatted(System.nanoTime());
        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "%s",
                                  "password": "Password123!",
                                  "displayName": "空间用户"
                                }
                                """.formatted(email)))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode response = objectMapper.readTree(result.getResponse().getContentAsString());
        return new RegisteredUser(
                response.get("accessToken").asText(),
                response.get("user").get("id").asText()
        );
    }
}
