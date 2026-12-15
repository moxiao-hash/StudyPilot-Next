package com.moxiao.studypilot.plugin;

import com.moxiao.studypilot.shared.error.ConflictException;
import com.moxiao.studypilot.shared.error.ForbiddenException;
import com.moxiao.studypilot.shared.error.ResourceNotFoundException;
import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;
import java.util.concurrent.locks.ReentrantLock;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static com.moxiao.studypilot.plugin.PluginDtos.*;

@Service
public class PluginService {
    private static final Logger LOGGER = LoggerFactory.getLogger(PluginService.class);
    private static final String USER_SLUG_CONSTRAINT = "uk_user_plugins_owner_slug";
    private static final List<Capability> CORE_CAPABILITIES = List.of(
            new Capability("learning-spaces", "学习空间", "管理独立的学习目标和上下文"),
            new Capability("roadmaps", "学习路线", "规划学习路线并查看阶段进度"),
            new Capability("materials", "学习资料", "导入资料、提取内容并组织知识"),
            new Capability("assessment", "测评与复习", "测评掌握度并安排复习"),
            new Capability("assistant", "AI 学习助手", "使用学习上下文进行问答与执行学习任务")
    );

    private static final List<Template> TEMPLATES = List.of(
            new Template("vocab-flashcards", "vocab-flashcards", "艾宾浩斯单词闪卡"),
            new Template("pomodoro-timer", "pomodoro-timer", "番茄钟专注记录")
    );

    private final List<ReentrantLock> bundleLocks = IntStream.range(0, 64)
            .mapToObj(index -> new ReentrantLock()).toList();
    private final UserPluginRepository plugins;
    private final PluginAuditLogRepository audits;
    private final PluginStorageService storage;
    private final PluginRuntime runtime;
    private final ObjectMapper mapper;

    public PluginService(UserPluginRepository plugins, PluginAuditLogRepository audits,
                         PluginStorageService storage, PluginRuntime runtime, ObjectMapper mapper) {
        this.plugins = plugins;
        this.audits = audits;
        this.storage = storage;
        this.runtime = runtime;
        this.mapper = mapper;
    }

    public List<Capability> coreCapabilities() {
        return CORE_CAPABILITIES;
    }

    @Transactional(readOnly = true)
    public List<View> list(String ownerId) {
        return plugins.findByOwnerIdOrderByCreatedAtDescIdDesc(ownerId).stream()
                .map(plugin -> view(plugin, false))
                .toList();
    }

    @Transactional(readOnly = true)
    public View get(String ownerId, String id) {
        UserPlugin plugin = plugins.findByOwnerIdAndId(ownerId, id)
                .orElseThrow(PluginService::notFound);
        return view(plugin, true);
    }

    @Transactional
    public View install(String ownerId, InstallRequest request) {
        return installBundle(ownerId, PluginManifest.parse(request.manifest()), request);
    }

    @Transactional(readOnly = true)
    public Inspection inspectList(String ownerId) {
        return new Inspection(CORE_CAPABILITIES, TEMPLATES, PluginInspectionTopics.KEYS, list(ownerId));
    }

    @Transactional
    public JsonNode inspectQuery(String ownerId, String topic) {
        try {
            if (PluginInspectionTopics.KEYS.contains(topic)) {
                return PluginInspectionTopics.read(topic, mapper);
            }
            if (topic.startsWith("template:")) {
                Template template = example(topic.substring("template:".length()));
                var response = source(topic, readExample(template));
                return response.put("code", template.code()).put("slug", template.slug());
            }
            if (topic.startsWith("plugin:")) {
                String key = topic.substring("plugin:".length());
                String id = plugins.findOwnedIdBySlug(ownerId, key).orElse(key);
                UserPlugin plugin = lockOwned(ownerId, id);
                if (!plugin.id.equals(key) && !plugin.slug.equals(key)) {
                    throw notFound();
                }
                return source(topic, readBundle(existingBundle(plugin), manifest(plugin)))
                        .put("id", plugin.id).put("slug", plugin.slug).put("status", plugin.status.name());
            }
            throw new ResourceNotFoundException("插件探测主题不存在");
        } catch (IOException failure) {
            throw storageFailure("无法读取插件探测内容", failure);
        }
    }

    public PluginRuntime.Report verify(VerifyRequest request) {
        try (var scratch = storage.scratch()) {
            writeCandidate(scratch.path(), request.bundle());
            return runtime.verify(UUID.randomUUID().toString(), scratch.path(), Boolean.TRUE.equals(request.smoke()))
                    .report();
        } catch (RejectedBundle failure) {
            return failure.report;
        } catch (IOException failure) {
            throw storageFailure("无法验证临时插件包", failure);
        }
    }

