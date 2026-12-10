package com.moxiao.studypilot.material.infrastructure;

import com.moxiao.studypilot.material.domain.MaterialProcessingStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface MaterialJpaRepository extends JpaRepository<MaterialEntity, String> {

    List<MaterialEntity> findAllByOwnerIdOrderByCreatedAtDesc(String ownerId);

    List<MaterialEntity> findAllByOwnerIdAndSpaceIdOrderByCreatedAtDesc(String ownerId, String spaceId);

    @Query("""
            select m from MaterialEntity m
            where m.ownerId = :ownerId
              and (m.spaceId = :spaceId or m.spaceId is null)
            order by m.createdAt desc
            """)
    List<MaterialEntity> findAllByOwnerIdAndSpaceIdOrNullOrderByCreatedAtDesc(
            @Param("ownerId") String ownerId,
            @Param("spaceId") String spaceId
    );

    Optional<MaterialEntity> findByIdAndOwnerId(String id, String ownerId);

    Optional<MaterialEntity> findFirstByOwnerIdAndTitle(String ownerId, String title);

    long countByOwnerIdAndProcessingStatus(
            String ownerId,
            MaterialProcessingStatus processingStatus
    );
}
