package com.moxiao.studypilot.plugin;

import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.util.List;
import java.util.Map;

final class PluginInspectionTopics {
    static final List<String> KEYS = List.of("manifest.v1", "python-db-api", "frontend-bridge-sdk",
            "external-embed-rules", "agent-tools-l2");

    private static final Map<String, String> CONTENT = Map.of(
            "manifest.v1", """
                    manifest.json uses schemaVersion 1.0. Use a unique slug and a semantic version.
                    FULLSTACK_SANDBOX declares IFRAME_BUNDLE, python-sqlite and isolated-sqlite with network none.
                    EXTERNAL_EMBED declares an HTTPS externalUrl and has no backend.
                    """,
            "python-db-api", """
                    Define handle(request, db) in backend/handler.py. Read request["method"], request["path"],
                    request["query"] or request["body"]. Return {"status": 200, "body": ...} with optional headers.
                    Use db.query(sql, params), db.query_one(sql, params) and db.execute(sql, params).
                    Bind values through params. Put idempotent table setup in schema.sql.
                    """,
            "frontend-bridge-sdk", """
                    Put inline CSS and JS in frontend/index.html. Call window.StudyPilotPlugin.invoke(method, path, payload).
                    GET uses payload as query. Other methods use payload as body. Check the returned status before body.
                    The sandboxed iframe has an opaque origin and the bridge communicates over MessageChannel.
                    """,
            "external-embed-rules", """
                    Use frontend.mode EXTERNAL_EMBED with an absolute HTTPS externalUrl and no credentials.
                    Set permissions to {"storage":"none","network":"embed-only"}. Use analyze-embed to check
                    frame policy headers. Embedding depends on the target site's policy.
                    """,
            "agent-tools-l2", """
                    Declare agentTools entries with name, description, inputSchema and route {method,path}.
                    Each route must exist in backend.routes. Only enabled tools owned by the caller are listed.
                    Passing arguments invokes the declared route. GET uses arguments as query, others as body.
                    """);

    private PluginInspectionTopics() {}

    static ObjectNode read(String topic, ObjectMapper mapper) throws IOException {
        ObjectNode response = mapper.createObjectNode().put("topic", topic).put("content", CONTENT.get(topic));
        if ("manifest.v1".equals(topic)) {
            try (var input = new ClassPathResource("plugin-contracts/plugin-manifest.v1.schema.json").getInputStream()) {
                response.set("schema", mapper.readTree(input));
            }
        }
        return response;
    }
}
