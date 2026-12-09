# StudyPilot-Next 分阶段实施计划（Stage 0 → Stage 5）

> 日期：2026-12-09
> 依据愿景：[2026-12-09-universal-platform-and-plugin-ecosystem-design.md](../specs/2026-12-09-universal-platform-and-plugin-ecosystem-design.md)
> 硬性门禁：**每个阶段完工后必须停止并通知用户核验，附带清晰可执行的核验清单；经用户确认通过后再进入下一阶段。**

---

## 1. 协作与环境隔离规范

### 1.1 统筹与编码分离
- **Antigravity**：担任统筹协调、契约冻结与独立验收人，不直接编写生产代码；负责拆包、派发、核对 `git diff` 与复跑全量测试。
- **执行端调度**：默认优先调度 **Codex** 进行编码开发；当任务可拆分为独立部分（前后端、AI 服务、测试、专项排查）时，可并行调度 **DeepSeek Harness (DSH)、ZCode、MiniMax Code、WorkBuddy、Qoder、Kimi Code** 在各自独立 `.worktrees/` 与单文件 Owner 边界内推进。
- **临时优先级窗口（2026-12-09 至 2026-12-15，共 6 天）**：下级编码 Agent 第一优先级临时调整为 **ZCode**（`provider: zcode`，`model: default`）；自 **2026-12-16** 起自动恢复 **Codex**（`provider: codex`，`model: group/openai`）为默认第一优先级。并行调度其他本机已安装 Agent 的规则继续有效。

### 1.2 本机并行运行隔离约定
- **严禁触碰旧仓**：`/Users/moxiao/IdeaProjects/StudyPilot` 及其远端 `moxiao-hash/StudyPilot` 保持原样不动。
- **严禁占用受保护端口**：端口 `8080` 为外部受保护 Java 练习项目端口，任何脚本或服务禁止占用。
- **`StudyPilot-Next` 推荐本机端口**：
  - `backend`：`8082`
  - `ai-service`：`8002`
  - `web`：`5174`
  - `agent-service`：`18102`
- **数据库隔离**：推荐新建独立 MySQL 数据库 `studypilot_next`，避免污染旧 `StudyPilot` 的 `studypilot` 数据库。

---

## 2. 类 DSH 插件体验目标（用户侧可见形态）

1. **侧边栏「插件中心（Plugin Manager）」**：
   - 上半区：系统主干能力清单（只读，不可删改）。
   - 下半区：我的插件列表（按 `ownerId` 隔离），展示名称、一句话简介、来源（`Agent 生成` / `外部嵌入`）、版本号、权限摘要、启停开关、诊断日志、卸载/回滚。
2. **Host / Client 双半热加载**：
   - Host 半：每用户每插件独立 SQLite + 轻量沙箱后端（Python/TS），统一走主干 `/api/plugins/{pluginId}/**` 鉴权网关。
   - Client 半：受控沙箱 `<iframe>` + 主干 Bridge SDK，侧边栏即点即用，不重编译 Vue 主应用、不暴露主站凭据。
3. **对话内审批上线**：Agent 生成或分析打包插件 → 沙箱冒烟测试 → 弹出预览窗与权限清单 → 用户点“批准上线”后生效。
4. **L2 轻耦合联动**：插件启用后，主悬浮 Agent 自动加载其声明的工具，可在对话中直接调用（写操作继续走确认卡）。

---

## 3. 分阶段目标与验收标准（Stage 0 → Stage 5）

### Stage 0：新仓基线与独立运行环境就绪（当前阶段）
- **目标**：搭建 `StudyPilot-Next` 独立 Python 虚拟环境（`ai-service/.venv`、`agent-service/.venv`）与前端依赖（`web/node_modules`），跑通四端基线测试并固化阶段规划与基线报告。
- **验收标准**：四端依赖就绪，基线测试结果如实落盘，`StudyPilot-Next` Git 状态干净且与旧仓完全隔离。

