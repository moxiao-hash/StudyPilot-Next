package com.moxiao.studypilot.learningspace;

import com.moxiao.studypilot.roadmap.domain.AvailabilityStatus;
import com.moxiao.studypilot.roadmap.domain.RoadmapPublicationStatus;
import com.moxiao.studypilot.roadmap.domain.UserRoadmapStatus;
import com.moxiao.studypilot.roadmap.infrastructure.RoadmapModuleEntity;
import com.moxiao.studypilot.roadmap.infrastructure.RoadmapModuleJpaRepository;
import com.moxiao.studypilot.roadmap.infrastructure.RoadmapNodeEntity;
import com.moxiao.studypilot.roadmap.infrastructure.RoadmapNodeJpaRepository;
import com.moxiao.studypilot.roadmap.infrastructure.RoadmapStageEntity;
import com.moxiao.studypilot.roadmap.infrastructure.RoadmapStageJpaRepository;
import com.moxiao.studypilot.roadmap.infrastructure.RoadmapTemplateEntity;
import com.moxiao.studypilot.roadmap.infrastructure.RoadmapTemplateJpaRepository;
import com.moxiao.studypilot.roadmap.infrastructure.UserRoadmapEntity;
import com.moxiao.studypilot.roadmap.infrastructure.UserRoadmapJpaRepository;
import com.moxiao.studypilot.roadmap.infrastructure.UserRoadmapNodeEntity;
import com.moxiao.studypilot.roadmap.infrastructure.UserRoadmapNodeJpaRepository;
import com.moxiao.studypilot.shared.error.ConflictException;
import com.moxiao.studypilot.shared.error.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@Transactional
public class LearningSpaceService {

    private static final String CURRENT = LearningSpaceEntity.CURRENT_ACTIVE_SLOT;

    static final String BUILTIN_NAME = "Java + AI 全栈路线";
    static final String BUILTIN_SUBJECT = "Java + AI";
    static final String BUILTIN_DESCRIPTION = "默认内置的 Java + AI 全栈学习空间";
    static final String BUILTIN_SCOPE_KEYWORDS = "Java, Spring Boot, Python, FastAPI, RAG, Agent";

    private static final Comparator<LearningSpaceEntity> SPACE_ORDER = (a, b) -> {
        int byActive = Boolean.compare(b.isActive(), a.isActive());
        if (byActive != 0) {
            return byActive;
        }
        return a.getCreatedAt().compareTo(b.getCreatedAt());
    };

    private final LearningSpaceJpaRepository spaceRepository;
    private final UserRoadmapJpaRepository userRoadmapRepository;
    private final RoadmapTemplateJpaRepository templateRepository;
    private final RoadmapStageJpaRepository stageRepository;
    private final RoadmapModuleJpaRepository moduleRepository;
    private final RoadmapNodeJpaRepository nodeRepository;
    private final UserRoadmapNodeJpaRepository userRoadmapNodeRepository;

    public LearningSpaceService(
            LearningSpaceJpaRepository spaceRepository,
            UserRoadmapJpaRepository userRoadmapRepository,
            RoadmapTemplateJpaRepository templateRepository,
            RoadmapStageJpaRepository stageRepository,
            RoadmapModuleJpaRepository moduleRepository,
            RoadmapNodeJpaRepository nodeRepository,
            UserRoadmapNodeJpaRepository userRoadmapNodeRepository
    ) {
        this.spaceRepository = spaceRepository;
        this.userRoadmapRepository = userRoadmapRepository;
        this.templateRepository = templateRepository;
        this.stageRepository = stageRepository;
        this.moduleRepository = moduleRepository;
        this.nodeRepository = nodeRepository;
        this.userRoadmapNodeRepository = userRoadmapNodeRepository;
    }

    public List<LearningSpaceResponse> list(String ownerId) {
        return ensureBootstrap(ownerId).stream()
                .sorted(SPACE_ORDER)
                .map(LearningSpaceResponse::from)
                .toList();
    }

