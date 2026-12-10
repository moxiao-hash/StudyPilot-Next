# Stage 1 (MVP-1A) 共享契约：通用学习空间与多路线骨架泛化

> 日期：2026-12-10
> 状态：已冻结（供 Stage 1 并行开发包 1A `backend` 与 1B `ai-service` + `web` 严格遵守）
> 依据：[2026-12-09-universal-platform-and-plugin-ecosystem-design.md](./2026-12-09-universal-platform-and-plugin-ecosystem-design.md)

---

## 1. 通用原则与红线

1. **100% 向后兼容**：保留现有 Java + AI 12 阶段 V2 内置路线模板与全部既有接口契约，所有既有测试必须继续通过。
2. **工具数量不变**：Stage 1 不新增 Java `AgentToolRegistry` 工具（保持精确 `50` 个注册工具，确保 `HarnessCapabilityDescriptorExportTest` 与 `AgentToolOutputSchemasTest` 持续绿灯）。
3. **严格隔离**：按 `ownerId` + `spaceId` 隔离不同用户的不同学习空间，且 `ownerId` 仅由后端 `AuthenticatedUser` 派生，严禁信任前端传入的 `ownerId`。

---

## 2. 后端 REST API 契约（`/api/learning-spaces`）

所有接口均需 JWT 认证。

### 2.1 `LearningSpaceResponse`
```json
{
  "id": "uuid",
  "name": "Java + AI 全栈路线",
  "subject": "Java + AI",
  "description": "默认内置的 Java + AI 全栈学习空间",
  "scopeKeywords": "Java, Spring Boot, Python, FastAPI, RAG, Agent",
  "spaceType": "BUILTIN_TEMPLATE",
  "templateId": "uuid-or-null",
  "userRoadmapId": "uuid-or-null",
  "active": true,
  "archived": false,
  "createdAt": "2026-12-10T00:00:00Z",
  "updatedAt": "2026-12-10T00:00:00Z"
}
```
- `spaceType` 枚举：`BUILTIN_TEMPLATE` | `CUSTOM`。

### 2.2 接口清单

1. **`GET /api/learning-spaces`** → `LearningSpaceResponse[]`
   - 返回当前用户所有未归档（`archived = false`）的学习空间，按 `active DESC, createdAt ASC` 排序。
   - **自动引导（Auto-bootstrap）**：若用户尚无任何学习空间，自动为其创建一个 `BUILTIN_TEMPLATE` 默认空间（名称 `Java + AI 全栈路线`，学科 `Java + AI`），关联其已有的活跃 `user_roadmap`（若有），并将该用户既有的 `space_id IS NULL` 业务记录归属到该默认空间。
2. **`GET /api/learning-spaces/current`** → `LearningSpaceResponse`
   - 返回当前激活的学习空间（若无则自动引导）。
3. **`POST /api/learning-spaces`**（`201 Created`）
   - 请求体：
     ```json
     {
       "name": "Rust 系统编程",
       "subject": "Rust",
       "description": "从所有权到异步网络编程",
       "scopeKeywords": "Rust, Cargo, Tokio, Async",
       "activate": true
     }
     ```
     - `name`：必填，非空，最大 120 字符。
     - `subject`：必填，非空，最大 120 字符。
     - `description`：可选，最大 1000 字符。
     - `scopeKeywords`：可选，最大 1000 字符。
     - `activate`：可选，默认 `true`。
   - 行为：创建 `CUSTOM` 空间，并为其生成一条私有 `roadmap_templates`（`owner_id = userId`, `space_id = spaceId`, `roadmap_code = "custom-" + shortId`, `template_version = 1`, `publication_status = PUBLISHED`），包含 1 个起步阶段（`S1`）、1 个起步模块（`M1`）、1 个起步节点（`N1`），以及对应的 `user_roadmaps` 与 `user_roadmap_nodes` 记录。若 `activate = true`，原子切换当前激活空间与 `user_roadmaps.active_slot`。
4. **`POST /api/learning-spaces/{spaceId}/activate`**（`200 OK`）
   - 原子切换当前用户的激活学习空间，并同步切换 `user_roadmaps` 的 `active_slot`（旧激活路线置为 `UserRoadmapStatus.ARCHIVED` + `active_slot = null`，新激活路线恢复为 `UserRoadmapStatus.ACTIVE` + `active_slot = "CURRENT"`）。**不得破坏 `V24` 的 `ck_user_roadmap_active_slot` 约束**。
5. **`PATCH /api/learning-spaces/{spaceId}`**（`200 OK`）
   - 请求体：`{ "name"?, "subject"?, "description"?, "scopeKeywords"? }`，更新空间元信息，返回 `LearningSpaceResponse`。
