package com.moxiao.studypilot.learningspace;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class LearningSpaceIsolationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    @Test
    void listsAndAssessmentWritesFollowSpaceAndKeepLegacyRowsInBuiltinSpace() throws Exception {
        JsonNode user = created(post("/api/auth/register"), """
                {"email":"%s@example.com","password":"Test-isolation-123!","displayName":"Isolation test"}
                """.formatted(UUID.randomUUID()));
        String token = "Bearer " + user.get("accessToken").asText();
        String owner = id(user.get("user"));
        Records legacy = createRecords(token, owner, "Legacy");
        assertRecords(token, null, legacy);
        String builtin = id(read(get("/api/learning-spaces/current").header("Authorization", token)));
        Records first = createRecords(token, owner, "Builtin");
        String custom = id(created(post("/api/learning-spaces").header("Authorization", token),
                """
                {"name":"Custom","subject":"Rust","activate":true}
                """));
        assertEmpty(token, null);
        Records second = createRecords(token, owner, "Custom");
        assertRecords(token, null, second);
        assertRecords(token, custom, second);
        assertRecords(token, builtin, first, legacy);
        read(post("/api/quiz-attempts/{id}/self-assessments", first.attempt()).header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"ratings":[{"knowledgePoint":"Shared point","score":65}]}
                        """));
        assertThat(list("mastery", token, builtin).get(0).get("selfAssessmentScore").asDouble()).isEqualTo(65.0);
        assertThat(list("mastery", token, custom).get(0).get("selfAssessmentScore").isNull()).isTrue();
        assertEmpty(token, UUID.randomUUID().toString());
        read(post("/api/learning-spaces/{id}/activate", builtin).header("Authorization", token));
        assertRecords(token, null, first, legacy);
        assertRecords(token, custom, second);
    }

    private Records createRecords(String token, String owner, String title) throws Exception {
        LocalDate date = LocalDate.now().plusDays(7);
        String goal = id(created(post("/api/learning-goals").header("Authorization", token), """
                {"title":"%s","targetDate":"%s","weeklyStudyHours":5}
                """.formatted(title, date.plusDays(14))));
        String plan = id(created(post("/api/learning-plans").header("Authorization", token), """
                {"goalId":"%s","title":"%s","startDate":"%s","endDate":"%s"}
                """.formatted(goal, title, date, date.plusDays(7))));
        read(post("/api/learning-plans/{id}/confirm", plan).header("Authorization", token));
        String task = id(created(post("/api/learning-plans/{id}/tasks", plan).header("Authorization", token), """
                {"title":"%s","scheduledDate":"%s","estimatedMinutes":30}
                """.formatted(title, date)));
        JsonNode quiz = created(post("/internal/quizzes").header("X-Internal-Service-Token", "test-internal-token"), """
                {"ownerId":"%s","title":"%s","modelName":"test","questions":[{
                  "type":"SINGLE_CHOICE","knowledgePoint":"Shared point","questionText":"%s question",
                  "options":["A","B"],"correctAnswers":["B"],"explanation":"B is correct"
                }]}
                """.formatted(owner, title, title));
        String question = id(quiz.get("questions").get(0));
        JsonNode attempt = created(post("/api/quizzes/{id}/attempts", id(quiz)).header("Authorization", token), """
                {"answers":[{"questionId":"%s","selectedAnswers":["A"]}]}
                """.formatted(question));
        return new Records(goal, plan, task, title + " question", id(attempt));
    }

    private void assertRecords(String token, String space, Records... records) throws Exception {
        assertThat(list("goals", token, space).values()).extracting(LearningSpaceIsolationTest::id)
                .containsExactlyInAnyOrder(column(records, Records::goal));
        assertThat(list("plans", token, space).values()).extracting(LearningSpaceIsolationTest::id)
                .containsExactlyInAnyOrder(column(records, Records::plan));
        assertThat(list("tasks", token, space).values()).extracting(LearningSpaceIsolationTest::id)
                .containsExactlyInAnyOrder(column(records, Records::task));
        JsonNode wrong = list("wrong-questions", token, space);
        assertThat(wrong.get("totalElements").asInt()).isEqualTo(records.length);
        assertThat(wrong.get("items").values()).extracting(item -> item.get("questionText").asText())
                .containsExactlyInAnyOrder(column(records, Records::questionText));
        JsonNode mastery = list("mastery", token, space);
        assertThat(mastery.size()).isEqualTo(1);
        assertThat(mastery.get(0).get("knowledgePoint").asText()).isEqualTo("Shared point");
        assertThat(mastery.get(0).get("attemptCount").asInt()).isEqualTo(records.length);
    }

    private void assertEmpty(String token, String space) throws Exception {
        for (String endpoint : List.of("goals", "plans", "tasks", "mastery")) {
            assertThat(list(endpoint, token, space).size()).isZero();
        }
        assertThat(list("wrong-questions", token, space).get("totalElements").asInt()).isZero();
    }

    private static String[] column(Records[] rows, Function<Records, String> field) {
        return Arrays.stream(rows).map(field).toArray(String[]::new);
    }

    private JsonNode list(String endpoint, String token, String space) throws Exception {
        var request = get("/api/" + endpoint).header("Authorization", token);
        return read(space == null ? request : request.param("spaceId", space));
    }

    private JsonNode read(MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(mvc.perform(request).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString());
    }

    private JsonNode created(MockHttpServletRequestBuilder request, String body) throws Exception {
        return json.readTree(mvc.perform(request.contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    private static String id(JsonNode node) {
        return node.get("id").asText();
    }
    private record Records(String goal, String plan, String task, String questionText, String attempt) {
    }
}
