package com.moxiao.studypilot.courseimport;

import com.moxiao.studypilot.learningspace.LearningSpaceEntity;
import com.moxiao.studypilot.learningspace.LearningSpaceService;
import com.moxiao.studypilot.roadmap.domain.AvailabilityStatus;
import com.moxiao.studypilot.roadmap.domain.RoadmapPublicationStatus;
import com.moxiao.studypilot.roadmap.infrastructure.*;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Component
class ImportedCourseRoadmap {
    private final RoadmapTemplateJpaRepository templates;
    private final RoadmapStageJpaRepository stages;
    private final RoadmapModuleJpaRepository modules;
    private final RoadmapNodeJpaRepository nodes;
    private final UserRoadmapNodeJpaRepository userNodes;
    private final LearningSpaceService spaces;
    private final ObjectMapper json;

    ImportedCourseRoadmap(RoadmapTemplateJpaRepository templates, RoadmapStageJpaRepository stages,
                         RoadmapModuleJpaRepository modules, RoadmapNodeJpaRepository nodes,
                         UserRoadmapNodeJpaRepository userNodes, LearningSpaceService spaces, ObjectMapper json) {
        this.templates = templates;
        this.stages = stages;
        this.modules = modules;
        this.nodes = nodes;
        this.userNodes = userNodes;
        this.spaces = spaces;
        this.json = json;
    }

    BuiltCourse build(String templateId, LearningSpaceEntity target, CourseImportOutline outline, Instant now) {
        String ownerId = target.getOwnerId();
        templates.saveAndFlush(new RoadmapTemplateEntity(templateId, "import-" + templateId, 1, outline.title(),
                describe(outline.description(), outline.title()), RoadmapPublicationStatus.PUBLISHED,
                checksum(json.writeValueAsString(outline)), now, ownerId, target.getId()));
        List<RoadmapStageEntity> stageRows = new ArrayList<>();
        List<RoadmapModuleEntity> moduleRows = new ArrayList<>();
        List<NodePlan> plans = new ArrayList<>();
        for (var stage : outline.stages().stream().sorted(Comparator.comparingInt(CourseImportOutline.Stage::order)).toList()) {
            String stageId = newId();
            stageRows.add(new RoadmapStageEntity(stageId, templateId, stage.code(), stage.order(), stage.title(),
                    describe(stage.summary(), stage.title()), stage.title()));
            // The storage schema uses a stage-wide node order while the outline nests nodes in modules.
            int nodeOrder = 0;
            for (var module : stage.modules().stream().sorted(Comparator.comparingInt(CourseImportOutline.Module::order)).toList()) {
                String moduleId = newId();
                moduleRows.add(new RoadmapModuleEntity(moduleId, templateId, stageId, module.code(), module.order(),
                        module.title(), describe(module.summary(), module.title())));
                for (var node : module.nodes().stream().sorted(Comparator.comparingInt(CourseImportOutline.Node::order)).toList()) {
                    var row = createNode(templateId, stageId, moduleId, ++nodeOrder, node);
                    plans.add(new NodePlan(row, stage.order(), stage.title(), node));
                }
            }
        }
        stages.saveAllAndFlush(stageRows);
        modules.saveAllAndFlush(moduleRows);
        List<RoadmapNodeEntity> persistedNodes = nodes.saveAllAndFlush(plans.stream().map(NodePlan::row).toList());
        var enrollment = new UserRoadmapEntity(newId(), ownerId, templateId, now);
        spaces.attachImportedRoadmap(target, enrollment, now);
        userNodes.saveAll(plans.stream().map(plan -> new UserRoadmapNodeEntity(newId(), enrollment.getId(),
                plan.row().getId(), ownerId, templateId, AvailabilityStatus.AVAILABLE, false, now)).toList());
        List<NodePlan> managedPlans = new ArrayList<>(plans.size());
        for (int index = 0; index < plans.size(); index++) {
            NodePlan plan = plans.get(index);
            managedPlans.add(new NodePlan(persistedNodes.get(index), plan.stageOrder(), plan.stageTitle(), plan.outline()));
        }
        return new BuiltCourse(enrollment.getId(), stageRows.size(), moduleRows.size(), managedPlans);
    }

    private RoadmapNodeEntity createNode(String templateId, String stageId, String moduleId, int order,
                                        CourseImportOutline.Node node) {
        var row = new RoadmapNodeEntity(newId(), templateId, stageId, moduleId, node.code(), order, node.title(),
                json.writeValueAsString(node.objectives()), json.writeValueAsString(node.highFrequency()),
                json.writeValueAsString(node.commonMistakes()), json.writeValueAsString(node.searchKeywords()),
                "{\"required\":false}", "[]", node.estimatedMinutes() == null ? 60 : node.estimatedMinutes(),
                node.practiceMinutes() == null ? 30 : node.practiceMinutes(),
                node.difficulty() == null ? "EASY" : node.difficulty(), true);
        row.setVideoResourcesJson(json.writeValueAsString(node.videoResources()));
        row.deferContentGeneration();
        return row;
    }

    private static String describe(String description, String title) {
        return description == null || description.isBlank() ? title : description;
    }

    private static String checksum(String input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String newId() {
        return UUID.randomUUID().toString();
    }

    record BuiltCourse(String userRoadmapId, int stageCount, int moduleCount, List<NodePlan> nodes) {}

    record NodePlan(RoadmapNodeEntity row, int stageOrder, String stageTitle, CourseImportOutline.Node outline) {}
}