    public LearningSpaceResponse current(String ownerId) {
        List<LearningSpaceEntity> spaces = ensureBootstrap(ownerId);
        Optional<LearningSpaceEntity> active = spaces.stream().filter(LearningSpaceEntity::isActive).findFirst();
        if (active.isPresent()) {
            return LearningSpaceResponse.from(active.get());
        }
        // 有未归档空间但无激活空间（例如旧数据）：激活最早创建的一个。
        LearningSpaceEntity fallback = spaces.stream()
                .min(Comparator.comparing(LearningSpaceEntity::getCreatedAt))
                .orElseThrow(() -> new IllegalStateException("学习空间引导失败"));
        switchActiveSpace(ownerId, fallback, Instant.now());
        return LearningSpaceResponse.from(spaceRepository.findById(fallback.getId()).orElse(fallback));
    }

    public LearningSpaceResponse create(String ownerId, CreateLearningSpaceRequest request) {
        // 先引导默认空间，保证 activate=false 时用户仍有激活空间、切换时有可回退空间。
        ensureBootstrap(ownerId);
        boolean activate = request.activate() == null || request.activate();
        Instant now = Instant.now();

        String spaceId = UUID.randomUUID().toString();
        String shortId = spaceId.replace("-", "").substring(0, 8);
        String templateId = UUID.randomUUID().toString();
        String userRoadmapId = UUID.randomUUID().toString();
        String roadmapCode = "custom-" + shortId;
        String stageId = roadmapCode + "-S1";
        String moduleId = roadmapCode + "-M1";
        String nodeId = roadmapCode + "-N1";

        String name = request.name().trim();
        String subject = request.subject().trim();
        String description = request.description();
        String templateDescription = description == null || description.isBlank() ? name : description;

        RoadmapTemplateEntity template = new RoadmapTemplateEntity(
                templateId,
                roadmapCode,
                1,
                name,
                templateDescription,
                RoadmapPublicationStatus.PUBLISHED,
                checksum(roadmapCode + ":" + name + ":" + subject),
                now,
                ownerId,
                spaceId
        );
        templateRepository.saveAndFlush(template);

        stageRepository.saveAndFlush(new RoadmapStageEntity(
                stageId,
                templateId,
                "S1",
                1,
                name + "起步阶段",
                templateDescription,
                "完成起步项目"
        ));

        moduleRepository.saveAndFlush(new RoadmapModuleEntity(
                moduleId,
                templateId,
                stageId,
                "M1",
                1,
                name + "起步模块",
                templateDescription
        ));

        nodeRepository.saveAndFlush(new RoadmapNodeEntity(
                nodeId,
                templateId,
                stageId,
                moduleId,
                "N1",
                1,
                name + "起步节点",
                "[\"完成起步学习\"]",
                "[]",
                "[]",
                "[\"" + subject + "\"]",
                "{\"required\":false}",
                "[]",
                60,
                30,
                "EASY",
                true
        ));

        UserRoadmapEntity userRoadmap = new UserRoadmapEntity(userRoadmapId, ownerId, templateId, now);
        userRoadmap.assignToSpace(spaceId);
        if (!activate) {
            // 新构造默认 ACTIVE+CURRENT；未激活时先归档，避免 uk_user_roadmap_active_slot 冲突。
            userRoadmap.archive(now);
        }

        LearningSpaceEntity space = new LearningSpaceEntity(
                spaceId,
                ownerId,
                name,
                subject,
                description,
                request.scopeKeywords(),
                LearningSpaceType.CUSTOM,
                templateId,
                userRoadmapId,
                false,
                now
        );

        if (activate) {
            deactivateCurrentSpaceAndRoadmap(ownerId, userRoadmapId, now);
            userRoadmapRepository.saveAndFlush(userRoadmap);
            space.activate(now);
        } else {
            userRoadmapRepository.saveAndFlush(userRoadmap);
        }
        spaceRepository.saveAndFlush(space);

        userRoadmapNodeRepository.saveAndFlush(new UserRoadmapNodeEntity(
                UUID.randomUUID().toString(),
                userRoadmapId,
                nodeId,
                ownerId,
                templateId,
                AvailabilityStatus.AVAILABLE,
                false,
                now
        ));

        return LearningSpaceResponse.from(space);
    }

