package com.moxiao.studypilot.learningspace;

import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 学习空间隔离范围解析器（Stage 1A-2b）。
 *
 * <p>供 learning/assessment 域在创建记录时绑定当前激活学习空间，
 * 并在列表查询时按显式 {@code spaceId} 或当前激活空间过滤。
 * 历史 {@code space_id IS NULL} 记录视为归属默认 {@code BUILTIN_TEMPLATE} 空间。</p>
 */
@Component
public class LearningSpaceScopeResolver {

    private final LearningSpaceJpaRepository learningSpaceRepository;

    public LearningSpaceScopeResolver(LearningSpaceJpaRepository learningSpaceRepository) {
        this.learningSpaceRepository = learningSpaceRepository;
    }

    public record Scope(String spaceId, boolean includeLegacyNull, boolean hasAccess) {

        public <T> Specification<T> ownedBy(String ownerId) {
            return (root, query, cb) -> {
                if (!hasAccess) {
                    return cb.disjunction();
                }
                var owner = cb.equal(root.get("ownerId"), ownerId);
                if (spaceId == null) {
                    return includeLegacyNull ? cb.and(owner, cb.isNull(root.get("spaceId"))) : owner;
                }
                var space = cb.equal(root.get("spaceId"), spaceId);
                return cb.and(owner, includeLegacyNull ? cb.or(space, cb.isNull(root.get("spaceId"))) : space);
            };
        }
    }

    public Optional<LearningSpaceEntity> resolveActiveSpace(String ownerId) {
        return learningSpaceRepository
                .findByOwnerIdAndActiveSlot(ownerId, LearningSpaceEntity.CURRENT_ACTIVE_SLOT)
                .filter(space -> !space.isArchived());
    }

    /** 创建记录时应绑定的 spaceId：当前激活空间 ID，无激活空间时为 null。 */
    public String resolveActiveSpaceId(String ownerId) {
        return resolveActiveSpace(ownerId).map(LearningSpaceEntity::getId).orElse(null);
    }

    /**
     * 解析列表查询范围：显式 spaceId 优先（必须归属当前用户），未传时按当前激活空间过滤，
     * 用户无任何激活空间时不过滤。
     */
    public Scope resolveListScope(String ownerId, String explicitSpaceId) {
        if (explicitSpaceId != null && !explicitSpaceId.isBlank()) {
            String spaceId = explicitSpaceId.trim();
            Optional<LearningSpaceEntity> owned = learningSpaceRepository.findByIdAndOwnerId(spaceId, ownerId);
            if (owned.isEmpty()) {
                return new Scope(null, false, false);
            }
            return scopeFor(owned.get());
        }
        Optional<LearningSpaceEntity> active = resolveActiveSpace(ownerId);
        if (active.isEmpty()) {
            return new Scope(null, false, true);
        }
        return scopeFor(active.get());
    }
    public Scope resolveAttemptScope(String ownerId, String spaceId) {
        if (spaceId == null) {
            return learningSpaceRepository
                    .findFirstByOwnerIdAndSpaceTypeOrderByCreatedAtAscIdAsc(ownerId, LearningSpaceType.BUILTIN_TEMPLATE)
                    .map(this::scopeFor)
                    .orElseGet(() -> new Scope(null, true, true));
        }
        return resolveListScope(ownerId, spaceId);
    }

    private Scope scopeFor(LearningSpaceEntity space) {
        return new Scope(space.getId(), space.getSpaceType() == LearningSpaceType.BUILTIN_TEMPLATE, true);
    }
}
