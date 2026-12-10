package com.moxiao.studypilot.courseimport;

import com.moxiao.studypilot.auth.security.AuthenticatedUser;
import com.moxiao.studypilot.courseimport.CourseImportDtos.StageGenerationResponse;
import com.moxiao.studypilot.roadmap.api.RoadmapNodeResponse;
import com.moxiao.studypilot.roadmap.application.RoadmapQueryService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/roadmaps/current")
class CourseContentController {
    private final CourseContentService content;
    private final RoadmapQueryService query;

    CourseContentController(CourseContentService content, RoadmapQueryService query) {
        this.content = content;
        this.query = query;
    }

    @PostMapping("/nodes/{nodeId}/generate-content")
    RoadmapNodeResponse node(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String nodeId) {
        content.generateNode(user.id(), nodeId);
        return query.currentNode(user.id(), nodeId);
    }

    @PostMapping("/stages/{stageId}/generate-content")
    StageGenerationResponse stage(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String stageId) {
        return content.generateStage(user.id(), stageId);
    }
}