### Stage 1（MVP-1A）：通用学习空间与多路线骨架泛化
- **目标**：解除 Java + AI 硬编码，引入**学习空间（Learning Space）**隔离维度；原 Java + AI 12 阶段 V2 路线保留为内置模板之一，支持用户拥有多条独立学科路线。
- **涉及模块**：`backend`（Flyway + 学习空间/路线隔离）、`ai-service`（`study_scope` 泛化 + Qdrant 空间过滤）、`web`（学习空间切换器与新建流程）。
- **验收标准**：可在“Java + AI 内置空间”与新建的“任意学科空间”间自由切换；各空间的 Roadmap、资料、RAG 问答、任务、错题完全隔离不串台。
- **待派发拆包预告**：
  1. 共享契约冻结（`LearningSpace` DTO、API 路径与 Qdrant 元数据过滤字段）；
  2. 后端学习空间隔离与 Flyway 迁移；
  3. `ai-service` 解除 Java+AI 硬编码与 Qdrant 空间过滤；
  4. 前端学习空间切换器与新建弹窗。

### Stage 2（MVP-1B）：对话式 B站/联网搜学导入（方案 B）
- **目标**：打通对话搜学建课闭环：用户指定来源优先，未指定时默认 **B站视频（~50%）+ 公网/GitHub/官方文档（~50%）**；先给检索与大纲预览卡确认，再按**方案 B**（完整骨架 + 第 1 阶段立即可学，后续分阶段按需/后台生成）建课。
- **涉及模块**：`ai-service`（B站元数据/分P/字幕抓取 + 多源解析 + 方案 B 生成流水线）、`backend`、`agent-service`、`web`（导入预览卡 + 节点按需生成）。
- **验收标准**：① 给指定链接可按统一骨架建课；② 只说“我想学 Rust”先出可勾选删改的来源+大纲预览卡，确认后快速生成完整路线图 + 第 1 阶段站内讲义/B站内嵌视频/配套题库，后续阶段按需或后台生成。

### Stage 3（MVP-2A）：类 DSH 插件底座与侧边栏插件中心
- **目标**：搭出**不动主干**的多用户全栈插件底座：主干固定 `/api/plugins/{pluginId}/**` 鉴权网关 + 独立 SQLite + 轻量沙箱后端运行时 + 沙箱 iframe 前端容器 + 侧边栏「插件中心」。
- **涉及模块**：`contracts`（Plugin Bundle v1 契约）、`backend`（网关与元数据）、`plugin-runtime`（隔离沙箱执行器）、`web`（插件中心 + iframe 宿主）。
- **验收标准**：将标准插件包放入用户隔离区 → 在「插件中心」预览权限并批准启用 → 侧边栏立刻热挂载新页面并读写独立 SQLite，停用/卸载零残留，Java/Vue 主干全程免重启。

### Stage 4（MVP-2B）：Agent 造插件 & 打包嵌入 + L2 联动
- **目标**：打通 DSH Creator 风格闭环：Agent 从零生成全栈插件或分析外部网页控制台打包嵌入 → 沙箱自测 → 对话审批卡 → 启用后主 Agent 自动获得该插件工具。
- **涉及模块**：`agent-service`（宿主契约 Inspect + `plugin_builder`/`plugin_manager` + 按 `ownerId` 动态加载的 Tool Registry）、`web`（插件审批预览卡）。
- **验收标准**：跑通 2 个标杆案例：① 一句话生成“背单词/闪卡全栈插件”，审批后侧边栏可用且主 Agent 对话可直接增删词条；② 给一个外部网页控制台，Agent 分析打包后审批直接嵌入侧边栏并可由 Agent 辅助操作。

### Stage 5：全量版演进与强化
- **目标**：结合 MVP-1/2 真实试用反馈迭代体验，升级生产级稳定性与强隔离能力。
- **涉及模块**：全栈 + `plugin-runtime` + `infra`。
- **验收标准**：支持插件版本管理与一键回滚、多阶段后台异步预生成与 Token 预算观测、`PluginRuntime` 平滑升级容器/微沙箱强隔离、插件包导出导入。
