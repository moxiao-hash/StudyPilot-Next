package com.moxiao.studypilot.courseimport;

import com.moxiao.studypilot.auth.infrastructure.UserAccountJpaRepository;
import com.moxiao.studypilot.courseimport.CourseImportDtos.*;
import com.moxiao.studypilot.learningspace.LearningSpaceEntity;
import com.moxiao.studypilot.learningspace.LearningSpaceJpaRepository;
import com.moxiao.studypilot.learningspace.LearningSpaceService;
import com.moxiao.studypilot.learningspace.LearningSpaceType;
import com.moxiao.studypilot.material.api.CreateWebMaterialRequest;
import com.moxiao.studypilot.material.application.MaterialService;
import com.moxiao.studypilot.material.domain.MaterialCategory;
import com.moxiao.studypilot.roadmap.domain.ContentGenerationStatus;
import com.moxiao.studypilot.shared.error.ConflictException;
import com.moxiao.studypilot.shared.error.ResourceNotFoundException;
import com.moxiao.studypilot.user.domain.PrivacyLevel;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
class CourseImportService {
    private static final TypeReference<List<Source>> SOURCES = new TypeReference<>() {};
    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {};

    private final CourseImportSessionRepository sessions;
    private final LearningSpaceJpaRepository spaces;
    private final LearningSpaceService learningSpaces;
    private final UserAccountJpaRepository accounts;
    private final CourseImportAiClient ai;
    private final CourseImportValidation validation;
    private final ImportedCourseRoadmap roadmaps;
    private final CourseLectureGenerator lectures;
    private final MaterialService materials;
    private final ObjectMapper json;

    CourseImportService(CourseImportSessionRepository sessions, LearningSpaceJpaRepository spaces,
                        LearningSpaceService learningSpaces, UserAccountJpaRepository accounts,
                        CourseImportAiClient ai, CourseImportValidation validation, ImportedCourseRoadmap roadmaps,
                        CourseLectureGenerator lectures, MaterialService materials, ObjectMapper json) {
        this.sessions = sessions;
        this.spaces = spaces;
        this.learningSpaces = learningSpaces;
        this.accounts = accounts;
        this.ai = ai;
        this.validation = validation;
        this.roadmaps = roadmaps;
        this.lectures = lectures;
        this.materials = materials;
        this.json = json;
    }

    PreviewResponse preview(String ownerId, PreviewRequest request) {
        LearningSpaceEntity space = resolveSpace(ownerId, request.spaceId());
        String topic = request.topic().trim();
        String goal = clean(request.goal());
        List<String> urls = request.specifiedUrls() == null ? List.of() : request.specifiedUrls().stream()
                .map(String::trim).distinct().toList();
        urls.forEach(CourseImportValidation::webUrl);
        var result = ai.preview(new AiPreviewRequest(ownerId, space.getId(), topic, goal, urls, space.getScopeKeywords()));
        validation.validatePreview(result.sources(), result.outline());
        List<String> warnings = result.warnings() == null ? List.of()
                : result.warnings().stream().filter(Objects::nonNull).toList();
        var session = new CourseImportSessionEntity(UUID.randomUUID().toString(), ownerId, space.getId(), topic, goal,
                urls.isEmpty() ? SourceMode.AUTO_DISCOVERY : SourceMode.SPECIFIED_SOURCES,
                json.writeValueAsString(urls), json.writeValueAsString(result.sources()),
                json.writeValueAsString(result.outline()), json.writeValueAsString(warnings), now());
        return response(sessions.save(session));
    }

    PreviewResponse get(String ownerId, String importId) {
        return response(sessions.findByIdAndOwnerId(importId, ownerId).orElseThrow(CourseImportService::notFound));
    }

    List<PreviewResponse> list(String ownerId, String spaceId) {
        var space = resolveSpace(ownerId, spaceId);
        return sessions.findByOwnerIdAndSpaceIdOrderByCreatedAtDescIdDesc(ownerId, space.getId()).stream()
                .map(this::response).toList();
    }

