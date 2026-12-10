package com.moxiao.studypilot.courseimport;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

interface CourseImportSessionRepository extends JpaRepository<CourseImportSessionEntity, String> {
    Optional<CourseImportSessionEntity> findByIdAndOwnerId(String id, String ownerId);

    List<CourseImportSessionEntity> findByOwnerIdAndSpaceIdOrderByCreatedAtDescIdDesc(String ownerId, String spaceId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from CourseImportSessionEntity s where s.id = :id and s.ownerId = :ownerId")
    Optional<CourseImportSessionEntity> findOwnedForUpdate(@Param("id") String id, @Param("ownerId") String ownerId);
}
