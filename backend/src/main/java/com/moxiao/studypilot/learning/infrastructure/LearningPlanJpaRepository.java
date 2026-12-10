package com.moxiao.studypilot.learning.infrastructure;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;
import java.util.Optional;

public interface LearningPlanJpaRepository extends JpaRepository<LearningPlanEntity, String>,
        JpaSpecificationExecutor<LearningPlanEntity> {

    Optional<LearningPlanEntity> findByIdAndOwnerId(String id, String ownerId);

    Optional<LearningPlanEntity> findByOwnerIdAndGenerationIdempotencyKey(
            String ownerId,
            String generationIdempotencyKey
    );

    List<LearningPlanEntity> findAllByOwnerIdOrderByCreatedAtDesc(String ownerId);
}
