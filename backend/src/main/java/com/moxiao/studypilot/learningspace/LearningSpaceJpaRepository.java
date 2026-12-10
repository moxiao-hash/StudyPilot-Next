package com.moxiao.studypilot.learningspace;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface LearningSpaceJpaRepository extends JpaRepository<LearningSpaceEntity, String> {

    List<LearningSpaceEntity> findAllByOwnerId(String ownerId);

    List<LearningSpaceEntity> findAllByOwnerIdAndArchivedFalse(String ownerId);

    Optional<LearningSpaceEntity> findByIdAndOwnerId(String id, String ownerId);

    Optional<LearningSpaceEntity> findByOwnerIdAndActiveSlot(String ownerId, String activeSlot);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select space from LearningSpaceEntity space where space.id = :id and space.ownerId = :ownerId")
    Optional<LearningSpaceEntity> findByIdAndOwnerIdForUpdate(
            @Param("id") String id,
            @Param("ownerId") String ownerId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select space from LearningSpaceEntity space where space.ownerId = :ownerId and space.activeSlot = :activeSlot")
    Optional<LearningSpaceEntity> findByOwnerIdAndActiveSlotForUpdate(
            @Param("ownerId") String ownerId,
            @Param("activeSlot") String activeSlot
    );

    Optional<LearningSpaceEntity> findFirstByOwnerIdAndSpaceTypeOrderByCreatedAtAscIdAsc(
            String ownerId, LearningSpaceType type
    );

    long countByOwnerId(String ownerId);
}
