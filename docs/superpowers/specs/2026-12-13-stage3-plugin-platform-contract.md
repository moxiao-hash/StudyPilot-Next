# Stage 3 Shared Contract: 类 DSH 插件底座与侧边栏插件中心 (MVP-2A)

- **状态**: Frozen for Stage 3 implementation
- **日期**: 2026-12-13
- **适用范围**: `contracts/plugins/`, `plugin-runtime/`, `backend/`, `web/`

## 1. 核心架构与隔离原则

1. **主干不可变 (Frozen Core)**：既有 `backend`、`web`、`ai-service`、`agent-service` 主干能力只读锁定；插件中心顶部以只读卡片展示主干能力。
2. **每用户完全隔离**：每个用户的插件存储在 `<storageRoot>/<ownerId>/<pluginId>/`，独立 SQLite 数据库 `<bundleDir>/storage/plugin.sqlite3`，API 层严格校验 `ownerId`（非 owner 一律返回 `404`）。
3. **先验证、再审批、后启用**：插件安装后先经 `plugin-runtime` 静态安全校验；通过后进入 `PENDING_APPROVAL`，失败进入 `FAILED`（不可审批/启用）。用户点击审批后变为 `ENABLED` 并初始化 SQLite。
4. **零特权沙箱**：
   - `SubprocessPluginRuntime` 仅向子进程注入最小白名单环境变量（`PATH`、`PYTHONNOUSERSITE=1`、`PYTHONDONTWRITEBYTECODE=1`、`PYTHONUTF8=1`、`PYTHONPATH`、`STUDYPILOT_PLUGIN_ID`、`STUDYPILOT_PLUGIN_DIR`），严禁透传宿主数据库密码、JWT/内部令牌、Master Key 等任何机密。
   - `PluginHostView.vue` 对 `IFRAME_BUNDLE` 使用 `<iframe sandbox="allow-scripts" referrerpolicy="no-referrer" :srcdoc="sandboxHtml">`（**严禁 `allow-same-origin`**），通过 `window.StudyPilotPlugin` PostMessage Bridge SDK 与宿主通信，宿主校验 `event.source === iframeRef.value?.contentWindow`。

## 2. Plugin Bundle v1 清单规范 (`manifest.json`)

Schema 文件：`contracts/plugins/plugin-manifest.v1.schema.json`。

- 必填字段：
  - `schemaVersion`: 固定 `"1.0"`
  - `slug`: `^[a-z0-9][a-z0-9-]{1,47}$`
  - `name`: 1..120 字符
  - `version`: semver 字符串（如 `"1.0.0"`）
  - `description`: 1..500 字符
  - `icon`: 1..16 字符（默认 `"🧩"`）
  - `pluginType`: `"FULLSTACK_SANDBOX"` | `"EXTERNAL_EMBED"`
- `frontend`:
  - `mode`: `"IFRAME_BUNDLE"` | `"EXTERNAL_EMBED"`
  - `entry`（`IFRAME_BUNDLE` 必填，默认 `"frontend/index.html"`）
  - `externalUrl`（`EXTERNAL_EMBED` 必填，仅允许 `https://`）
- `backend`（`FULLSTACK_SANDBOX` 必填，`EXTERNAL_EMBED` 可省略或 `null`）:
  - `runtime`: `"python-sqlite"`
  - `entry`: `"backend/handler.py"`
  - `schema`: 可选 `"schema.sql"`
  - `routes`: `[{ "method": "GET"|"POST"|"PUT"|"PATCH"|"DELETE", "path": "/...", "summary": "..." }]`
- `agentTools`（可选数组，Stage 3 仅作声明式元数据校验，Stage 4 接入 L2 Agent 工具注册）:
  - `[{ "name": "...", "description": "...", "route": { "method": "...", "path": "..." }, "inputSchema": { ... } }]`
- `permissions`:
  - `storage`: `"isolated-sqlite"` | `"none"`
  - `network`: `"none"` | `"embed-only"`

## 3. Python 沙箱运行时 CLI (`plugin-runtime/`)

- 目录：`plugin-runtime/plugin_runtime/{__init__.py, validator.py, executor.py, cli.py}`，`plugin-runtime/examples/vocab-flashcards/`，`plugin-runtime/tests/`，`plugin-runtime/pyproject.toml`。
- `python -m plugin_runtime.cli verify --bundle-dir <dir>`
  - 输出 JSON：`{ "ok": true|false, "errors": [...], "warnings": [...], "manifest": {...}|null }`（成功 exit 0，失败 exit 1）。
  - `schema.sql` 禁止 `ATTACH`、`DETACH`、`PRAGMA`、`LOAD_EXTENSION`。
  - `backend/handler.py` AST 扫描：必须定义 `def handle(request, db):`；禁止危险模块导入（`os`, `sys`, `subprocess`, `socket`, `ctypes`, `shutil`, `pathlib`, `io`, `importlib`, `builtins`, `urllib`, `http`, `requests`, `httpx`, `ftplib`, `smtplib`, `telnetlib`, `multiprocessing`, `threading`, `signal`, `pty`, `fcntl`, `resource`, `pickle`, `marshal`, `code`, `inspect`, `webbrowser`, `sqlite3`）与危险调用/名称（`eval`, `exec`, `compile`, `__import__`, `open`, `input`, `globals`, `locals`, `vars`, `getattr`, `setattr`, `delattr`, `breakpoint`, `__builtins__`, `__subclasses__`, `__globals__`）。仅通过注入的 `db` 对象（`query`, `execute`, `query_one`）访问独立 SQLite。
  - `frontend/index.html` 大小上限 256KB；`EXTERNAL_EMBED` 仅允许 `https://`。
