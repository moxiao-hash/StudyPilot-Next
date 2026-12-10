# Stage 1 (MVP-1A) 验收报告：通用学习空间与多路线骨架泛化

- **验证日期**：2026-12-10
- **目标仓库**：`moxiao-hash/StudyPilot-Next`（`main`）
- **共享契约**：[2026-12-10-stage1-learning-spaces-contract.md](../superpowers/specs/2026-12-10-stage1-learning-spaces-contract.md)
- **合入提交链**：
  - `34d7db4`：`docs(stage-1): freeze learning spaces shared contract`
  - `0a0c3bd`：`feat(stage-1): implement learning spaces backend API`（ZCode）
  - `5c5a16d`：`feat(material): isolate materials by learning space`（ZCode 起草 + Codex 接续收尾）
  - `ecd6c26`：`feat(backend): isolate learning and assessment records by space`（ZCode 起草 + Codex 接续收尾）
  - `242f333`：`feat(stage-1b): add learning spaces scope to ai-service and web`（ZCode）
  - `04a63db` / `d18fcd2`：无冲突合并至 `main`

---

## 1. 本阶段核心交付摘要

1. **后端学习空间与多路线泛化（`backend/`）**：
   - 新增 Flyway 迁移 `V53__create_learning_spaces.sql`（`learning_spaces` 表 + 8 张核心表增加可空 `space_id` 与索引）与 `V54__scope_assessment_records.sql`（`quiz_attempts.space_id` + 生成列唯一键，确保同用户跨空间同名知识点/错题独立累计且兼容 `NULL` 历史记录）。
   - 新增 `com.moxiao.studypilot.learningspace` 包与 6 个 `/api/learning-spaces` 接口：自动引导默认 `BUILTIN_TEMPLATE`（Java + AI 全栈路线）、创建 `CUSTOM` 空间并自动生成私有起步路线（S1/M1/N1）、原子切换激活空间与路线槽位（零破坏 `V24` CHECK 约束）、更新空间元信息与归档守卫（默认/最后一个空间返回 `409 Conflict`）。
   - 资料（`materials`）、目标（`learning_goals`）、计划（`learning_plans`）、任务（`learning_tasks`）、错题（`wrong_question_entries`）、掌握度（`mastery_records`）实现按 `spaceId` 创建自动绑定与列表隔离过滤；`/internal/material-processing-jobs/claim` 返回可选 `spaceId` 与 `spaceSubject`；Java 工具总数严格保持 `50` 个不变。
   - `backend/src/main/resources/application-local.properties` 已指向独立库 `studypilot_next`。
2. **`ai-service` 泛化与 Qdrant 空间隔离（`ai-service/`）**：
   - `app/study_scope.py` 新增动态 `LearningScope` 与 `build_scope_policy` / `build_learning_web_query`，保留 Java + AI 默认行为，同时对非 Java 学科解除 `黑马程序员` 硬编码限制。
   - `app/retrieval/`（`models.py`、`hybrid_index.py`、`async_retriever.py`）与 `material/processing.py` / `clients/java_backend.py` 实现 `spaceId` 写入 Qdrant payload 并按 `ownerId + spaceId` 强过滤，同用户跨空间 RAG 零串台。
3. **前端学习空间切换器（`web/`）**：
   - 新增 `web/src/services/current/learningSpaces.ts` 与 Pinia Store `web/src/stores/learningSpaces.ts`。
   - 更新 `web/src/components/AppShell.vue`，在侧边栏品牌区下方新增学习空间切换器与 `+ 新建学习空间` 弹窗，切换或新建后触发视图数据刷新。

---

## 2. 四端全量测试独立复验结果（Antigravity 在合并后的 `main` 复跑）

