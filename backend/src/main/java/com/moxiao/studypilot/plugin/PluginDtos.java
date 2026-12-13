package com.moxiao.studypilot.plugin;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.List;

public final class PluginDtos {
    private PluginDtos() {}

    public enum Type { FULLSTACK_SANDBOX, EXTERNAL_EMBED }
    public enum FrontendMode { IFRAME_BUNDLE, EXTERNAL_EMBED }
    public enum Status { PENDING_APPROVAL, ENABLED, DISABLED, FAILED }
    public enum Action { INSTALL, VERIFY_FAILED, APPROVE, ENABLE, DISABLE, INVOKE, UNINSTALL }
    public enum AuditStatus { SUCCESS, FAILURE, DENIED }

    public record InstallRequest(JsonNode manifest, String schemaSql, String backendCode, String frontendHtml) {}
    public record InvokeRequest(String method, String path, JsonNode query, JsonNode body, String spaceId) {}
    public record Capability(String id, String name, String description) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Frontend(FrontendMode mode, String html, String externalUrl) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record View(
            String id, String slug, String name, String version, String description, String icon,
            Type pluginType, Status status, String externalUrl, Instant approvedAt, Instant createdAt,
            Instant updatedAt, JsonNode manifest, JsonNode verificationLog, String lastError, List<Audit> auditLogs
    ) {}

    public record Audit(String id, Action action, AuditStatus status, JsonNode detail, Instant createdAt) {}
}
