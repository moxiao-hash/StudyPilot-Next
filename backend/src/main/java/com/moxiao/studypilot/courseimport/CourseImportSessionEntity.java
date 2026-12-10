package com.moxiao.studypilot.courseimport;

import com.moxiao.studypilot.courseimport.CourseImportDtos.SourceMode;
import com.moxiao.studypilot.courseimport.CourseImportDtos.Status;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "course_import_sessions", indexes = @Index(
        name = "idx_course_import_owner_space", columnList = "owner_id, space_id, created_at"))
class CourseImportSessionEntity {
    @Id
    @Column(length = 36)
    private String id;
    @Column(nullable = false, length = 36)
    private String ownerId;
    @Column(nullable = false, length = 36)
    private String spaceId;
    @Column(nullable = false, length = 200)
    private String topic;
    @Column(length = 1000)
    private String goal;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private SourceMode sourceMode;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private Status status;
    @Column(columnDefinition = "LONGTEXT")
    private String specifiedUrlsJson;
    @Column(nullable = false, columnDefinition = "LONGTEXT")
    private String sourcesJson;
    @Column(nullable = false, columnDefinition = "LONGTEXT")
    private String outlineJson;
    @Column(columnDefinition = "LONGTEXT")
    private String warningsJson;
    @Column(columnDefinition = "LONGTEXT")
    private String resultSummaryJson;
    @Column(nullable = false)
    private Instant createdAt;
    @Column(nullable = false)
    private Instant updatedAt;

    protected CourseImportSessionEntity() {}

    CourseImportSessionEntity(String id, String ownerId, String spaceId, String topic, String goal,
                              SourceMode sourceMode, String specifiedUrlsJson, String sourcesJson,
                              String outlineJson, String warningsJson, Instant now) {
        this.id = id;
        this.ownerId = ownerId;
        this.spaceId = spaceId;
        this.topic = topic;
        this.goal = goal;
        this.sourceMode = sourceMode;
        this.status = Status.WAITING_CONFIRMATION;
        this.specifiedUrlsJson = specifiedUrlsJson;
        this.sourcesJson = sourcesJson;
        this.outlineJson = outlineJson;
        this.warningsJson = warningsJson;
        this.createdAt = now;
        this.updatedAt = now;
    }

    void confirm(String spaceId, String selectedSourcesJson, String outlineJson, String resultSummaryJson, Instant now) {
        this.spaceId = spaceId;
        this.sourcesJson = selectedSourcesJson;
        this.outlineJson = outlineJson;
        this.resultSummaryJson = resultSummaryJson;
        this.status = Status.CONFIRMED;
        this.updatedAt = now;
    }

    String getId() { return id; }
    String getSpaceId() { return spaceId; }
    String getTopic() { return topic; }
    String getGoal() { return goal; }
    SourceMode getSourceMode() { return sourceMode; }
    Status getStatus() { return status; }
    String getSourcesJson() { return sourcesJson; }
    String getOutlineJson() { return outlineJson; }
    String getWarningsJson() { return warningsJson; }
    String getResultSummaryJson() { return resultSummaryJson; }
    Instant getCreatedAt() { return createdAt; }
    Instant getUpdatedAt() { return updatedAt; }
}
