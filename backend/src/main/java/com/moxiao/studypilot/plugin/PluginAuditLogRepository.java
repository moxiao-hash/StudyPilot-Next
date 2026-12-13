package com.moxiao.studypilot.plugin;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

interface PluginAuditLogRepository extends JpaRepository<PluginAuditLog, String> {
    boolean existsByOwnerIdAndPluginIdAndActionAndStatus(
            String ownerId, String pluginId, PluginDtos.Action action, PluginDtos.AuditStatus status);

    List<PluginAuditLog> findByOwnerIdAndPluginIdOrderByCreatedAtDescIdDesc(String ownerId, String pluginId);
}