    @Transactional
    public ConfirmResponse confirm(String ownerId, String importId, ConfirmRequest request) {
        var session = sessions.findOwnedForUpdate(importId, ownerId).orElseThrow(CourseImportService::notFound);
        if (session.getStatus() == Status.CONFIRMED) {
            return resultSummary(session);
        }
        var availableSources = json.readValue(session.getSourcesJson(), SOURCES);
        var outline = request.outline() == null ? json.readValue(session.getOutlineJson(), CourseImportOutline.class)
                : request.outline();
        validation.validateOutline(outline, availableSources);
        var sources = selectSources(availableSources, request.selectedSourceIds());
        // Serialize different imports for the same owner before replacing a space's active enrollment.
        accounts.findByIdForUpdate(ownerId).orElseThrow(CourseImportService::notFound);
        LearningSpaceEntity target = spaces.findByIdAndOwnerIdForUpdate(session.getSpaceId(), ownerId)
                .filter(space -> !space.isArchived()).orElseThrow(CourseImportService::spaceNotFound);
        Instant startedAt = now();
        if (target.getSpaceType() == LearningSpaceType.BUILTIN_TEMPLATE) {
            if (Boolean.FALSE.equals(request.createNewSpaceIfBuiltin())) {
                throw new ConflictException("内置学习空间只能通过新建自定义空间导入课程");
            }
            target = new LearningSpaceEntity(UUID.randomUUID().toString(), ownerId, fit(outline.title(), 120),
                    fit(session.getTopic(), 120), fit(outline.description(), 1000), session.getTopic(),
                    LearningSpaceType.CUSTOM, null, null, true, startedAt);
        }
        String spaceId = target.getId();
        var course = roadmaps.build(importId, target, outline, startedAt);
        int imported = 0;
        for (Source source : sources) {
            if (Boolean.TRUE.equals(source.selected())) {
                materials.importDiscoveredWeb(ownerId, new CreateWebMaterialRequest(fit(source.title(), 180),
                        source.url(), MaterialCategory.LEARNING_MATERIAL, PrivacyLevel.NORMAL, spaceId));
                imported++;
            }
        }
        var warnings = new ArrayList<>(json.readValue(session.getWarningsJson(), STRINGS));
        int ready = 0;
        int pending = 0;
        for (var node : course.nodes()) {
            if (node.stageOrder() == 1) {
                warnings.addAll(lectures.generate(ownerId, spaceId, session.getTopic(), node.stageTitle(),
                        node.row(), node.outline(), sources));
                if (node.row().getContentGenerationStatus() == ContentGenerationStatus.READY) {
                    ready++;
                }
            } else {
                pending++;
            }
        }
        var result = new ConfirmResponse(importId, spaceId, importId, course.userRoadmapId(), Status.CONFIRMED,
                course.stageCount(), course.moduleCount(), course.nodes().size(), ready, pending, imported,
                warnings.stream().distinct().toList());
        session.confirm(spaceId, json.writeValueAsString(sources), json.writeValueAsString(outline),
                json.writeValueAsString(result), now());
        return result;
    }

    private static List<Source> selectSources(List<Source> sources, List<String> selectedSourceIds) {
        if (selectedSourceIds == null) {
            return sources;
        }
        Set<String> selected = Set.copyOf(selectedSourceIds);
        if (!sources.stream().map(Source::id).collect(Collectors.toSet()).containsAll(selected)) {
            throw new IllegalArgumentException("选中了未知课程来源");
        }
        return sources.stream().map(source -> source.withSelection(selected.contains(source.id()))).toList();
    }

    private LearningSpaceEntity resolveSpace(String ownerId, String spaceId) {
        String id = clean(spaceId);
        if (id == null) {
            id = learningSpaces.current(ownerId).id();
        }
        return spaces.findByIdAndOwnerId(id, ownerId).filter(space -> !space.isArchived())
                .orElseThrow(CourseImportService::spaceNotFound);
    }

    private PreviewResponse response(CourseImportSessionEntity session) {
        return new PreviewResponse(session.getId(), session.getSpaceId(), session.getStatus(), session.getTopic(),
                session.getGoal(), session.getSourceMode(), json.readValue(session.getSourcesJson(), SOURCES),
                json.readValue(session.getOutlineJson(), CourseImportOutline.class),
                json.readValue(session.getWarningsJson(), STRINGS), session.getCreatedAt(), session.getUpdatedAt(),
                resultSummary(session));
    }

    private ConfirmResponse resultSummary(CourseImportSessionEntity session) {
        return session.getResultSummaryJson() == null ? null
                : json.readValue(session.getResultSummaryJson(), ConfirmResponse.class);
    }

    private static ResourceNotFoundException notFound() {
        return new ResourceNotFoundException("课程导入记录不存在");
    }

    private static ResourceNotFoundException spaceNotFound() {
        return new ResourceNotFoundException("学习空间不存在");
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    private static String fit(String value, int length) {
        if (value == null) {
            return null;
        }
        return value.substring(0, value.offsetByCodePoints(0, Math.min(length, value.codePointCount(0, value.length()))));
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
