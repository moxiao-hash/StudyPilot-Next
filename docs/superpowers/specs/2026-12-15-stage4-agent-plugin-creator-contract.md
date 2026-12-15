# Stage 4 Shared Contract: DSH 启发式 Agent 造插件闭环与 L2 动态工具联动 (MVP-2B)

- **状态**: Frozen for Stage 4 implementation
- **日期**: 2026-12-15
- **适用范围**: `plugin-runtime/`, `contracts/plugins/`, `backend/`, `agent-service/`, `web/`

## 1. DSH 借鉴与安全红线

1. **只读渐进探测 (`inspect/list` -> `inspect/query`)**：Agent 按需拉取契约片段、模板与当前用户的插件源码，不把大段文档塞进 System Prompt。
2. **教学式校验 (`diagnostics`) + 一次性冒烟自测 (`--smoke`)**：AST / SQL / 清单报错返回精确行号与可操作 `hint`（替代方案），`--smoke` 在临时 SQLite 中试跑首个 `GET` 路由。
3. **原子原地更新与回滚 (`PUT /api/plugins/{pluginId}`)**：先快照旧包（保留 `storage/plugin.sqlite3` 用户数据），新包校验失败自动回滚并返回 `422`；校验通过后重置为 `PENDING_APPROVAL` 等待用户批准。
4. **4 条安全红线不可突破**：禁用宿主机 `node:vm`/动态 `pnpm`；严禁全局配置改写（严格 `ownerId` 隔离）；禁用同源 `new Function`（保持 `sandbox="allow-scripts"` 无 `allow-same-origin` + `MessageChannel`）；Creator Agent 严禁宿主机文件系统/Shell 访问，全部走受审计的 `/api/plugins/**`。

## 2. `plugin-runtime/` 扩展

- `python -m plugin_runtime.cli verify --bundle-dir <dir> [--smoke]`
  - 输出 JSON 向后兼容 Stage 3，并新增：
    - `diagnostics`: `[{ "code": str, "file": str, "line": int|null, "message": str, "hint": str }]`
    - `smoke`: `{ "ran": bool, "ok": bool, "route": str|null, "status": int|null, "error": str|null } | null`
- 新增第 2 个内置只读模板 `plugin-runtime/examples/pomodoro-timer/`：
  - `slug: "pomodoro-timer"`, `name: "番茄钟专注记录"`, `icon: "⏱️"`, `pluginType: "FULLSTACK_SANDBOX"`
  - `schema.sql`: `pomodoro_sessions (id, topic, duration_minutes, completed_at, note)`
  - `backend/handler.py`: `GET /sessions`, `POST /sessions`, `DELETE /sessions/delete`, `GET /stats`
  - `agentTools`: `pomodoro_log_session` (`POST /sessions`)、`pomodoro_get_stats` (`GET /stats`)

## 3. `backend/` 新增 `/api/plugins/**` 接口（保持 50 个 `AgentToolRegistry` 工具不变）

- `GET /api/plugins/inspect/list` → `{ coreCapabilities, templates, topics, installedPlugins }`
- `GET /api/plugins/inspect/query?topic=<key>` → 按需返回 `manifest.v1` / `python-db-api` / `frontend-bridge-sdk` / `external-embed-rules` / `agent-tools-l2` / `template:<code|slug>` / `plugin:<id|slug>`（仅限当前 owner，非 owner 返回 `404`）
- `POST /api/plugins/verify` (`200`) → `{ manifest, schemaSql?, backendCode?, frontendHtml?, smoke? }` → `{ ok, errors, warnings, diagnostics, smoke }`
- `POST /api/plugins/analyze-embed` (`200`) → `{ url, preferredName? }`；严格 `https://` + SSRF 防护（拦截 `localhost`/`127.0.0.0/8`/`10.0.0.0/8`/`172.16.0.0/12`/`192.168.0.0/16`/`169.254.0.0/16`/`::1`/`fc00::/7`/`fe80::/10`），有界探测（4s 超时，最多 64KB）提取标题与 `X-Frame-Options`/`CSP frame-ancestors`，返回 `{ url, host, title, embeddable, frameWarning, suggestedManifest }`
- `PUT /api/plugins/{pluginId}` (`200`) → 原子原地更新（校验失败回滚文件并返回 `422`，成功保留 `plugin.sqlite3` 并重置 `status = PENDING_APPROVAL`）
- `POST /api/plugins/install-example/{exampleCode}` → 同时支持 `vocab-flashcards` 与 `pomodoro-timer`
- `GET /api/plugins/agent-tools` → 仅返回当前用户 `ENABLED` 插件声明的 L2 工具列表
- `POST /api/plugins/agent-tools/{pluginSlug}/{toolName}/invoke` → `{ arguments?, spaceId? }`，严格校验 `ownerId` + `ENABLED` + 已声明工具后代理执行

## 4. `agent-service/` 与 `web/`

- `agent-service/`：
  - `plugin_creator_skill.md`（5 步 DSH 创作纪律）
  - `business_client.py`：支持可配置回环 `STUDYPILOT_JAVA_BASE_URL`（默认 `http://127.0.0.1:8081`，严禁 `8080` 与非回环地址），新增 9 个 `PLUGIN_DIRECT_TOOLS`（`plugin.inspect.list`, `plugin.inspect.query`, `plugin.verify`, `plugin.embed.analyze`, `plugin.install`, `plugin.update`, `plugin.template.install`, `plugin.tools.list`, `plugin.tool.invoke`）
  - `worker_driver.mjs` & `worker.py`：注册上述 9 个工具与精简 Creator Skill 提示段
- `web/`：
  - `services/current/plugins.ts` 补齐上述 API
  - `PluginApprovalCard.vue`：对话内插件审批与预览卡（权限、L2 工具、诊断、预览、一键「批准并启用」→「立即打开」）
  - `PluginCreatorAgentPanel.vue`：回合结束自动刷新 `usePluginsStore()` 并内嵌 `PluginApprovalCard.vue`，保持 `productionBundleBoundary.spec.ts` 全绿
