package com.moxiao.studypilot.learningspace;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.util.Objects;

@Entity
@Table(
        name = "learning_spaces",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_learning_space_active_slot",
                columnNames = {"owner_id", "active_slot"}
        )
)
public class LearningSpaceEntity {

    public static final String CURRENT_ACTIVE_SLOT = "CURRENT";

    @Id
    @Column(nullable = false, length = 36)
    private String id;

    @Column(name = "owner_id", nullable = false, length = 36)
    private String ownerId;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(nullable = false, length = 120)
    private String subject;

    @Column(length = 1000)
    private String description;

    @Column(name = "scope_keywords", length = 1000)
    private String scopeKeywords;

    @Enumerated(EnumType.STRING)
    @Column(name = "space_type", nullable = false, length = 20)
    private LearningSpaceType spaceType;

    @Column(name = "template_id", length = 36)
    private String templateId;

    @Column(name = "user_roadmap_id", length = 36)
    private String userRoadmapId;

    @Column(name = "active_slot", length = 20)
    private String activeSlot;

    @Column(nullable = false)
    private boolean archived;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected LearningSpaceEntity() {
    }

    public LearningSpaceEntity(
            String id,
            String ownerId,
            String name,
            String subject,
            String description,
            String scopeKeywords,
            LearningSpaceType spaceType,
            String templateId,
            String userRoadmapId,
            boolean active,
            Instant now
    ) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.ownerId = Objects.requireNonNull(ownerId, "ownerId must not be null");
        this.name = Objects.requireNonNull(name, "name must not be null");
        this.subject = Objects.requireNonNull(subject, "subject must not be null");
        this.description = description;
        this.scopeKeywords = scopeKeywords;
        this.spaceType = Objects.requireNonNull(spaceType, "spaceType must not be null");
        this.templateId = templateId;
        this.userRoadmapId = userRoadmapId;
        this.activeSlot = active ? CURRENT_ACTIVE_SLOT : null;
        this.archived = false;
        this.createdAt = Objects.requireNonNull(now, "now must not be null");
        this.updatedAt = now;
    }

    public void activate(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        this.activeSlot = CURRENT_ACTIVE_SLOT;
        this.updatedAt = now;
    }

    public void deactivate(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        this.activeSlot = null;
        this.updatedAt = now;
    }

    public void archive(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        this.archived = true;
        this.activeSlot = null;
        this.updatedAt = now;
    }

    public void updateMeta(String name, String subject, String description, String scopeKeywords, Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        if (name != null) {
            this.name = name;
        }
        if (subject != null) {
            this.subject = subject;
        }
        if (description != null) {
            this.description = description;
        }
        if (scopeKeywords != null) {
            this.scopeKeywords = scopeKeywords;
        }
        this.updatedAt = now;
    }

    public void linkRoadmap(String templateId, String userRoadmapId) {
        this.templateId = templateId;
        this.userRoadmapId = userRoadmapId;
    }

    public boolean isActive() {
        return CURRENT_ACTIVE_SLOT.equals(activeSlot);
    }

    public String getId() { return id; }
    public String getOwnerId() { return ownerId; }
    public String getName() { return name; }
    public String getSubject() { return subject; }
    public String getDescription() { return description; }
    public String getScopeKeywords() { return scopeKeywords; }
    public LearningSpaceType getSpaceType() { return spaceType; }
    public String getTemplateId() { return templateId; }
    public String getUserRoadmapId() { return userRoadmapId; }
    public String getActiveSlot() { return activeSlot; }
    public boolean isArchived() { return archived; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
