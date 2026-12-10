package com.moxiao.studypilot.material.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.moxiao.studypilot.material.domain.MaterialCategory;
import com.moxiao.studypilot.material.domain.MaterialJobStatus;
import com.moxiao.studypilot.material.domain.MaterialType;
import com.moxiao.studypilot.material.infrastructure.MaterialEntity;
import com.moxiao.studypilot.material.infrastructure.MaterialProcessingJobEntity;
import com.moxiao.studypilot.user.domain.PrivacyLevel;

import java.time.Instant;

public record MaterialJobResponse(
        String jobId,
        String materialId,
        String ownerId,
        String title,
        MaterialType materialType,
        MaterialCategory category,
        PrivacyLevel privacyLevel,
        String sourceUrl,
        String originalFilename,
        String mediaType,
        MaterialJobStatus status,
        int attemptCount,
        Instant leaseExpiresAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) String spaceId,
        @JsonInclude(JsonInclude.Include.NON_NULL) String spaceSubject
) {
    public static MaterialJobResponse from(
            MaterialProcessingJobEntity job,
            MaterialEntity material
    ) {
        return from(job, material, null, null);
    }

    public static MaterialJobResponse from(
            MaterialProcessingJobEntity job,
            MaterialEntity material,
            String spaceId,
            String spaceSubject
    ) {
        return new MaterialJobResponse(
                job.getId(),
                material.getId(),
                material.getOwnerId(),
                material.getTitle(),
                material.getMaterialType(),
                material.getCategory(),
                material.getPrivacyLevel(),
                material.getSourceUrl(),
                material.getOriginalFilename(),
                material.getMediaType(),
                job.getStatus(),
                job.getAttemptCount(),
                job.getLeaseExpiresAt(),
                spaceId,
                spaceSubject
        );
    }
}
