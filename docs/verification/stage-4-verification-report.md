# Stage 4 Verification Report (MVP-2B: DSH 启发式 Agent 造插件闭环与 L2 动态工具联动)

- **日期**: 2026-12-15
- **仓库**: `moxiao-hash/StudyPilot-Next` (`/Users/moxiao/IdeaProjects/StudyPilot-Next`)
- **契约**: [2026-12-15-stage4-agent-plugin-creator-contract.md](../superpowers/specs/2026-12-15-stage4-agent-plugin-creator-contract.md)

## 1. DSH 启发式机制与安全红线落地

1. **只读渐进探测 (`inspect/list` -> `inspect/query`)**：Agent 按需拉取 `manifest.v1`、`python-db-api`、`frontend-bridge-sdk`、`external-embed-rules`、`agent-tools-l2`、`template:*` 与当前属主的 `plugin:*` 源码。
2. **教学式校验 (`diagnostics`) + 一次性冒烟 (`--smoke`)**：AST / SQL / 清单报错返回精确文件、行号与可操作 `hint`；`--smoke` 在临时内存 SQLite 试跑首个 `GET` 路由，不触碰用户持久化库。
3. **原子原地更新与回滚 (`PUT /api/plugins/{pluginId}`)**：校验失败自动回滚旧包并返回 `422` 含 `diagnostics`；成功更新保留 `storage/plugin.sqlite3` 并重置为 `PENDING_APPROVAL`。
4. **第 2 个内置模板 (`pomodoro-timer`)**：番茄钟专注记录，声明 `pomodoro_log_session` 与 `pomodoro_get_stats` L2 工具。
5. **外部嵌入 SSRF 防护 (`POST /api/plugins/analyze-embed`)**：严格 `https://`，拦截回环、私网、链路本地与元数据 IP，有界探测标题与 `X-Frame-Options`/`CSP frame-ancestors`。
6. **Agent 造插件与 L2 动态工具 (`agent-service/` + `web/`)**：
   - `plugin_creator_skill.md` + 9 个 `PLUGIN_DIRECT_TOOLS`；`JavaBusinessClient` 支持可配置回环 `STUDYPILOT_JAVA_BASE_URL`（严格拒绝 `8080` 与非回环地址）。
   - `PluginApprovalCard.vue` 内嵌于创造模式，支持权限/L2 工具/诊断展示与一键「批准并启用」→「立即打开」。
   - Java `AgentToolRegistry` 保持精确 **50** 个工具不变。

## 2. 独立全量验证结果（合并后 `main`）

| 模块 | 命令 | 结果 |
| --- | --- | --- |
| `plugin-runtime` | `/opt/anaconda3/envs/studypilot-next/bin/python -m ruff check plugin_runtime tests && pytest -q` + `--smoke` | `ruff` 0 错误；**47 passed**；双模板 `--smoke` HTTP 200 |
| `ai-service` | `.venv/bin/python -m ruff check app tests && .venv/bin/python -m pytest -q` | `ruff` 0 错误；**248 passed** |
| `web` | `npm run typecheck && npm run build && npm test -- --run` | `typecheck` 0 错误；`build` 成功；**66 files, 572 passed** |
| `agent-service` | `.venv/bin/python -m pytest -q` | **562 passed, 1 skipped** |
| `backend` | `JAVA_HOME=$(/usr/libexec/java_home -v 17) ./mvnw test` | **549 passed, 0 failed** |
