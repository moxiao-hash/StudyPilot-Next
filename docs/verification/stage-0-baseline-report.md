# Stage 0 基线验证报告（StudyPilot-Next）

- **验证日期**：2026-12-09
- **目标仓库**：`moxiao-hash/StudyPilot-Next`
- **基线提交**：`1afffef`（完整继承 `StudyPilot main@cf7beb6`）
- **本机运行环境**：
  - Java：`OpenJDK 17.0.19`（`/usr/libexec/java_home -v 17`）
  - Python：Anaconda `studypilot-next`（`Python 3.12.16`，`conda-forge`，`/opt/anaconda3/envs/studypilot-next`），`ai-service/.venv` 与 `agent-service/.venv` 均软链至此统一环境
  - Node / npm：`web/node_modules`（`npm ci` 全量干净安装）

---

## 1. 四端基线测试实测结果

| 模块 | 执行命令 | 退出码 | 实测结果 | 备注 |
| :--- | :--- | :---: | :--- | :--- |
| **`backend`** | `JAVA_HOME=$(/usr/libexec/java_home -v 17) ./mvnw test` | `1` | **500 通过 / 3 失败 / 0 跳过**（共 503，耗时 1m00s） | 3 条为旧仓继承的历史契约漂移 |
| **`ai-service`** | `.venv/bin/python -m pytest -q` | `0` | **231 通过 / 0 失败**（耗时 23.17s） | 全绿 |
| **`ai-service` (lint)** | `.venv/bin/python -m ruff check app tests` | `1` | **27 条历史 lint 告警** | 未使用导入 / 行宽 > 100 |
| **`agent-service`** | `.venv/bin/python -m pytest -q` | `1` | **526 通过 / 1 失败 / 1 跳过**（耗时 3m21s） | 1 条缺未入库构建产物 `pairingProbeCli.mjs` |
| **`web` (typecheck)** | `npm run typecheck` | `0` | **通过（0 错误）** | 全绿 |
| **`web` (build)** | `npm run build` | `0` | **通过（855ms）** | 全绿 |
| **`web` (unit test)** | `npm test -- --run` | `1` | **508 通过 / 1 失败**（57 文件，耗时 9.80s） | 1 条为旧仓 M1 生产包边界断言漂移 |

---

## 2. 已知旧仓继承基线漂移（Inherited Baseline Drifts）

以下问题均直接继承自 `StudyPilot main@cf7beb6`，Stage 0 未改动任何业务或测试源码，在此如实登记：

1. **`backend`（3 条）**：
   - `HarnessCapabilityDescriptorExportTest.exportRealDescriptorsDeterministically`：期望 65 个 Java 工具，实际注册 50 个。
   - `AgentToolOutputSchemasTest.everyRegisteredSchemaIsStrictlyClosedWithRequiredKeysAndTypedItems`：工具输出 Schema 数量与 50 vs 65 漂移一致。
   - `AssistantFacadeContractTest.forwardsSnapshotsConfirmationAndReplayCursorWithoutClaimingBusinessExecution`：期望 HTTP `201`，实际返回 `404`。
2. **`agent-service`（1 条）**：
   - `tests/api/test_pairing_api.py::test_python_server_pairs_with_node_webcrypto_cli`：缺少 `.gitignore` 中的测试构建产物 `web/tests/floating-agent/fixtures/dist/pairingProbeCli.mjs`。
3. **`web`（1 条）**：
   - `tests/floating-agent/productionBundleBoundary.spec.ts`：M1 阶段遗留断言禁止生产包出现 `floating-agent-trigger`，与 M4 已正式启用悬浮 Agent 的现状冲突。
4. **`ai-service`（27 条 ruff 告警）**：均为既有代码的未使用导入或超长行。

---

## 3. 本机 MySQL 数据库隔离说明（可选，Stage 1 联调前执行）

当前本机 MySQL 用户 `studypilot` 仅能看到 `studypilot` 数据库。为避免 `StudyPilot-Next` 后续联调污染旧项目数据，建议在进入 Stage 1 实机联调前，由你以 MySQL `root` 身份执行以下建库授权 SQL：

```sql
CREATE DATABASE IF NOT EXISTS studypilot_next DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
GRANT ALL PRIVILEGES ON studypilot_next.* TO 'studypilot'@'localhost';
FLUSH PRIVILEGES;
```

---

## 4. Stage 0 用户核验清单（How to Verify Stage 0）

1. **核验 GitHub 新仓与提交记录**：访问 https://github.com/moxiao-hash/StudyPilot-Next ，确认 `main` 分支包含 `StudyPilot` 完整历史及 Stage 0 文档提交，且原仓库 `moxiao-hash/StudyPilot` 未受任何影响。
2. **（可选）本机抽检基线命令**：
   - `cd /Users/moxiao/IdeaProjects/StudyPilot-Next/ai-service && .venv/bin/python -m pytest -q`（应输出 `231 passed`）
   - `cd /Users/moxiao/IdeaProjects/StudyPilot-Next/web && npm run typecheck && npm run build`（应全部 0 错误通过）
3. **确认下一步**：告知是否认可 Stage 0 完成，并选择：
   - **选项 A（推荐）**：直接启动 **Stage 1（MVP-1A：通用学习空间与多路线骨架泛化）**，同时顺手派一个小任务修绿上述 5 条旧仓漂移测试；
   - **选项 B**：先修绿上述 5 条旧仓漂移测试，再启动 Stage 1。

---

## 5. Stage 0B 全绿修复复验结果

- **执行端**：ZCode（`provider: zcode`，`model: default`，T3 线程 `mcp:e231d0a9-696a-4ead-b034-8f11cfe12410`）
- **交付提交**：`3d203e0`（`fix(stage-0): clear ai-service ruff warnings for baseline green`）
- **独立复验日期**：2026-12-09（Antigravity 独立复跑四端全量验证）

| 模块 | 复验命令 | 退出码 | 实测结果 |
| :--- | :--- | :---: | :--- |
| **`backend`** | `JAVA_HOME=$(/usr/libexec/java_home -v 17) ./mvnw test` | `0` | **502 通过 / 0 失败 / 0 错误 / 0 跳过**（56.305s） |
| **`ai-service` (lint)** | `.venv/bin/python -m ruff check app tests` | `0` | **All checks passed!**（0 错误） |
| **`ai-service` (pytest)** | `.venv/bin/python -m pytest -q` | `0` | **231 通过 / 0 失败**（3.06s） |
| **`agent-service`** | `.venv/bin/python -m pytest -q` | `0` | **527 通过 / 0 失败 / 1 跳过**（2m59s） |
| **`web` (typecheck + build + test)** | `npm run typecheck && npm run build && npm test -- --run` | `0` | **typecheck 0 错误 / build 通过 / 57 文件 509 通过** |
