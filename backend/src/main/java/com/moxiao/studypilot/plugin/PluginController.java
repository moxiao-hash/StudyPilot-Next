package com.moxiao.studypilot.plugin;

import com.moxiao.studypilot.auth.security.AuthenticatedUser;
import com.moxiao.studypilot.shared.api.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.List;

import static com.moxiao.studypilot.plugin.PluginDtos.*;

@RestController
@RequestMapping("/api/plugins")
public class PluginController {
    private static final int MAX_INSTALL_JSON_BYTES = 4 * PluginStorageService.MAX_BUNDLE_BYTES;

    private final PluginService plugins;
    private final ObjectMapper mapper;
    private final ExternalEmbedAnalyzer embeds;

    public PluginController(PluginService plugins, ObjectMapper mapper, ExternalEmbedAnalyzer embeds) {
        this.plugins = plugins;
        this.mapper = mapper;
        this.embeds = embeds;
    }

    @GetMapping("/core-capabilities")
    public List<Capability> coreCapabilities() {
        return plugins.coreCapabilities();
    }

    @GetMapping
    public List<View> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return plugins.list(user.id());
    }

    @GetMapping("/{pluginId}")
    public View get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String pluginId) {
        return plugins.get(user.id(), pluginId);
    }

    @GetMapping("/inspect/list")
    public Inspection inspectList(@AuthenticationPrincipal AuthenticatedUser user) {
        return plugins.inspectList(user.id());
    }

    @GetMapping("/inspect/query")
    public JsonNode inspectQuery(@AuthenticationPrincipal AuthenticatedUser user, @RequestParam String topic) {
        return plugins.inspectQuery(user.id(), topic);
    }

    @PostMapping("/verify")
    public PluginRuntime.Report verify(InputStream body) {
        return plugins.verify(readJson(body, VerifyRequest.class, MAX_INSTALL_JSON_BYTES));
    }

    @PostMapping("/analyze-embed")
    public EmbedAnalysis analyzeEmbed(InputStream body) {
        return embeds.analyze(readJson(body, EmbedRequest.class, 8192));
    }

    @PutMapping("/{pluginId}")
    public View update(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String pluginId, InputStream body) {
        return plugins.update(user.id(), pluginId, () -> readJson(body, InstallRequest.class, MAX_INSTALL_JSON_BYTES));
    }

    @GetMapping("/agent-tools")
    public List<Tool> agentTools(@AuthenticationPrincipal AuthenticatedUser user) {
        return plugins.agentTools(user.id());
    }

    @PostMapping("/agent-tools/{pluginSlug}/{toolName}/invoke")
    public PluginRuntime.Result invokeTool(@AuthenticationPrincipal AuthenticatedUser user,
                                           @PathVariable String pluginSlug, @PathVariable String toolName,
                                           InputStream body) {
        return plugins.invokeTool(user.id(), pluginSlug, toolName, () -> readJson(body, ToolRequest.class,
                SubprocessPluginRuntime.MAX_INPUT_BYTES));
    }

    @ExceptionHandler(PluginService.RejectedBundle.class)
    @ResponseStatus(HttpStatus.UNPROCESSABLE_CONTENT)
    public PluginRuntime.Report rejectedUpdate(PluginService.RejectedBundle failure) {
        return failure.report;
    }

    @PostMapping("/install")
    @ResponseStatus(HttpStatus.CREATED)
    public View install(@AuthenticationPrincipal AuthenticatedUser user, InputStream body) {
        return plugins.install(user.id(), readJson(body, InstallRequest.class, MAX_INSTALL_JSON_BYTES));
    }

    @PostMapping("/install-example/{exampleCode}")
    @ResponseStatus(HttpStatus.CREATED)
    public View installExample(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String exampleCode) {
        return plugins.installExample(user.id(), exampleCode);
    }

    @PostMapping("/{pluginId}/approve")
    public View approve(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String pluginId) {
        return plugins.approve(user.id(), pluginId);
    }

    @PostMapping("/{pluginId}/enable")
    public View enable(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String pluginId) {
        return plugins.enable(user.id(), pluginId);
    }

    @PostMapping("/{pluginId}/disable")
    public View disable(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String pluginId) {
        return plugins.disable(user.id(), pluginId);
    }

    @GetMapping("/{pluginId}/frontend")
    public Frontend frontend(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String pluginId) {
        return plugins.frontend(user.id(), pluginId);
    }

    @PostMapping("/{pluginId}/invoke")
    public PluginRuntime.Result invoke(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String pluginId,
                                       InputStream body) {
        return plugins.invoke(user.id(), pluginId, () -> readJson(body, InvokeRequest.class,
                SubprocessPluginRuntime.MAX_INPUT_BYTES));
    }

    @DeleteMapping("/{pluginId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void uninstall(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable String pluginId) {
        plugins.uninstall(user.id(), pluginId);
    }

    private <T> T readJson(InputStream body, Class<T> type, int limit) {
        try {
            byte[] bytes = body.readNBytes(limit + 1);
            if (bytes.length > limit) {
                throw new IllegalArgumentException("插件请求超过大小限制");
            }
            T request = mapper.readerFor(type).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readValue(bytes);
            if (request != null) {
                return request;
            }
        } catch (IOException | JacksonException failure) {
            throw new IllegalArgumentException("无效的插件请求 JSON");
        }
        throw new IllegalArgumentException("插件请求不能为空");
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiError> runtimeError(ResponseStatusException failure, HttpServletRequest request) {
        int status = failure.getStatusCode().value();
        ApiError body = new ApiError(Instant.now(), status, HttpStatus.valueOf(status).getReasonPhrase(),
                failure.getReason(), request.getRequestURI(), null);
        return ResponseEntity.status(status).body(body);
    }
}
