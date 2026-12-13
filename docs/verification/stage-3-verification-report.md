# Stage 3 Verification Report (MVP-2A: 类 DSH 插件底座与侧边栏插件中心)

- **日期**: 2026-12-13
- **仓库**: `moxiao-hash/StudyPilot-Next` (`/Users/moxiao/IdeaProjects/StudyPilot-Next`)
- **契约**: [2026-12-13-stage3-plugin-platform-contract.md](../superpowers/specs/2026-12-13-stage3-plugin-platform-contract.md)

## 1. 交付摘要

1. **Plugin Bundle v1 规范 (`contracts/plugins/`)**
   - `plugin-manifest.v1.schema.json` 与 `README.md`
2. **Python 沙箱运行时 (`plugin-runtime/`)**
   - `plugin_runtime/{validator.py, executor.py, cli.py}`：清单校验、SQL 安全扫描（禁 `ATTACH`/`DETACH`/`PRAGMA`/`LOAD_EXTENSION`）、AST 代码安全扫描、最小白名单环境变量子进程执行、`5s` 超时与 `512KB` 输出限制、每用户每插件独立 SQLite (`storage/plugin.sqlite3`)。
   - 参考全栈插件 `examples/vocab-flashcards/`（艾宾浩斯单词闪卡：`GET /cards`、`POST /cards`、`POST /cards/review`、`DELETE /cards/delete`、`GET /stats`）。
3. **后端插件底座与网关 (`backend/`)**
   - Flyway `V56__create_user_plugins.sql`：`user_plugins` + `plugin_audit_logs`。
   - `com.moxiao.studypilot.plugin`：`/api/plugins/**` 全套管理、审批、启停、前端载荷、调用代理与卸载接口；`SubprocessPluginRuntime` 与 `PluginStorageService` 严格属主隔离（非 owner 一律 `404`）与路径穿越防护。
   - `AgentToolRegistry` 保持精确 **50** 个工具不变。
4. **前端插件中心与沙箱宿主 (`web/`)**
   - `PluginManagerView.vue`：上方只读主干能力，下方用户隔离插件管理（1 键安装 `vocab-flashcards`、自定义/外部嵌入导入、审批、启停、查看、日志、卸载）。
   - `PluginHostView.vue`：`IFRAME_BUNDLE` 严格 `sandbox="allow-scripts"`（无 `allow-same-origin`）+ `StudyPilotPlugin` PostMessage Bridge SDK + `event.source` 校验；`EXTERNAL_EMBED` 仅允许 `https://`。
   - `AppShell.vue` 新增「扩展 → 🧩 插件中心」与动态「我的插件」侧边栏入口；路由 `/plugins` 与 `/plugins/:pluginId/view`。

## 2. 独立全量验证结果（合并后 `main`）

| 模块 | 命令 | 结果 |
| --- | --- | --- |
| `plugin-runtime` | `/opt/anaconda3/envs/studypilot-next/bin/python -m ruff check plugin_runtime tests && pytest -q` | `ruff` 0 错误；**25 passed** |
| `ai-service` | `.venv/bin/python -m ruff check app tests && .venv/bin/python -m pytest -q` | `ruff` 0 错误；**248 passed** |
| `agent-service` | `.venv/bin/python -m pytest -q` | **527 passed, 1 skipped** |
| `web` | `npm run typecheck && npm run build && npm test -- --run` | `typecheck` 0 错误；`build` 成功；**63 files, 535 passed** |
| `backend` | `JAVA_HOME=$(/usr/libexec/java_home -v 17) ./mvnw test` | **539 passed, 0 failed** |
| 真实 MySQL `studypilot_next` | 隔离端口 `8082` 启动验证 Flyway `V56` + Hibernate `validate` | `version=56, success=1`，`user_plugins` & `plugin_audit_logs` 已创建 |