6. **`DELETE /api/learning-spaces/{spaceId}`**（`204 No Content`）
   - 软归档（`archived = true`）自定义空间。
   - 若为 `BUILTIN_TEMPLATE` 或最后一个未归档空间，拒绝并返回 `409 Conflict`。
   - 若当前正处于激活状态，先自动激活另一个未归档空间后再归档。

---

## 3. 后端数据模型与空间隔离规则

1. **Flyway 迁移 `V53__create_learning_spaces.sql`**：
   - 新建 `learning_spaces` 表（含 `owner_id`, `name`, `subject`, `description`, `scope_keywords`, `space_type`, `template_id`, `active_slot`, `archived`, `created_at`, `updated_at`，以及 `UNIQUE (owner_id, active_slot)`）。
   - 为 `roadmap_templates` 增加可空 `owner_id VARCHAR(36)` 与 `space_id VARCHAR(36)`。
   - 为 `user_roadmaps`、`materials`、`learning_goals`、`learning_plans`、`learning_tasks`、`wrong_question_entries`、`mastery_records` 增加可空 `space_id VARCHAR(36)` 及 `(owner_id, space_id)` 索引。
   - 所有新增列与 JPA Entity 映射必须 100% 一致（确保 H2 `ddl-auto=create-drop` 测试与 MySQL 8 Flyway 均完全一致）。
2. **业务隔离规则**：
   - 新建 `materials`、`learning_goals`、`learning_plans`、`learning_tasks`、`wrong_question_entries`、`mastery_records` 时，若用户存在激活空间，自动绑定 `space_id`（`materials` 创建请求允许可选传 `spaceId`，需校验归属权）。
   - 查询接口（`GET /api/materials`、`GET /api/goals`、`GET /api/plans`、`GET /api/tasks`、`GET /api/wrong-questions`、`GET /api/mastery`）支持可选 `?spaceId=...`；未传且用户有激活空间时，按激活空间过滤（历史 `space_id IS NULL` 记录视为归属默认 `BUILTIN_TEMPLATE` 空间，确保旧数据与旧测试零破坏）。
3. **内部资料任务契约**：
   - `POST /internal/material-processing-jobs/claim` 返回体新增可选字段 `spaceId`（`String | null`）与 `spaceSubject`（`String | null`）。
4. **本地隔离配置**：
   - `backend/src/main/resources/application-local.properties` 将数据库 URL 指向 `jdbc:mysql://localhost:3306/studypilot_next?...`。

---

## 4. `ai-service` 契约

1. **`app/study_scope.py`**：
   - 新增 `LearningScope(subject: str, scope_keywords: str | None = None, is_builtin_java_ai: bool = False)` 与 `build_scope_policy(scope: LearningScope | None = None) -> str`。
   - 扩展 `build_learning_web_query(query: str, *, scope: LearningScope | None = None) -> str`：无参/默认调用保持 100% 向后兼容；非 Java+AI 空间**绝不**注入 `黑马程序员 itheima`（教程类查询使用 `B站 {scope.subject} {query}`，时效/版本事实查询保持原样）。
2. **Qdrant 空间隔离**：
   - `app/retrieval/models.py`：`IndexMaterial` 与 `RetrievedEvidence` 新增 `space_id: str | None = None`。
   - `app/retrieval/hybrid_index.py` & `async_retriever.py`：`upsert` 将 `"spaceId": material.space_id` 写入 payload；`search(...)` 支持可选 `space_id: str | None = None`，传入时追加 `FieldCondition(key="spaceId", match=MatchValue(value=space_id))` 过滤。
   - `app/clients/java_backend.py` & `app/material/processing.py`：从 claim 到的资料任务中读取 `spaceId` 并传入 `IndexMaterial`。

---

## 5. `web` 前端契约

1. **`web/src/services/current/learningSpaces.ts`**：封装上述 6 个 `/api/learning-spaces` 接口。
2. **`web/src/stores/learningSpaces.ts`**：Pinia store，管理 `spaces`、`activeSpace`、`loading`、`error` 及 `loadSpaces()`、`createSpace()`、`activateSpace()`、`updateSpace()`、`archiveSpace()`。
3. **`web/src/components/AppShell.vue`**：
   - 在侧边栏品牌区下方增加**学习空间切换器**，展示当前空间名称与学科，支持下拉切换空间，以及点击 `+ 新建学习空间` 弹出创建弹窗（表单项：名称、学科/主题、关键词(可选)、简介(可选)）。
   - 切换或新建空间后，触发当前学习视图数据刷新，且不得影响 `appShellOptIn.spec.ts` 与 `productionBundleBoundary.spec.ts` 等既有门禁测试。
