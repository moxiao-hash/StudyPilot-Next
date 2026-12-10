# Stage 2 (MVP-1B) 共享契约：对话式 B站/联网搜学导入与方案 B 分阶段建课

> 日期：2026-12-10
> 状态：已冻结（供 Stage 2 并行开发包 2A `backend` 与 2B `ai-service` + `web` 严格遵守）
> 依据：[2026-12-09-universal-platform-and-plugin-ecosystem-design.md](./2026-12-09-universal-platform-and-plugin-ecosystem-design.md)

---

## 1. 通用原则与红线

1. **内置模板不可破坏**：`BUILTIN_TEMPLATE`（Java + AI 全栈路线）绝不允许被导入流程覆盖或修改。当用户在默认 `BUILTIN_TEMPLATE` 空间发起导入并确认时，后端必须自动新建并激活一个 `CUSTOM` 学习空间承载新课程。
2. **工具数量不变**：Stage 2 不新增 Java `AgentToolRegistry` 工具（保持精确 `50` 个注册工具）。
3. **SSRF 与 BVID 安全门禁**：
   - 任意外部网页抓取必须走 `ai-service` 既有的 `SafeWebFetcher`（拦截私网/回环地址）。
   - B站请求仅允许访问 `api.bilibili.com` / `www.bilibili.com`，且 BVID 严格校验 `^BV[0-9A-Za-z]{10}$`。
4. **离线确定性单测**：`ai-service` 与 `backend` 单测必须注入/Mock 外部网络与 LLM 调用，不得依赖真实外网。

---

## 2. 数据库迁移（`V55__create_course_imports_and_node_lectures.sql`）

1. **`roadmap_nodes` 新增列**：
   - `lecture_markdown LONGTEXT NULL`
   - `content_generation_status VARCHAR(20) NOT NULL DEFAULT 'READY'`（默认 `'READY'`，保证既有 125 个 V2 节点与历史测试 100% 向后兼容；Stage 2 新建课程的 Stage 2+ 节点初始为 `'PENDING'`）。
2. **新建 `course_import_sessions` 表**：
   - `id VARCHAR(36) PRIMARY KEY`
   - `owner_id VARCHAR(36) NOT NULL`（FK `app_users(id)`）
   - `space_id VARCHAR(36) NOT NULL`（FK `learning_spaces(id)`）
   - `topic VARCHAR(200) NOT NULL`
   - `goal VARCHAR(1000)`
   - `source_mode VARCHAR(30) NOT NULL`（`SPECIFIED_SOURCES` | `AUTO_DISCOVERY`）
   - `status VARCHAR(30) NOT NULL`（`WAITING_CONFIRMATION` | `CONFIRMED` | `FAILED`）
   - `specified_urls_json LONGTEXT`
   - `sources_json LONGTEXT NOT NULL`
   - `outline_json LONGTEXT NOT NULL`
   - `warnings_json LONGTEXT`
   - `result_summary_json LONGTEXT`
   - `created_at TIMESTAMP(6) NOT NULL`
   - `updated_at TIMESTAMP(6) NOT NULL`
   - 索引：`idx_course_import_owner_space (owner_id, space_id, created_at)`。

---

## 3. 后端公共 REST API（`/api/course-imports` 与节点按需生成）

所有接口均需 JWT 认证，`ownerId` 仅从 `AuthenticatedUser` 派生。

### 3.1 `POST /api/course-imports/preview`（`201 Created`）
- 请求体：`{ "spaceId"?: string, "topic": string (必填, max 200), "goal"?: string (max 1000), "specifiedUrls"?: string[] (max 20) }`
- 行为：解析目标空间（显式 `spaceId` 校验归属，或取当前激活空间），调用 `ai-service` `POST /internal/course-imports/preview`，落库 `course_import_sessions`（`status = "WAITING_CONFIRMATION"`），返回 `CourseImportPreviewResponse`：
  ```json
  {
    "importId": "uuid",
    "spaceId": "uuid",
    "status": "WAITING_CONFIRMATION",
    "topic": "Rust 系统编程入门",
    "goal": "两周掌握所有权与异步编程",
    "sourceMode": "AUTO_DISCOVERY",
    "sources": [
      {
        "id": "src-1",
        "sourceType": "BILIBILI",
        "title": "Rust 零基础全套教程",
        "url": "https://www.bilibili.com/video/BV1xxxxxxxxx",
        "bvid": "BV1xxxxxxxxx",
        "pageCount": 24,
        "summary": "...",
        "selected": true,
        "degradedReason": null
      }
    ],
    "outline": {
      "title": "Rust 系统编程入门路线",
      "description": "...",
      "stages": [
        {
          "code": "S1",
          "order": 1,
          "title": "基础语法与所有权",
          "summary": "...",
          "modules": [
            {
              "code": "M1",
              "order": 1,
              "title": "环境与核心语法",
              "summary": "...",
              "nodes": [
                {
                  "code": "N1",
                  "order": 1,
                  "title": "Cargo 与变量绑定",
                  "objectives": ["..."],
                  "highFrequency": ["..."],
                  "commonMistakes": ["..."],
                  "searchKeywords": ["Rust", "Cargo"],
                  "difficulty": "EASY",
                  "estimatedMinutes": 35,
                  "practiceMinutes": 15,
                  "videoResources": [
                    { "bvid": "BV1xxxxxxxxx", "page": 1, "title": "P1 安装与 Cargo", "durationSeconds": 600 }
                  ],
                  "sourceIds": ["src-1"]
                }
              ]
            }
          ]
        }
      ]
    },
    "warnings": ["..."],
    "createdAt": "ISO-8601",
    "updatedAt": "ISO-8601"
  }
  ```