- `python -m plugin_runtime.cli invoke --bundle-dir <dir>`
  - stdin JSON：`{ "method": "GET", "path": "/cards", "query": {}, "body": null, "userId": "...", "pluginId": "...", "spaceId": null }`
  - 幂等初始化 `<bundleDir>/storage/plugin.sqlite3`，在隔离环境变量子进程中执行 `handle(request, db)`，默认超时 5s，输出上限 512KB。
  - stdout JSON：`{ "status": 200, "body": ..., "headers": {}, "logs": [...] }`。
- 参考全栈插件 `examples/vocab-flashcards/`（`slug: "vocab-flashcards"`, `name: "艾宾浩斯单词闪卡"`, `icon: "🃏"`）：
  - 路由：`GET /cards`, `POST /cards`, `POST /cards/review`, `DELETE /cards/delete`, `GET /stats`（1/2/4/7/15 天艾宾浩斯间隔）。

## 4. 数据库 Schema (Flyway `V56__create_user_plugins.sql`)

- `user_plugins`：`id`, `owner_id`, `slug`, `name`, `version`, `description`, `icon`, `plugin_type`, `status` (`PENDING_APPROVAL`|`ENABLED`|`DISABLED`|`FAILED`), `manifest_json` LONGTEXT, `bundle_path` VARCHAR(500), `external_url` VARCHAR(1000) NULL, `verification_log` LONGTEXT NULL, `last_error` TEXT NULL, `approved_at` TIMESTAMP(6) NULL, `created_at` TIMESTAMP(6), `updated_at` TIMESTAMP(6)；`UNIQUE KEY uk_user_plugins_owner_slug (owner_id, slug)`；`INDEX idx_user_plugins_owner_status (owner_id, status)`。
- `plugin_audit_logs`：`id`, `plugin_id`, `owner_id`, `action` (`INSTALL`|`VERIFY_FAILED`|`APPROVE`|`ENABLE`|`DISABLE`|`INVOKE`|`UNINSTALL`), `status` (`SUCCESS`|`FAILURE`|`DENIED`), `detail_json` LONGTEXT NULL, `created_at` TIMESTAMP(6)；`INDEX idx_plugin_audit_owner_plugin (owner_id, plugin_id, created_at)`。

## 5. Backend REST API (`/api/plugins/**`)

- `GET /api/plugins/core-capabilities` → 只读主干能力列表
- `GET /api/plugins` → 当前用户插件列表
- `GET /api/plugins/{pluginId}` → 插件详情 + 审计日志
- `POST /api/plugins/install` (`201`) → 安装自定义 Bundle（无效 JSON/缺字段 `400`，同用户重名 `slug` `409`，校验失败保存为 `FAILED`）
- `POST /api/plugins/install-example/{exampleCode}` (`201`) → 一键安装内置示例（`vocab-flashcards`，未知返回 `404`）
- `POST /api/plugins/{pluginId}/approve` → 仅 `PENDING_APPROVAL` 可审批为 `ENABLED`
- `POST /api/plugins/{pluginId}/enable` → 仅 `DISABLED` 可启用为 `ENABLED`（不可绕过 `PENDING_APPROVAL`/`FAILED`）
- `POST /api/plugins/{pluginId}/disable` → 仅 `ENABLED` 可停用为 `DISABLED`
- `GET /api/plugins/{pluginId}/frontend` → `ENABLED` 或 `PENDING_APPROVAL` 预览前端载荷
- `POST /api/plugins/{pluginId}/invoke` → 仅 `ENABLED` 且 `FULLSTACK_SANDBOX` 且路由已声明时调用 `PluginRuntime.invoke`
- `DELETE /api/plugins/{pluginId}` → 彻底删除数据库记录与隔离目录/SQLite（零残留，`204`）
- `AgentToolRegistry` 保持精确 **50** 个工具不变（Stage 4 再接入 L2 动态工具）。

## 6. 前端 (`web/`) 路由、导航与 Bridge SDK v1

- 路由：`web/src/app/router.ts` 新增 `/plugins` (`name: 'plugins'`) 与 `/plugins/:pluginId/view` (`name: 'plugin-view'`)；同步更新 `web/tests/harness-baseline/frontend-baseline.spec.ts`（36 个命名路由：33 guarded + 3 public）。
- 侧边栏 (`AppShell.vue`)：新增「扩展」分组（`🧩 插件中心` -> `/plugins`）与动态「我的插件」分组（展示已启用插件，点击进入 `/plugins/:pluginId/view`）。
- 插件中心 (`PluginManagerView.vue`)：上方只读主干能力面板 + 下方用户隔离插件管理（1 键安装 `vocab-flashcards`、自定义/外部控制台导入、审批、启停、查看、日志、卸载）。
- 插件宿主 (`PluginHostView.vue`)：`IFRAME_BUNDLE` 严格 `sandbox="allow-scripts"`（无 `allow-same-origin`）+ `StudyPilotPlugin.invoke(method, path, payload)`；`EXTERNAL_EMBED` 仅允许 `https://`。