| 模块 | 执行命令 | 退出码 | 实测结果 |
| :--- | :--- | :---: | :--- |
| **`backend`** | `JAVA_HOME=$(/usr/libexec/java_home -v 17) ./mvnw test` | `0` | **518 通过 / 0 失败 / 0 错误 / 0 跳过**（57.0s，含新增 `LearningSpaceControllerTest`、`MaterialSpaceIsolationTest`、`LearningSpaceIsolationTest`） |
| **`ai-service` (lint)** | `.venv/bin/python -m ruff check app tests` | `0` | **All checks passed!**（0 错误） |
| **`ai-service` (pytest)** | `.venv/bin/python -m pytest -q` | `0` | **243 通过 / 0 失败**（2.94s，新增 12 条跨空间 Qdrant 隔离与动态学科范围单测） |
| **`agent-service`** | `.venv/bin/python -m pytest -q` | `0` | **527 通过 / 0 失败 / 1 跳过**（2m57s） |
| **`web`** | `npm run typecheck && npm run build && npm test -- --run` | `0` | **typecheck 0 错误 / build 通过 / 59 文件 519 通过**（4.09s，新增 `AppShell.spec.ts` 与 `learningSpaces.spec.ts`） |

---

## 3. 真实 MySQL `studypilot_next` 迁移实机校验

在隔离端口 `8082`（未触碰受保护端口 `8080` 及旧库 `studypilot`）启动打包后的 `backend` jar 对 `studypilot_next` 实机执行 Flyway 全量初始化，结果如下：

- `/actuator/health` 返回 `UP`（校验完成后已立即停止临时进程）。
- `flyway_schema_history` 最新记录：
  - `V53 | create learning spaces | success = 1`
  - `V54 | scope assessment records | success = 1`
- `SHOW TABLES LIKE 'learning_spaces'` 确认表已创建。

---

## 4. 如何核验 Stage 1（用户核验清单）

### 方式一：自动化测试与数据库状态抽检（1 分钟）
1. **查看 GitHub 提交**：打开 https://github.com/moxiao-hash/StudyPilot-Next 确认 `main` 已包含 Stage 1 合并提交与本验收报告。
2. **检查独立数据库表**：
   ```bash
   mysql -u studypilot -pstudypilot studypilot_next -e "SELECT version, description, success FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 5; SHOW TABLES LIKE 'learning_spaces';"
   ```
3. **（可选）抽检新增专项测试**：
   - `cd /Users/moxiao/IdeaProjects/StudyPilot-Next/backend && JAVA_HOME=$(/usr/libexec/java_home -v 17) ./mvnw test -Dtest=LearningSpaceControllerTest,MaterialSpaceIsolationTest,LearningSpaceIsolationTest`
   - `cd /Users/moxiao/IdeaProjects/StudyPilot-Next/ai-service && .venv/bin/python -m pytest -q tests/test_study_scope.py tests/retrieval/test_hybrid_index.py`
   - `cd /Users/moxiao/IdeaProjects/StudyPilot-Next/web && npm test -- --run src/components/AppShell.spec.ts src/stores/learningSpaces.spec.ts`

### 方式二：本机隔离端口实机界面体验（可选）
1. 准备 `StudyPilot-Next/ai-service/.env`（可复制 `ai-service/.env.example` 并填入本地稳定密钥），使用隔离端口启动（绝不占用 `8080`）：
   ```bash
   cd /Users/moxiao/IdeaProjects/StudyPilot-Next
   STUDYPILOT_BACKEND_PORT=8082 STUDYPILOT_AI_PORT=8002 STUDYPILOT_WEB_PORT=5174 ./start-project.sh
   ```
2. 浏览器打开 `http://localhost:5174` 注册/登录后，核验：
   - 侧边栏品牌区下方出现**学习空间切换器**，默认展示 `Java + AI 全栈路线`；
   - 点击 `+ 新建学习空间`（如填写名称 `Rust 系统编程`、学科 `Rust`），确认自动切换并展示新空间的起步 Roadmap（S1/M1/N1）；
   - 在两个空间各自添加一条文本资料或学习目标，来回切换空间，确认资料、路线图、目标均严格隔离互不串台；
   - 体验完成后运行 `./stop-project.sh` 停止隔离服务。