### 3.2 `GET /api/course-imports/{importId}` 与 `GET /api/course-imports`
- `GET /api/course-imports/{importId}`：返回单条预览/确认结果（校验 `ownerId`）。
- `GET /api/course-imports?spaceId=...`：返回当前空间（或指定空间）的导入历史列表。

### 3.3 `POST /api/course-imports/{importId}/confirm`（`200 OK`，幂等）
- 请求体：`{ "selectedSourceIds"?: string[], "outline"?: CourseImportOutline, "createNewSpaceIfBuiltin"?: boolean (默认 true) }`
- 行为（**方案 B**）：
  1. 若已为 `CONFIRMED`，幂等返回既有 `CourseImportConfirmResponse`。
  2. 若目标空间为 `BUILTIN_TEMPLATE`，自动创建并激活一个新的 `CUSTOM` 学习空间承载本课程，保护内置 Java+AI 路线不被破坏。
  3. 将完整 Roadmap 骨架（`roadmap_templates` + 全部 `stages` / `modules` / `nodes` 含 `video_resources_json`）写入目标空间并同步 `user_roadmaps` / `user_roadmap_nodes`。
  4. 将用户勾选的来源导入 `materials`（绑定到目标 `spaceId`），实现空间级 RAG 隔离。
  5. **方案 B 分阶段生成**：立即调用 `ai-service` `POST /internal/course-imports/generate-content` 为 **第 1 阶段（`order == 1`）** 节点生成 `lectureMarkdown` 并置 `contentGenerationStatus = 'READY'`（单节点失败置 `'FAILED'`，不阻断整门课）；**第 2 阶段及以后（`order > 1`）** 节点初始置 `contentGenerationStatus = 'PENDING'`。
  6. 返回 `CourseImportConfirmResponse`：
     `{ importId, spaceId, templateId, userRoadmapId, status, stageCount, moduleCount, nodeCount, stage1ReadyNodeCount, pendingNodeCount, importedMaterialCount, warnings }`。

### 3.4 节点/阶段按需生成与重试（方案 B）
- `POST /api/roadmaps/current/nodes/{nodeId}/generate-content`（`200 OK`）：调用 `ai-service` 为当前节点生成 `lectureMarkdown`，落库并置 `READY`（失败置 `FAILED`），驱逐路线缓存，返回更新后的 `RoadmapNodeResponse`。
- `POST /api/roadmaps/current/stages/{stageId}/generate-content`（`200 OK`）：为该阶段所有 `PENDING`/`FAILED` 节点按需生成讲义（单节点失败隔离），返回 `{ stageId, generatedNodeIds, failedNodeIds, totalNodes }`。
- `RoadmapNodeResponse` 新增：`@JsonInclude(NON_NULL) String lectureMarkdown` 与 `String contentGenerationStatus`（`READY` | `PENDING` | `GENERATING` | `FAILED`）。

---

## 4. `ai-service` 内部契约（`/internal/course-imports/*`，`X-Internal-Service-Token`）

1. **`POST /internal/course-imports/preview`**：
   - 请求体：`{ ownerId, spaceId, topic, goal?, specifiedUrls?: string[], scopeKeywords? }`
   - 双模式：
     - `specifiedUrls` 非空（`SPECIFIED_SOURCES`）：B站链接通过 `BilibiliClient`（`api.bilibili.com/x/web-interface/view` + 可用字幕/简介）解析分P；网页/GitHub 链接通过 `SafeWebFetcher` 抓取正文；整合成统一 `stages -> modules -> nodes`。
     - `specifiedUrls` 为空（`AUTO_DISCOVERY`）：默认按 **B站视频（~50%）+ 公网/GitHub/官方文档（~50%）** 组合检索并编排大纲；若 B站无结果、限流或无字幕，自动用公网/GitHub/官方文档补足并在 `warnings[]` 如实提示。
2. **`POST /internal/course-imports/generate-content`**：
   - 请求体：`{ ownerId, spaceId, topic, stageTitle, nodeTitle, objectives, searchKeywords, videoResources, sourceSnippets }`
   - 返回：`{ lectureMarkdown, objectives?, highFrequency?, commonMistakes?, quizBlueprint?, warnings }`（有可用 LLM 时调用 LLM 生成高质量站内讲义，无实时 Key 或离线测试时提供结构化 Markdown 确定性降级）。

---

## 5. `web` 前端契约

1. `web/src/types/roadmap.ts`：`RoadmapNode` 新增可选 `lectureMarkdown?: string | null` 与 `contentGenerationStatus?: 'READY' | 'PENDING' | 'GENERATING' | 'FAILED'`。
2. `web/src/services/current/courseImports.ts`：封装 `previewCourseImport`、`getCourseImport`、`listCourseImports`、`confirmCourseImport`、`generateNodeContent`、`generateStageContent`。
3. `web/src/modules/roadmap/components/CourseImportModal.vue`：两步弹窗（输入主题/目标/可选指定链接 → 预览来源勾选、降级提示与大纲 → 确认导入并建课）。
4. `web/src/modules/roadmap/RoadmapView.vue`：增加 `✨ AI 搜学建课` 入口按钮，导入完成后刷新学习空间与路线图。
5. `web/src/modules/roadmap/NodeView.vue`：在自主学习区渲染 `node.lectureMarkdown` 与 `BilibiliPlayer.vue`；当 `contentGenerationStatus` 为 `PENDING` 或 `FAILED` 时展示 `✨ 生成本节站内讲义` / `重新生成` 按钮。