    @Transactional
    public View update(String ownerId, String id, Supplier<InstallRequest> requestBody) {
        UserPlugin plugin = lockOwned(ownerId, id);
        InstallRequest request = requestBody.get();
        Path live = existingBundle(plugin);
        try (var candidate = storage.stageUpdate(live)) {
            PluginManifest manifest = writeCandidate(candidate.path(), request);
            var verification = runtime.verify(id, candidate.path());
            if (!verification.ok()) {
                throw new RejectedBundle(verification.report());
            }

            if (!plugin.slug.equals(manifest.slug()) && plugins.existsByOwnerIdAndSlug(ownerId, manifest.slug())) {
                throw new ConflictException("已安装相同 slug 的插件");
            }
            plugin.replaceManifest(manifest, manifest.json().toString(),
                    mapper.writeValueAsString(verification.report()), null, Instant.now());
            flushWithUniqueSlugCheck(plugin);
            var swap = storage.publishUpdate(live, candidate.path());
            finishUpdateWithTransaction(id, swap);
            audit(plugin, Action.UPDATE, AuditStatus.SUCCESS, Map.of("slug", plugin.slug, "version", plugin.version));
            return view(plugin, true);
        } catch (IOException failure) {
            throw storageFailure("无法更新插件包", failure);
        }
    }

    private void finishUpdateWithTransaction(String id, PluginStorageService.UpdateSwap swap) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public int getOrder() {
                return Ordered.LOWEST_PRECEDENCE - 1;
            }

