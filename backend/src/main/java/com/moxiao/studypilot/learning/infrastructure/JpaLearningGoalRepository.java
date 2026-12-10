package com.moxiao.studypilot.learning.infrastructure;

import com.moxiao.studypilot.learning.domain.LearningGoal;
import com.moxiao.studypilot.learning.domain.LearningGoalRepository;
import com.moxiao.studypilot.learningspace.LearningSpaceScopeResolver;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.Optional;

@Repository
public class JpaLearningGoalRepository implements LearningGoalRepository {

    private final LearningGoalJpaRepository jpaRepository;

    private final LearningSpaceScopeResolver spaceResolver;

    public JpaLearningGoalRepository(
            LearningGoalJpaRepository jpaRepository, LearningSpaceScopeResolver spaceResolver
    ) {
        this.spaceResolver = spaceResolver;
        this.jpaRepository = jpaRepository;
    }

    @Override
    @Transactional
    public LearningGoal save(String ownerId, LearningGoal goal) {
        Instant now = Instant.now();
        String id = goal.id().toString();
        LearningGoalEntity entity = jpaRepository.findByIdAndOwnerId(id, ownerId).orElseGet(() -> {
            LearningGoalEntity created = new LearningGoalEntity(
                    id, ownerId, goal.title(), goal.targetDate(), goal.weeklyStudyHours(), goal.status(), now, now
            );
            created.assignSpace(spaceResolver.resolveActiveSpaceId(ownerId));
            return created;
        });
        entity.update(goal.title(), goal.targetDate(), goal.weeklyStudyHours(), now);
        return toDomain(jpaRepository.save(entity));
    }

    @Override
    @Transactional(readOnly = true)
    public List<LearningGoal> findAllByOwnerId(String ownerId, String spaceId) {
        return jpaRepository.findAll(spaceResolver.resolveListScope(ownerId, spaceId).ownedBy(ownerId),
                        Sort.by(Sort.Direction.DESC, "createdAt")).stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public boolean existsByIdAndOwnerId(String id, String ownerId) {
        return jpaRepository.existsByIdAndOwnerId(id, ownerId);
    }

    @Override
    public long countByOwnerId(String ownerId) {
        return jpaRepository.countByOwnerId(ownerId);
    }

    @Override
    public Optional<LearningGoal> findByIdAndOwnerId(String id, String ownerId) {
        return jpaRepository.findByIdAndOwnerId(id, ownerId).map(this::toDomain);
    }

    @Override
    public void deleteByIdAndOwnerId(String id, String ownerId) {
        jpaRepository.findByIdAndOwnerId(id, ownerId).ifPresent(jpaRepository::delete);
    }

    private LearningGoal toDomain(LearningGoalEntity entity) {
        return new LearningGoal(
                UUID.fromString(entity.getId()),
                entity.getTitle(),
                entity.getTargetDate(),
                entity.getWeeklyStudyHours(),
                entity.getStatus()
        );
    }
}
