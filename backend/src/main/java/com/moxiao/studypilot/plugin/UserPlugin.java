package com.moxiao.studypilot.plugin;

import com.moxiao.studypilot.shared.error.ConflictException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

import static com.moxiao.studypilot.plugin.PluginDtos.Status;
import static com.moxiao.studypilot.plugin.PluginDtos.Type;

@Entity
@Table(name = "user_plugins",
        uniqueConstraints = @UniqueConstraint(name = "uk_user_plugins_owner_slug", columnNames = {"owner_id", "slug"}),
        indexes = @Index(name = "idx_user_plugins_owner_status", columnList = "owner_id, status"))
class UserPlugin {
    @Id
    @Column(length = 36)
    String id;
    @Column(nullable = false, length = 36)
    String ownerId;
    @Column(nullable = false, length = 48)
    String slug;
    @Column(nullable = false, length = 120)
    String name;
    @Column(nullable = false, length = 100)
    String version;
    @Column(nullable = false, length = 500)
    String description;
    @Column(nullable = false, length = 32)
    String icon;
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 24)
    Type pluginType;
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 24)
    Status status;
    @Column(nullable = false, columnDefinition = "LONGTEXT")
    String manifestJson;
    @Column(nullable = false, length = 500)
    String bundlePath;
    @Column(length = 1000)
    String externalUrl;
    @Column(columnDefinition = "LONGTEXT")
    String verificationLog;
    @Column(columnDefinition = "TEXT")
    String lastError;
    Instant approvedAt;
    @Column(nullable = false)
    Instant createdAt;
    @Column(nullable = false)
    Instant updatedAt;

    protected UserPlugin() {}

    UserPlugin(String id, String ownerId, PluginManifest manifest, String manifestJson,
               String bundlePath, String verificationLog, String lastError, Instant now) {
        this.id = id;
        this.ownerId = ownerId;
        this.bundlePath = bundlePath;
        this.createdAt = now;
        replaceManifest(manifest, manifestJson, verificationLog, lastError, now);
    }

    void replaceManifest(PluginManifest manifest, String manifestJson, String verificationLog, String lastError,
                         Instant now) {
        this.slug = manifest.slug();
        this.name = manifest.name();
        this.version = manifest.version();
        this.description = manifest.description();
        this.icon = manifest.icon();
        this.pluginType = manifest.type();
        this.externalUrl = manifest.externalUrl();
        this.status = lastError == null ? Status.PENDING_APPROVAL : Status.FAILED;
        this.manifestJson = manifestJson;
        this.approvedAt = null;
        this.verificationLog = verificationLog;
        this.lastError = lastError;
        this.updatedAt = now;
    }

    void requireStatus(Status expected) {
        if (status != expected) {
            throw new ConflictException("当前插件状态不允许此操作");
        }
    }

    void approve(Instant now) {
        status = Status.ENABLED;
        approvedAt = now;
        updatedAt = now;
        lastError = null;
    }

    void enable(Instant now) {
        status = Status.ENABLED;
        updatedAt = now;
    }

    void disable(Instant now) {
        status = Status.DISABLED;
        updatedAt = now;
    }
}