    public void attachImportedRoadmap(LearningSpaceEntity target, UserRoadmapEntity roadmap, Instant now) {
        if (target.getSpaceType() != LearningSpaceType.CUSTOM || target.isArchived()) {
            throw new ConflictException("只能将导入课程绑定到未归档的自定义空间");
        }
        roadmap.assignToSpace(target.getId());
        if (target.isActive()) {
            deactivateCurrentSpaceAndRoadmap(target.getOwnerId(), roadmap.getId(), now);
            target.activate(now);
        } else {
            roadmap.archive(now);
        }
        userRoadmapRepository.saveAndFlush(roadmap);
        target.linkRoadmap(roadmap.getTemplateId(), roadmap.getId());
        spaceRepository.saveAndFlush(target);
    }

    public LearningSpaceResponse activate(String ownerId, String spaceId) {
        LearningSpaceEntity target = findOwnedForUpdate(ownerId, spaceId);
        if (target.isArchived()) {
            throw new ConflictException("学习空间已归档，无法激活");
        }
        Instant now = Instant.now();
        switchActiveSpace(ownerId, target, now);
        return LearningSpaceResponse.from(spaceRepository.findById(target.getId()).orElse(target));
    }

    public LearningSpaceResponse update(String ownerId, String spaceId, UpdateLearningSpaceRequest request) {
        LearningSpaceEntity space = findOwned(ownerId, spaceId);
        if (space.isArchived()) {
            throw new ResourceNotFoundException("学习空间不存在");
        }
        String name = normalizeOptional(request.name());
        String subject = normalizeOptional(request.subject());
        if (request.name() != null && name.isBlank()) {
            throw new IllegalArgumentException("学习空间名称不能为空");
        }
        if (request.subject() != null && subject.isBlank()) {
            throw new IllegalArgumentException("学习空间学科不能为空");
        }
        space.updateMeta(name, subject, request.description(), request.scopeKeywords(), Instant.now());
        return LearningSpaceResponse.from(spaceRepository.save(space));
    }

    public void archive(String ownerId, String spaceId) {
        LearningSpaceEntity target = findOwnedForUpdate(ownerId, spaceId);
        if (target.getSpaceType() == LearningSpaceType.BUILTIN_TEMPLATE) {
            throw new ConflictException("默认内置学习空间不可归档");
        }
        if (target.isArchived()) {
            throw new ConflictException("学习空间已归档");
        }
        List<LearningSpaceEntity> unarchived = spaceRepository.findAllByOwnerIdAndArchivedFalse(ownerId);
        if (unarchived.size() <= 1) {
            throw new ConflictException("最后一个学习空间不可归档");
        }
        Instant now = Instant.now();
        if (target.isActive()) {
            String targetId = target.getId();
            LearningSpaceEntity fallback = unarchived.stream()
                    .filter(s -> !s.getId().equals(targetId))
                    .min(Comparator.comparing(LearningSpaceEntity::getCreatedAt))
                    .orElseThrow(() -> new ConflictException("最后一个学习空间不可归档"));
            switchActiveSpace(ownerId, fallback, now);
            // switchActiveSpace 已将 target 路线归档并清除其 active_slot；重置后以归档状态落盘。
            target = spaceRepository.findByIdAndOwnerIdForUpdate(spaceId, ownerId).orElse(target);
        }
        target.archive(now);
        spaceRepository.saveAndFlush(target);
    }

