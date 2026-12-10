package com.moxiao.studypilot.courseimport;

import com.moxiao.studypilot.agent.application.AgentGatewayException;
import com.moxiao.studypilot.agent.application.AgentGatewayService;
import com.moxiao.studypilot.courseimport.CourseImportDtos.AiContentRequest;
import com.moxiao.studypilot.courseimport.CourseImportDtos.AiContentResponse;
import com.moxiao.studypilot.courseimport.CourseImportDtos.AiPreviewRequest;
import com.moxiao.studypilot.courseimport.CourseImportDtos.AiPreviewResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Component
class CourseImportAiClient {
    private final AgentGatewayService gateway;
    private final ObjectMapper json;

    CourseImportAiClient(AgentGatewayService gateway, ObjectMapper json) {
        this.gateway = gateway;
        this.json = json;
    }

    AiPreviewResponse preview(AiPreviewRequest request) {
        return post("preview", request.ownerId(), request, AiPreviewResponse.class);
    }

    AiContentResponse generate(AiContentRequest request) {
        var result = post("generate-content", request.ownerId(), request, AiContentResponse.class);
        if (result.lectureMarkdown() == null || result.lectureMarkdown().isBlank()) {
            throw invalidResponse();
        }
        return result;
    }

    private <T> T post(String operation, String ownerId, Object request, Class<T> type) {
        var response = gateway.post("/internal/course-imports/" + operation, json.valueToTree(request), ownerId);
        if (!response.status().is2xxSuccessful() || response.body() == null || !response.body().isObject()) {
            throw invalidResponse();
        }
        try {
            return json.treeToValue(response.body(), type);
        } catch (JacksonException exception) {
            throw invalidResponse();
        }
    }

    static AgentGatewayException invalidResponse() {
        return new AgentGatewayException(HttpStatus.BAD_GATEWAY, "AI 服务返回的课程数据无效");
    }
}
