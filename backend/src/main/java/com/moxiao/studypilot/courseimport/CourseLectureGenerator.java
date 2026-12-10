package com.moxiao.studypilot.courseimport;

import com.moxiao.studypilot.agent.application.AgentGatewayException;
import com.moxiao.studypilot.courseimport.CourseImportDtos.AiContentRequest;
import com.moxiao.studypilot.courseimport.CourseImportDtos.Source;
import com.moxiao.studypilot.roadmap.infrastructure.RoadmapNodeEntity;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

@Component
class CourseLectureGenerator {
    private final CourseImportAiClient ai;

    CourseLectureGenerator(CourseImportAiClient ai) {
        this.ai = ai;
    }

    List<String> generate(String ownerId, String spaceId, String topic, String stageTitle, RoadmapNodeEntity row,
                          CourseImportOutline.Node node, List<Source> sources) {
        List<String> snippets = sources.stream()
                .filter(source -> Boolean.TRUE.equals(source.selected()) && node.sourceIds().contains(source.id()))
                .map(Source::summary)
                .filter(Objects::nonNull)
                .filter(summary -> !summary.isBlank())
                .toList();
        try {
            var result = ai.generate(new AiContentRequest(ownerId, spaceId, topic, stageTitle, node.title(),
                    node.objectives(), node.searchKeywords(), node.videoResources(), snippets));
            row.completeContentGeneration(result.lectureMarkdown());
            return result.warnings() == null ? List.of() : result.warnings().stream().filter(Objects::nonNull).toList();
        } catch (AgentGatewayException exception) {
            row.failContentGeneration();
            return List.of("节点「" + node.title() + "」的讲义生成失败，可在路线中重试。");
        }
    }
}
