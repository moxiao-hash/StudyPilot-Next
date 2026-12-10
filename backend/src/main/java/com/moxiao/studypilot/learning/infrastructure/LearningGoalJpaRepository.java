package com.moxiao.studypilot.learning.infrastructure;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Optional;

interface LearningGoalJpaRepository extends JpaRepository<LearningGoalEntity, String>,
        JpaSpecificationExecutor<LearningGoalEntity> {

    boolean existsByIdAndOwnerId(String id, String ownerId);

    long countByOwnerId(String ownerId);

    Optional<LearningGoalEntity> findByIdAndOwnerId(String id, String ownerId);
}