    // ---- 内部 ----

    private List<LearningSpaceEntity> ensureBootstrap(String ownerId) {
        List<LearningSpaceEntity> unarchived = spaceRepository.findAllByOwnerIdAndArchivedFalse(ownerId);
        if (!unarchived.isEmpty()) {
            return unarchived;
        }
        Instant now = Instant.now();
        Optional<UserRoadmapEntity> activeRoadmap = userRoadmapRepository.findByOwnerIdAndActiveSlot(ownerId, CURRENT);
        String templateId = activeRoadmap.map(UserRoadmapEntity::getTemplateId).orElse(null);
        String userRoadmapId = activeRoadmap.map(UserRoadmapEntity::getId).orElse(null);
        String spaceId = UUID.randomUUID().toString();
        LearningSpaceEntity builtin = new LearningSpaceEntity(
                spaceId,
                ownerId,
                BUILTIN_NAME,
                BUILTIN_SUBJECT,
                BUILTIN_DESCRIPTION,
                BUILTIN_SCOPE_KEYWORDS,
                LearningSpaceType.BUILTIN_TEMPLATE,
                templateId,
                userRoadmapId,
                true,
                now
        );
        LearningSpaceEntity saved = spaceRepository.saveAndFlush(builtin);
        activeRoadmap.ifPresent(roadmap -> {
            if (roadmap.getSpaceId() == null) {
                roadmap.assignToSpace(spaceId);
                userRoadmapRepository.save(roadmap);
            }
        });
        return List.of(saved);
    }

    private void switchActiveSpace(String ownerId, LearningSpaceEntity target, Instant now) {
        deactivateCurrentSpaceAndRoadmap(ownerId, target.getUserRoadmapId(), now);
        target.activate(now);
        spaceRepository.saveAndFlush(target);
        if (target.getUserRoadmapId() != null) {
            userRoadmapRepository.findById(target.getUserRoadmapId())
                    .filter(r -> r.getOwnerId().equals(ownerId))
                    .ifPresent(roadmap -> {
                        roadmap.assignToSpace(target.getId());
                        if (roadmap.getStatus() != UserRoadmapStatus.ACTIVE || !CURRENT.equals(roadmap.getActiveSlot())) {
                            roadmap.reactivate(now);
                        }
                        userRoadmapRepository.saveAndFlush(roadmap);
                    });
        }
    }

    /**
     * 先清除旧激活空间与旧激活路线的 active_slot 并 flush，再激活新空间，
     * 避免 uk_learning_space_active_slot / uk_user_roadmap_active_slot 及 V24 check 约束冲突。
     */
    private void deactivateCurrentSpaceAndRoadmap(String ownerId, String keepUserRoadmapId, Instant now) {
        spaceRepository.findByOwnerIdAndActiveSlotForUpdate(ownerId, CURRENT).ifPresent(current -> {
            current.deactivate(now);
            spaceRepository.saveAndFlush(current);
        });
        userRoadmapRepository.findByOwnerIdAndActiveSlotForUpdate(ownerId, CURRENT).ifPresent(current -> {
            if (keepUserRoadmapId == null || !keepUserRoadmapId.equals(current.getId())) {
                current.archive(now);
                userRoadmapRepository.saveAndFlush(current);
            }
        });
    }

    private LearningSpaceEntity findOwned(String ownerId, String spaceId) {
        return spaceRepository.findByIdAndOwnerId(spaceId, ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("学习空间不存在"));
    }

    private LearningSpaceEntity findOwnedForUpdate(String ownerId, String spaceId) {
        return spaceRepository.findByIdAndOwnerIdForUpdate(spaceId, ownerId)
                .orElseThrow(() -> new ResourceNotFoundException("学习空间不存在"));
    }

    private static String normalizeOptional(String value) {
        return value == null ? null : value.trim();
    }

    private static String checksum(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
