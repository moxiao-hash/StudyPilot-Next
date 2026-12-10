package com.moxiao.studypilot.assessment.infrastructure;

import com.moxiao.studypilot.assessment.domain.WrongQuestionStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;

public interface WrongQuestionEntryJpaRepository
        extends JpaRepository<WrongQuestionEntryEntity, String>,
        JpaSpecificationExecutor<WrongQuestionEntryEntity> {
    List<WrongQuestionEntryEntity> findAllByOwnerIdAndStatus(
            String ownerId, WrongQuestionStatus status);

    List<WrongQuestionEntryEntity> findAllByOwnerId(String ownerId);

    long countByOwnerIdAndStatus(String ownerId, WrongQuestionStatus status);
}
