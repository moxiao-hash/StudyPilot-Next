package com.moxiao.studypilot.plugin;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

import static com.moxiao.studypilot.plugin.PluginDtos.Action;
import static com.moxiao.studypilot.plugin.PluginDtos.AuditStatus;

@Entity
@Table(name = "plugin_audit_logs", indexes = @Index(
        name = "idx_plugin_audit_owner_plugin", columnList = "owner_id, plugin_id, created_at"))
class PluginAuditLog {
    @Id
    @Column(length = 36)
    String id;
    @Column(nullable = false, length = 36)
    String pluginId;
    @Column(nullable = false, length = 36)
    String ownerId;
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 24)
    Action action;
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 16)
    AuditStatus status;
    @Column(columnDefinition = "LONGTEXT")
    String detailJson;
    @Column(nullable = false)
    Instant createdAt;

    protected PluginAuditLog() {}

    PluginAuditLog(UserPlugin plugin, Action action, AuditStatus status, String detailJson) {
        this.id = UUID.randomUUID().toString();
        this.pluginId = plugin.id;
        this.ownerId = plugin.ownerId;
        this.action = action;
        this.status = status;
        this.detailJson = detailJson;
        this.createdAt = Instant.now();
    }
}
