# Stage 2 (MVP-1B) 验收报告：对话式 B站/联网搜学导入与方案 B 分阶段建课

- **验证日期**：2026-12-10
- **目标仓库**：`moxiao-hash/StudyPilot-Next`（`main`）
- **共享契约**：[2026-12-10-stage2-course-ingestion-contract.md](../superpowers/specs/2026-12-10-stage2-course-ingestion-contract.md)
- **合入提交链**：
  - `78bc454`：`docs(stage-2): freeze course ingestion and Scheme B contract`
  - `7be859c`：`feat(stage-2a): implement course import and Scheme B generation`（Codex）
  - `5da1c7e`：`feat(stage-2b): add Bilibili/web course import and Scheme B UI`（Codex）
  - 无冲突合并至 `main`

---

## 1. 本阶段核心交付摘要

1. **后端课程导入与方案 B 分阶段建课（`backend/`）**：
   - 新增 Flyway 迁移 `V55__create_course_imports_and_node_lectures.sql`：`roadmap_nodes` 增加 `lecture_markdown` 与 `content_generation_status`（默认 `'READY'`，100% 兼容既有 125 个 V2 节点）；新建 `course_import_sessions` 表。
   - 新增 `com.moxiao.studypilot.courseimport` 包，实现 `POST /api/course-imports/preview`、`GET /api/course-imports/{importId}`、`GET /api/course-imports`、`POST /api/course-imports/{importId}/confirm`（幂等；若目标空间为 `BUILTIN_TEMPLATE`，自动创建并激活新 `CUSTOM` 空间，保护内置 Java+AI 路线不被破坏）。
   - **方案 B**：确认导入后落库完整 Roadmap 骨架与选中资料（绑定至目标 `spaceId`），仅对 **第 1 阶段（`order == 1`）** 节点立即生成站内讲义，第 2 阶段及以后置为 `PENDING`；提供 `POST /api/roadmaps/current/nodes/{nodeId}/generate-content` 与 `POST /api/roadmaps/current/stages/{stageId}/generate-content` 按需生成与单节点失败独立重试。
   - Java 注册工具严格保持 `50` 个不变。
2. **`ai-service` B站+公网搜学与内容生成（`ai-service/`）**：
   - 新增 `app/course_import/bilibili.py`（BVID 严格校验 `^BV[0-9A-Za-z]{10}$`，支持视频元数据/分P与搜索，无字幕或限流时优雅降级）。
   - 新增 `/internal/course-imports/preview`（支持 `SPECIFIED_SOURCES` 指定链接优先，以及 `AUTO_DISCOVERY` 默认 ~50% B站 + ~50% 公网/GitHub/官方文档；网页抓取走 `SafeWebFetcher` 防 SSRF）与 `/internal/course-imports/generate-content`（有实时 Key 调用 LLM，离线/无 Key 提供结构化 Markdown 确定性降级）。
3. **前端搜学建课弹窗与站内讲义（`web/`）**：
   - 新增 `web/src/services/current/courseImports.ts` 与 `web/src/modules/roadmap/components/CourseImportModal.vue`（输入主题/目标/可选指定链接 → 预览来源勾选、降级提示与大纲 → 确认导入建课）。
   - 更新 `RoadmapView.vue`（增加 `✨ AI 搜学建课` 入口按钮）与 `NodeView.vue`（在自主学习区安全渲染 `lectureMarkdown` + `BilibiliPlayer.vue`，并在 `PENDING`/`FAILED` 时提供 `✨ 生成本节站内讲义` / `重新生成` 按钮）。

---

## 2. 四端全量测试独立复验结果（Antigravity 在合并后的 `main` 复跑）

| 模块 | 执行命令 | 退出码 | 实测结果 |
| :--- | :--- | :---: | :--- |
| **`backend`** | `JAVA_HOME=$(/usr/libexec/java_home -v 17) ./mvnw test` | `0` | **522 通过 / 0 失败 / 0 错误 / 0 跳过**（57.8s，含新增 `CourseImportMigrationTest`、`CourseImportWorkflowTest`、`CourseLectureGeneratorTest`） |
| **`ai-service` (lint)** | `.venv/bin/python -m ruff check app tests` | `0` | **All checks passed!**（0 错误） |
| **`ai-service` (pytest)** | `.venv/bin/python -m pytest -q` | `0` | **248 通过 / 0 失败**（2.89s，新增 `tests/course_import/test_course_imports.py`） |
| **`agent-service`** | `.venv/bin/python -m pytest -q` | `0` | **527 通过 / 0 失败 / 1 跳过**（2m57s） |
| **`web`** | `npm run typecheck && npm run build && npm test -- --run` | `0` | **typecheck 0 错误 / build 通过 / 60 文件 523 通过**（6.27s，新增 `CourseImportModal.spec.ts` 与 `NodeVideoPlayer.spec.ts` 讲义用例） |

---

## 3. 真实 MySQL `studypilot_next` 迁移实机校验

在隔离端口 `8082`（未触碰受保护端口 `8080` 及旧库 `studypilot`）启动打包后的 `backend` jar 对 `studypilot_next` 实机执行 Flyway 迁移，结果如下：

- `/actuator/health` 返回 `UP`（校验完成后已立即停止临时进程）。
- `flyway_schema_history` 最新记录：`V55 | create course imports and node lectures | success = 1`。
- `SHOW TABLES LIKE 'course_import_sessions'` 确认表已创建。

---

## 4. 如何核验 Stage 2（用户核验清单）

1. **查看 GitHub 与数据库**：
   - 打开 https://github.com/moxiao-hash/StudyPilot-Next 确认 `main` 已包含 Stage 2 合并提交与本验收报告。
   - 检查 `studypilot_next` 迁移状态：
     ```bash
     mysql -u studypilot -pstudypilot studypilot_next -e "SELECT version, description, success FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 3; SHOW TABLES LIKE 'course_import_sessions';"
     ```
2. **（可选）本机隔离端口实机界面体验**：
   ```bash
   cd /Users/moxiao/IdeaProjects/StudyPilot-Next
   STUDYPILOT_BACKEND_PORT=8082 STUDYPILOT_AI_PORT=8002 STUDYPILOT_WEB_PORT=5174 ./start-project.sh
   ```
   打开 `http://localhost:5174` 登录后进入 `/roadmap`：
   - 点击 `✨ AI 搜学建课`：
     - **指定来源测试**：输入主题与 B站/GitHub 链接 → 点击联网搜索并预览 → 确认导入建课；
     - **自动搜学测试**：只输入主题（如 `Rust 系统编程入门`）→ 查看 B站 + 公网/GitHub 预览列表与大纲 → 确认导入建课；
   - 验证**方案 B**：第 1 阶段节点直接显示站内讲义与 B站内嵌播放器；切到第 2 阶段节点可见 `✨ 生成本节站内讲义` 按钮，点击即可按需生成（体验完运行 `./stop-project.sh` 即可）。
