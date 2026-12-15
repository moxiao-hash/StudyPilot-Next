package com.moxiao.studypilot.plugin;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.util.List;
import java.util.Set;
import java.util.stream.StreamSupport;
import java.util.regex.Pattern;

import static com.moxiao.studypilot.plugin.PluginDtos.FrontendMode;
import static com.moxiao.studypilot.plugin.PluginDtos.Type;

record PluginManifest(
        ObjectNode json, String slug, String name, String version, String description, String icon,
        Type type, FrontendMode mode, String frontendEntry, String externalUrl
) {
    private static final Pattern SLUG = Pattern.compile("[a-z0-9][a-z0-9-]{1,47}");
    private static final Pattern FRONTEND_ENTRY = Pattern.compile("frontend/(?:[a-zA-Z0-9_][a-zA-Z0-9_.-]*/)*[a-zA-Z0-9_][a-zA-Z0-9_.-]*\\.html");
    private static final Set<String> METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE");

    static PluginManifest parse(JsonNode input) {
        ObjectNode manifest = requireObject(input, "manifest").deepCopy();
        requiredText(manifest, "schemaVersion", 20);
        String slug = requiredText(manifest, "slug", 48);
        if (!SLUG.matcher(slug).matches()) {
            throw invalid("slug");
        }
        String name = requiredText(manifest, "name", 120);
        String version = requiredText(manifest, "version", 100);
        String description = requiredText(manifest, "description", 500);
        if (!manifest.has("icon")) {
            manifest.put("icon", "🧩");
        }
        String icon = requiredText(manifest, "icon", 16);
        Type type = enumValue(Type.class, manifest, "pluginType");
        ObjectNode frontend = requireObject(manifest.path("frontend"), "frontend");
        FrontendMode mode = enumValue(FrontendMode.class, frontend, "mode");
        String frontendEntry = null;
        String externalUrl = null;
        if (mode == FrontendMode.IFRAME_BUNDLE) {
            if (!frontend.has("entry")) {
                frontend.put("entry", "frontend/index.html");
            }
            frontendEntry = requiredText(frontend, "entry", 255);
            if (!FRONTEND_ENTRY.matcher(frontendEntry).matches()) {
                throw invalid("frontend.entry");
            }
        } else {
            externalUrl = requiredText(frontend, "externalUrl", 1000);
            URI uri = URI.create(externalUrl);
            if (!externalUrl.startsWith("https://") || uri.getHost() == null || uri.getUserInfo() != null
                    || uri.getPort() == 0 || uri.getPort() > 65535) {
                throw invalid("frontend.externalUrl");
            }
        }

        JsonNode backend = manifest.path("backend");
        if (type == Type.FULLSTACK_SANDBOX || (!backend.isMissingNode() && !backend.isNull())) {
            requireObject(backend, "backend");
            requiredText(backend, "runtime", 64);
            requiredText(backend, "entry", 255);
            if (!backend.path("routes").isArray()) {
                throw invalid("backend.routes");
            }
            for (JsonNode route : backend.path("routes")) {
                requireObject(route, "backend.routes");
                requiredText(route, "method", 16);
                requiredText(route, "path", 1000);
                requiredText(route, "summary", 1000);
            }
        }
        ObjectNode permissions = requireObject(manifest.path("permissions"), "permissions");
        requiredText(permissions, "storage", 64);
        requiredText(permissions, "network", 64);
        return new PluginManifest(manifest, slug, name, version, description, icon,
                type, mode, frontendEntry, externalUrl);
    }

    boolean declares(String method, String path) {
        if (!METHODS.contains(method) || !path.startsWith("/")) {
            return false;
        }
        for (JsonNode route : json.path("backend").path("routes")) {
            if (method.equals(route.path("method").asText()) && path.equals(route.path("path").asText())) {
                return true;
            }
        }
        return false;
    }

    List<PluginDtos.Tool> tools(String pluginId) {
        return StreamSupport.stream(json.path("agentTools").spliterator(), false)
                .map(tool -> {
                    JsonNode route = tool.path("route");
                    return new PluginDtos.Tool(pluginId, slug, tool.path("name").asText(),
                            tool.path("description").asText(),
                            new PluginDtos.Route(route.path("method").asText(), route.path("path").asText()),
                            tool.path("inputSchema"));
                })
                .filter(tool -> !tool.name().isBlank() && declares(tool.route().method(), tool.route().path()))
                .toList();
    }

    private static ObjectNode requireObject(JsonNode node, String field) {
        if (node instanceof ObjectNode object) {
            return object;
        }
        throw invalid(field);
    }

    private static String requiredText(JsonNode node, String field, int maxLength) {
        JsonNode value = node.path(field);
        if (!value.isTextual()) {
            throw invalid(field);
        }
        String text = value.asText();
        if (text.isBlank() || text.codePointCount(0, text.length()) > maxLength) {
            throw invalid(field);
        }
        return text;
    }

    private static <T extends Enum<T>> T enumValue(Class<T> type, JsonNode node, String field) {
        return Enum.valueOf(type, requiredText(node, field, 32));
    }

    private static IllegalArgumentException invalid(String field) {
        return new IllegalArgumentException("插件清单字段无效或缺失：" + field);
    }
}