            @Override
            public void afterCompletion(int status) {
                try {
                    if (status == STATUS_COMMITTED) {
                        swap.discard();
                    } else if (status == STATUS_ROLLED_BACK) {
                        swap.rollback();
                    } else {
                        LOGGER.error("Unknown transaction outcome for plugin update {}. Snapshot retained at {}",
                                id, swap.backup());
                    }
                } catch (IOException failure) {
                    LOGGER.error("Could not finalize plugin update {}. Snapshot path {}", id, swap.backup(), failure);
                }
            }
        });
    }

    private PluginManifest writeCandidate(Path path, InstallRequest request) throws IOException {
        PluginManifest manifest;
        try {
            manifest = PluginManifest.parse(request.manifest());
        } catch (IllegalArgumentException failure) {
            throw new RejectedBundle(invalidCandidate("MANIFEST_INVALID", failure,
                    "使用 inspect 查询 manifest.v1 并检查所需字段"));
        }
        try {
            storage.writeBundle(path, manifest, request);
            return manifest;
        } catch (IllegalArgumentException failure) {
            throw new RejectedBundle(invalidCandidate("BUNDLE_INVALID", failure, "缩小插件包后重试"));
        }
    }

    private static PluginRuntime.Report invalidCandidate(String code,
                                                         IllegalArgumentException failure, String hint) {
        return new PluginRuntime.Report(false, List.of(failure.getMessage()), List.of(),
                List.of(new PluginRuntime.Diagnostic(code, "manifest.json", null, failure.getMessage(), hint)), null);
    }

    static final class RejectedBundle extends RuntimeException {
        final PluginRuntime.Report report;

        RejectedBundle(PluginRuntime.Report report) {
            this.report = report;
        }
    }

    @Transactional
    public View installExample(String ownerId, String code) {
        Template template = example(code);
        try {
            InstallRequest request = readExample(template);
            return installBundle(ownerId, PluginManifest.parse(request.manifest()), request);
        } catch (IOException failure) {
            throw storageFailure("无法读取内置插件示例", failure);
        }
    }

    private Template example(String key) {
        return TEMPLATES.stream().filter(template -> template.code().equals(key) || template.slug().equals(key))
                .findFirst().orElseThrow(() -> new ResourceNotFoundException("内置插件示例不存在"));
    }

    private InstallRequest readExample(Template template) throws IOException {
        Path bundle = storage.exampleBundle(template.code());
        PluginManifest manifest = PluginManifest.parse(mapper.readTree(
                storage.readFile(bundle, "manifest.json", PluginStorageService.MAX_BUNDLE_BYTES)));
        return readBundle(bundle, manifest);
    }

    private InstallRequest readBundle(Path bundle, PluginManifest manifest) throws IOException {
        return new InstallRequest(manifest.json(), storage.readOptionalFile(bundle, "schema.sql"),
                storage.readOptionalFile(bundle, "backend/handler.py"), manifest.frontendEntry() == null
                        ? null : storage.readOptionalFile(bundle, manifest.frontendEntry()));
    }

    private ObjectNode source(String topic, InstallRequest bundle) {
        var response = mapper.createObjectNode().put("topic", topic);
        response.set("manifest", bundle.manifest());
        return response.put("schemaSql", bundle.schemaSql()).put("backendCode", bundle.backendCode())
                .put("frontendHtml", bundle.frontendHtml());
    }

    private View installBundle(String ownerId, PluginManifest manifest, InstallRequest request) {
        if (plugins.existsByOwnerIdAndSlug(ownerId, manifest.slug())) {
            throw new ConflictException("已安装相同 slug 的插件");
        }
        String id = UUID.randomUUID().toString();
        Path bundle;
        try {
            bundle = storage.createBundle(ownerId, id);
            cleanBundleOnRollback(ownerId, id);
            storage.writeBundle(bundle, manifest, request);
        } catch (IOException failure) {
            throw storageFailure("无法保存插件包", failure);
        }

        PluginRuntime.Verification verification = runtime.verify(id, bundle);
        String lastError = verification.ok() ? null : "插件静态校验失败";
        UserPlugin plugin = new UserPlugin(id, ownerId, manifest, manifest.json().toString(),
                ownerId + "/" + id, mapper.writeValueAsString(verification.report()), lastError, Instant.now());
        flushWithUniqueSlugCheck(plugin);
        audit(plugin, Action.INSTALL, AuditStatus.SUCCESS, Map.of("slug", plugin.slug));
        if (!verification.ok()) {
            audit(plugin, Action.VERIFY_FAILED, AuditStatus.FAILURE, Map.of("errors", verification.errors()));
        }
        return view(plugin, true);
    }

    private void flushWithUniqueSlugCheck(UserPlugin plugin) {
        try {
            plugins.saveAndFlush(plugin);
        } catch (DataIntegrityViolationException failure) {
            if (failure.getCause() instanceof ConstraintViolationException constraint
                    && constraint.getConstraintName() != null
                    && constraint.getConstraintName().toLowerCase(Locale.ROOT).contains(USER_SLUG_CONSTRAINT)) {
                throw new ConflictException("已安装相同 slug 的插件");
            }
            throw failure;
        }
    }

    @Transactional(noRollbackFor = {ConflictException.class, PluginRuntime.Failure.class})
    public View approve(String ownerId, String id) {
        UserPlugin plugin = lockOwned(ownerId, id);
        requireStatus(plugin, Action.APPROVE, Status.PENDING_APPROVAL);
        if (plugin.pluginType == Type.FULLSTACK_SANDBOX) {
            try {
                runtime.initialize(plugin.id, existingBundle(plugin));
            } catch (PluginRuntime.Failure failure) {
                plugin.lastError = failure.getReason();
                plugin.updatedAt = Instant.now();
                audit(plugin, Action.APPROVE, AuditStatus.FAILURE, Map.of("reason", failure.getReason()));
                throw failure;
            }
        }
        plugin.approve(Instant.now());
        audit(plugin, Action.APPROVE, AuditStatus.SUCCESS, Map.of());
        return view(plugin, true);
    }

    @Transactional(noRollbackFor = ConflictException.class)
    public View enable(String ownerId, String id) {
        UserPlugin plugin = lockOwned(ownerId, id);
        requireStatus(plugin, Action.ENABLE, Status.DISABLED);
        plugin.enable(Instant.now());
        audit(plugin, Action.ENABLE, AuditStatus.SUCCESS, Map.of());
        return view(plugin, true);
    }

    @Transactional(noRollbackFor = ConflictException.class)
    public View disable(String ownerId, String id) {
        UserPlugin plugin = lockOwned(ownerId, id);
        requireStatus(plugin, Action.DISABLE, Status.ENABLED);
        plugin.disable(Instant.now());
        audit(plugin, Action.DISABLE, AuditStatus.SUCCESS, Map.of());
        return view(plugin, true);
    }

    @Transactional
    public Frontend frontend(String ownerId, String id) {
        UserPlugin plugin = lockOwned(ownerId, id);
        if (plugin.status != Status.ENABLED && plugin.status != Status.PENDING_APPROVAL) {
            throw new ForbiddenException("当前插件状态不允许预览");
        }
        PluginManifest manifest = manifest(plugin);
        if (manifest.mode() == FrontendMode.EXTERNAL_EMBED) {
            return new Frontend(manifest.mode(), null, manifest.externalUrl());
        }
        try {
            return new Frontend(manifest.mode(), storage.readFile(existingBundle(plugin),
                    manifest.frontendEntry(), PluginStorageService.MAX_FRONTEND_BYTES), null);
        } catch (IOException failure) {
            throw storageFailure("无法读取插件前端", failure);
        }
    }

    @Transactional(noRollbackFor = {ForbiddenException.class, PluginRuntime.Failure.class, IllegalArgumentException.class})
    public PluginRuntime.Result invoke(String ownerId, String id, Supplier<InvokeRequest> requestBody) {
        UserPlugin plugin = lockOwned(ownerId, id);
        if (plugin.status != Status.ENABLED || plugin.pluginType != Type.FULLSTACK_SANDBOX) {
            throw deniedInvocation(plugin, "仅可调用已启用的全栈插件");
        }
        return invokeRoute(plugin, requestBody);
    }

    @Transactional(readOnly = true)
    public List<Tool> agentTools(String ownerId) {
        return plugins.findByOwnerIdAndStatusAndPluginTypeOrderBySlug(ownerId, Status.ENABLED, Type.FULLSTACK_SANDBOX)
                .stream().flatMap(plugin -> manifest(plugin).tools(plugin.id).stream()).toList();
    }

    @Transactional(noRollbackFor = {ForbiddenException.class, PluginRuntime.Failure.class, IllegalArgumentException.class})
    public PluginRuntime.Result invokeTool(String ownerId, String slug, String name, Supplier<ToolRequest> body) {
        String id = plugins.findOwnedIdBySlug(ownerId, slug).orElseThrow(PluginService::notFound);
        UserPlugin plugin = lockOwned(ownerId, id);
        if (!plugin.slug.equals(slug) || plugin.status != Status.ENABLED || plugin.pluginType != Type.FULLSTACK_SANDBOX) {
            throw notFound();
        }
        Tool tool = manifest(plugin).tools(id).stream().filter(candidate -> candidate.name().equals(name)).findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("插件工具不存在"));
        return invokeRoute(plugin, () -> {
            ToolRequest request = body.get();
            JsonNode arguments = request.arguments();
            if (arguments != null && !arguments.isNull() && !arguments.isObject()) {
                throw new IllegalArgumentException("插件工具 arguments 必须是对象");
            }
            boolean isGet = "GET".equals(tool.route().method());
            return new InvokeRequest(tool.route().method(), tool.route().path(), isGet ? arguments : null,
                    isGet ? null : arguments, request.spaceId());
        });
    }

    private PluginRuntime.Result invokeRoute(UserPlugin plugin, Supplier<InvokeRequest> requestBody) {
        InvokeRequest request;
        try {
            request = requestBody.get();
        } catch (IllegalArgumentException invalid) {
            audit(plugin, Action.INVOKE, AuditStatus.DENIED, Map.of("reason", "invalid_request"));
            throw invalid;
        }
        String method = request.method();
        String path = request.path();
        JsonNode query = request.query();
        if (query == null || query.isNull()) {
            query = mapper.createObjectNode();
        }
        if (method == null || path == null || !query.isObject()) {
            audit(plugin, Action.INVOKE, AuditStatus.DENIED, Map.of("reason", "invalid_request"));
            throw new IllegalArgumentException("插件调用需要 method、path 和对象类型的 query");
        }
        if (!manifest(plugin).declares(method, path)) {
            throw deniedInvocation(plugin, "插件路由未声明");
        }
        var invocation = new PluginRuntime.Invocation(method, path, query, request.body(), plugin.ownerId, plugin.id, request.spaceId());
        PluginRuntime.Result result;
        try {
            result = runtime.invoke(existingBundle(plugin), invocation);
        } catch (PluginRuntime.Failure outage) {
            audit(plugin, Action.INVOKE, AuditStatus.FAILURE,
                    Map.of("method", method, "path", path, "reason", outage.getReason()));
            throw outage;
        } catch (IllegalArgumentException invalid) {
            audit(plugin, Action.INVOKE, AuditStatus.DENIED, Map.of("reason", "invalid_request"));
            throw invalid;
        }
        audit(plugin, Action.INVOKE, result.status() < 400 ? AuditStatus.SUCCESS : AuditStatus.FAILURE,
                Map.of("method", method, "path", path, "status", result.status()));
        return result;
    }

    @Transactional
    public void uninstall(String ownerId, String id) {
        lockBundle(ownerId, id);
        UserPlugin plugin = plugins.lockOwned(ownerId, id).orElse(null);
        if (plugin == null) {
            if (audits.existsByOwnerIdAndPluginIdAndActionAndStatus(ownerId, id, Action.UNINSTALL, AuditStatus.SUCCESS)
                    && finishUninstall(ownerId, id)) {
                return;
            }
            throw notFound();
        }

        Path pending;
        try {
            pending = storage.stageUninstall(plugin.ownerId, plugin.id);
        } catch (IOException failure) {
            throw storageFailure("无法移动插件隔离目录", failure);
        }
        if (pending != null) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    finishUninstall(plugin.ownerId, plugin.id);
                }

                @Override
                public void afterCompletion(int status) {
                    if (status == STATUS_ROLLED_BACK) {
                        try {
                            storage.restoreUninstall(plugin.ownerId, plugin.id, pending);
                        } catch (IOException failure) {
                            LOGGER.error("Could not restore plugin bundle after rolled-back uninstall {}", plugin.id, failure);
                        }
                    }
                }
            });
        }
        audit(plugin, Action.UNINSTALL, AuditStatus.SUCCESS, Map.of("slug", plugin.slug));
        plugins.delete(plugin);
    }

    private boolean finishUninstall(String ownerId, String id) {
        try {
            return storage.finishUninstall(ownerId, id);
        } catch (IOException failure) {
            LOGGER.error("Could not remove staged plugin bundle {}", id, failure);
            throw storageFailure("无法删除插件隔离目录", failure);
        }
    }

    private PluginManifest manifest(UserPlugin plugin) {
        return PluginManifest.parse(mapper.readTree(plugin.manifestJson));
    }

    private Path existingBundle(UserPlugin plugin) {
        try {
            return storage.existingBundle(plugin.ownerId, plugin.id);
        } catch (IOException failure) {
            throw storageFailure("无法访问插件隔离目录", failure);
        }
    }

    private UserPlugin lockOwned(String ownerId, String id) {
        lockBundle(ownerId, id);
        return plugins.lockOwned(ownerId, id).orElseThrow(PluginService::notFound);
    }

    private void lockBundle(String ownerId, String id) {
        // The database row lock ends at commit. Keep bundle readers out until file rollback or cleanup finishes.
        int slot = Math.floorMod((ownerId + "/" + id).hashCode(), bundleLocks.size());
        ReentrantLock lock = bundleLocks.get(slot);
        lock.lock();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                lock.unlock();
            }
        });
    }

    private static ResourceNotFoundException notFound() {
        return new ResourceNotFoundException("插件不存在");
    }

    private void requireStatus(UserPlugin plugin, Action action, Status expected) {
        try {
            plugin.requireStatus(expected);
        } catch (ConflictException conflict) {
            audit(plugin, action, AuditStatus.DENIED, Map.of("status", plugin.status.name()));
            throw conflict;
        }
    }

    private ForbiddenException deniedInvocation(UserPlugin plugin, String reason) {
        audit(plugin, Action.INVOKE, AuditStatus.DENIED, Map.of("reason", reason));
        return new ForbiddenException(reason);
    }

    private void audit(UserPlugin plugin, Action action, AuditStatus status, Map<String, ?> detail) {
        audits.save(new PluginAuditLog(plugin, action, status, mapper.writeValueAsString(detail)));
    }

    private View view(UserPlugin plugin, boolean detail) {
        List<Audit> entries = detail ? audits.findByOwnerIdAndPluginIdOrderByCreatedAtDescIdDesc(plugin.ownerId, plugin.id)
                .stream().map(log -> new Audit(log.id, log.action, log.status,
                        readOptionalJson(log.detailJson), log.createdAt)).toList() : null;
        return new View(plugin.id, plugin.slug, plugin.name, plugin.version, plugin.description, plugin.icon,
                plugin.pluginType, plugin.status, plugin.externalUrl, plugin.approvedAt, plugin.createdAt,
                plugin.updatedAt, detail ? readOptionalJson(plugin.manifestJson) : null,
                detail ? readOptionalJson(plugin.verificationLog) : null, detail ? plugin.lastError : null, entries);
    }

    private JsonNode readOptionalJson(String value) {
        return value == null ? null : mapper.readTree(value);
    }

    private void cleanBundleOnRollback(String ownerId, String id) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    try {
                        storage.deleteBundle(ownerId, id);
                    } catch (IOException failure) {
                        LOGGER.error("Could not remove rolled-back plugin bundle {}", id, failure);
                    }
                }
            }
        });
    }

    private static ResponseStatusException storageFailure(String message, IOException cause) {
        return new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, message, cause);
    }
}
