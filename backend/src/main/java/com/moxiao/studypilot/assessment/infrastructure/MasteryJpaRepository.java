package com.moxiao.studypilot.assessment.infrastructure;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.List;

public interface MasteryJpaRepository extends JpaRepository<MasteryEntity, String>,
        JpaSpecificationExecutor<MasteryEntity> {

    List<MasteryEntity> findAllByOwnerIdOrderByScoreAsc(String ownerId);

    long countByOwnerIdAndScoreLessThan(String ownerId, double score);
}
