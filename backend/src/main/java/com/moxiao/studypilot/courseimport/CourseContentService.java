package com.moxiao.studypilot.courseimport;

import com.moxiao.studypilot.courseimport.CourseImportDtos.Source;
import com.moxiao.studypilot.courseimport.CourseImportDtos.StageGenerationResponse;
import com.moxiao.studypilot.courseimport.CourseImportDtos.Status;
import com.moxiao.studypilot.learningspace.LearningSpaceEntity;
import com.moxiao.studypilot.roadmap.application.RoadmapCatalogCache;
import com.moxiao.studypilot.roadmap.domain.ContentGenerationStatus;
import com.moxiao.studypilot.roadmap.infrastructure.RoadmapNodeEntity;
import com.moxiao.studypilot.roadmap.infrastructure.RoadmapNodeJpaRepository;
import com.moxiao.studypilot.roadmap.infrastructure.RoadmapStageEntity;
import com.moxiao.studypilot.roadmap.infrastructure.RoadmapStageJpaRepository;
import com.moxiao.studypilot.roadmap.infrastructure.UserRoadmapJpaRepository;
import com.moxiao.studypilot.shared.error.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
class CourseContentService {
    private final UserRoadmapJpaRepository enrollments;
    private final CourseImportSessionRepository sessions;
    private final RoadmapNodeJpaRepository nodes;
    private final RoadmapStageJpaRepository stages;
    private final CourseLectureGenerator lectures;
    private final RoadmapCatalogCache cache;
    private final ObjectMapper json;

    CourseContentService(UserRoadmapJpaRepository enrollments, CourseImportSessionRepository sessions,
                         RoadmapNodeJpaRepository nodes, RoadmapStageJpaRepository stages, CourseLectureGenerator lectures,
                         RoadmapCatalogCache cache, ObjectMapper json) {
        this.enrollments = enrollments;
        this.sessions = sessions;
        this.nodes = nodes;
        this.stages = stages;
        this.lectures = lectures;
        this.cache = cache;
        this.json = json;
    }

    @Transactional
    public void generateNode(String ownerId, String nodeId) {
        var course = currentCourse(ownerId);
        var node = nodes.findByIdAndTemplateId(nodeId, course.getId())
                .orElseThrow(() -> new ResourceNotFoundException("当前路线节点不存在"));
        if (eligible(node)) {
            var stage = findStage(course, node.getStageId());
            generate(ownerId, course, stage, List.of(node));
        }
    }

    @Transactional
    public StageGenerationResponse generateStage(String ownerId, String stageId) {
        var course = currentCourse(ownerId);
        var stage = findStage(course, stageId);
        var allNodes = nodes.findAllByStageIdAndTemplateIdOrderByNodeOrderAsc(stageId, course.getId());
        var candidates = allNodes.stream().filter(CourseContentService::eligible).toList();
        generate(ownerId, course, stage, candidates);
        var generated = new ArrayList<String>();
        var failed = new ArrayList<String>();
        for (var node : candidates) {
            (node.getContentGenerationStatus() == ContentGenerationStatus.READY ? generated : failed).add(node.getId());
        }
        return new StageGenerationResponse(stageId, generated, failed, allNodes.size());
    }

    private void generate(String ownerId, CourseImportSessionEntity course, RoadmapStageEntity stage,
                          List<RoadmapNodeEntity> candidates) {
        if (candidates.isEmpty()) {
            return;
        }
        List<Source> sources = json.readValue(course.getSourcesJson(), new TypeReference<>() {});
        var outline = json.readValue(course.getOutlineJson(), CourseImportOutline.class);
        Map<String, CourseImportOutline.Node> byCode = outline.stages().stream()
                .filter(item -> item.code().equals(stage.getStageCode()))
                .flatMap(item -> item.modules().stream()).flatMap(module -> module.nodes().stream())
                .collect(Collectors.toMap(CourseImportOutline.Node::code, Function.identity()));
        for (var node : candidates) {
            var blueprint = byCode.get(node.getNodeCode());
            if (blueprint == null) {
                throw new IllegalStateException("已导入课程的节点与大纲不一致");
            }
            lectures.generate(ownerId, course.getSpaceId(), course.getTopic(), stage.getTitle(), node, blueprint, sources);
        }
        cache.evictTemplateAfterCommit(course.getId());
    }

    private CourseImportSessionEntity currentCourse(String ownerId) {
        var roadmap = enrollments.findByOwnerIdAndActiveSlotForUpdate(ownerId, LearningSpaceEntity.CURRENT_ACTIVE_SLOT)
                .orElseThrow(() -> new ResourceNotFoundException("当前路线不存在"));
        return sessions.findByIdAndOwnerId(roadmap.getTemplateId(), ownerId)
                .filter(session -> session.getStatus() == Status.CONFIRMED && session.getSpaceId().equals(roadmap.getSpaceId()))
                .orElseThrow(() -> new ResourceNotFoundException("当前路线没有可生成讲义的课程导入记录"));
    }

    private RoadmapStageEntity findStage(CourseImportSessionEntity course, String stageId) {
        return stages.findByIdAndTemplateId(stageId, course.getId())
                .orElseThrow(() -> new ResourceNotFoundException("当前路线阶段不存在"));
    }

    private static boolean eligible(RoadmapNodeEntity node) {
        return node.getContentGenerationStatus() == ContentGenerationStatus.PENDING
                || node.getContentGenerationStatus() == ContentGenerationStatus.FAILED;
    }
}
