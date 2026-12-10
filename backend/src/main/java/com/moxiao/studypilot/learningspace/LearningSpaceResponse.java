package com.moxiao.studypilot.learningspace;

import java.time.Instant;

public record LearningSpaceResponse(
        String id,
        String name,
        String subject,
        String description,
        String scopeKeywords,
        LearningSpaceType spaceType,
        String templateId,
        String userRoadmapId,
        boolean active,
        boolean archived,
        Instant createdAt,
        Instant updatedAt
) {
    public static LearningSpaceResponse from(LearningSpaceEntity entity) {
        return new LearningSpaceResponse(
                entity.getId(),
                entity.getName(),
                entity.getSubject(),
                entity.getDescription(),
                entity.getScopeKeywords(),
                entity.getSpaceType(),
                entity.getTemplateId(),
                entity.getUserRoadmapId(),
                entity.isActive(),
                entity.isArchived(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }
}
