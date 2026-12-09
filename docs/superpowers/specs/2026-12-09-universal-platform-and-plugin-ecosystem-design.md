# StudyPilot-Next 架构愿景与设计基线：通用学习平台 + 用户级隔离全栈插件生态

> 日期：2026-12-09
> 状态：架构愿景与设计基线（探讨确认版）
> 新仓库：`moxiao-hash/StudyPilot-Next`（完整继承 `StudyPilot` `main@cf7beb6` 代码与提交历史，旧仓库 `moxiao-hash/StudyPilot` 原样保留）

---

## 1. 现有底座基线（基于 `StudyPilot` `main@cf7beb6`）

`StudyPilot-Next` 直接继承 `StudyPilot` 在 `main@cf7beb6` 的完整工程底座：

- **`backend/`**：Java 17 + Spring Boot 4 + MySQL 8 + Flyway（`V1`–`V48`）+ Redis（缓存、限流与有界异步任务），承担账户认证、学习路线（V1/V2）、学习计划、任务、测验、错题集、权限边界与 Harness 业务桥。
- **`ai-service/`**：Python 3.12 + FastAPI + FastEmbed + Qdrant 本地混合检索，负责资料检索、测验生成与编程题判分、计划调整与产物评审。
- **`agent-service/`**：Python FastAPI + DeepSeek Harness (`dsh`) + Node.js stdio Worker Bridge，负责悬浮 Agent 对话、受治理读写工具、页面导航与实时刷新。
- **`web/`**：Vue 3 + TypeScript + Vite + Pinia，包含 V2 Roadmap（12 阶段 / 24 模块 / 125 节点）与已内置的 `BilibiliPlayer.vue` 官方外链分集播放器。
- **`contracts/`**：跨服务能力矩阵与运行时契约（`agent-capabilities` / `agent-runtime`）。

---

## 2. 核心产品愿景与不可违背的架构红线

`StudyPilot-Next` 的核心目标是在**保留当前稳定主干骨架**的基础上，演进为**“通用学习平台 + 用户级隔离全栈插件生态”**：

1. **主干冻结原则（只增不改）**：
   - 主干后端（Spring Boot 核心业务、鉴权、Roadmap 骨架、计划/任务/测验/审计）、主干前端（Vue 核心工作台）、核心 `ai-service` 与 `agent-service` 作为**不可破坏的底座**。
   - **只允许增量扩展**（挂载新学习空间、挂载新插件），任何用户或运行时 Agent 均**不得修改或删除主干代码与核心服务**；增删改严格限定在当前用户自己创建的插件与学习空间内。
2. **多用户严格隔离**：
   - 面向多用户场景，按 `ownerId` 严格隔离数据存储、插件运行时、前端沙箱上下文、学习空间 RAG 索引与动态 Agent 工具注册，确保用户之间互不干扰、互不可见。
3. **用户自主审批门禁**：
   - 联网课程导入：先向用户展示检索结果与拟导入大纲预览，用户确认后再执行建课入库。
   - 用户全栈插件：经静态安全检查与沙箱验证并生成预览界面/权限清单后，由用户自主审批上线。
4. **渐进落地不设限**：
   - 当前服务器配置为 4 核 4G，先做 MVP 验证可行性，再平滑扩展至全量版；架构抽象按全量版设计，不因初期资源约束阉割扩展能力。

---

## 3. 架构全景图

```mermaid
flowchart TD
    User["用户 / 浏览器 (Vue 3 主干工作台)"] -->|"HTTPS + JWT (/api/**)"| Gateway["Spring Boot 主干底座与统一网关 (冻结只读)"]
    User -->|"悬浮 Agent 对话 (/agent/v1/**)"| AgentSvc["Agent Service (dsh + Tool Registry)"]

    subgraph Core["主干核心业务 (冻结，不可被插件修改)"]
        Gateway --> CoreBiz["鉴权 / Roadmap 骨架 / 计划 / 任务 / 测验 / 审计"]
        CoreBiz --> MySQL["MySQL 8 (核心业务事实源)"]
        Gateway --> AISvc["AI Service (FastAPI + Qdrant + RAG)"]
    end

    subgraph UniversalLearning["支柱一：通用学习平台 + 对话搜学导入"]
        AISvc -->|"B站接口 + 公网/GitHub/官方文档"| Importer["搜学预览与分阶段建课管道 (方案 B)"]
        Importer -->|"按 Learning Space 隔离"| CoreBiz
    end

    subgraph PluginEcosystem["支柱二：万物皆插件 (按 ownerId 严格隔离)"]
        Gateway -->|"/api/plugins/{pluginId}/** 鉴权/归属/限流"| PluginRuntime["PluginRuntime 隔离运行时"]
        PluginRuntime --> PluginBackend["插件后端 (Python/TS 沙箱热加载)"]
        PluginBackend --> PluginSQLite["独立 SQLite (每用户每插件一库)"]
        User -->|"沙箱 iframe + Bridge SDK"| PluginFrontend["插件前端 (免重编译热挂载)"]
        AgentSvc -.->|"L2 轻耦合：按 ownerId 动态加载"| PluginTools["User Plugin Tool Registry"]
        PluginTools -.->|"受控 READ / WRITE 确认卡"| Gateway
    end
```

---

## 4. 支柱一：通用学习平台与对话式联网/B站搜学导入

### 4.1 统一骨架泛化（复用 V2 Roadmap）

- 保留并泛化现有的 **V2 Roadmap 骨架**：`学习空间 / 用户路线 → 阶段（Stage）→ 模块（Module）→ 节点（Node）→ 站内讲义 / B站视频 / 配套题库 / 计划任务 / 错题与掌握度`。
- 原有的 Java + AI 12 阶段路线保留为**内置模板之一**，不推倒重做。
- 引入**学习空间（Learning Space）**隔离维度：同一用户的不同学科路线，其资料、Qdrant 向量索引、计划、任务、错题与掌握度严格按学习空间隔离，避免跨学科串上下文。
- 解除 `ai-service/app/study_scope.py` 与 `RoadmapCatalogImporter` 对 Java + AI 静态目录的硬编码绑定，使内置模板与用户动态导入路线统一落入同一套领域模型。

### 4.2 来源策略与 B站视频接入

- **用户指定优先**：若用户明确指定了导入来源或路径（如特定 URL、B站视频/合集链接、GitHub 仓库、文档路径等），严格按用户指定抓取解析，并重构为统一的 Roadmap 骨架。
- **未指定时自动配比**：若用户仅描述学习目标而未指定来源，默认按 **B站视频（约 50%）+ 公网文字/官方文档/GitHub（约 50%）** 组合检索，深度抓取多源全文并自动生成站内讲义、路线节点与配套题库，尽量让用户在站内完成学习闭环，减少跳出平台。
- **B站视频接入方式**：聚焦 B站，通过 B站公开接口获取视频元数据、分P目录及可用字幕/简介；前端直接复用已有的 `BilibiliPlayer.vue` 在节点页内嵌播放（不下载原始视频流到本地）。若 B站无合适资源或无法提取字幕，则自动以公网/GitHub/官方文档补足讲义内容，并向用户如实提示来源。

### 4.3 预览确认门禁与方案 B（分阶段渐进生成）

1. **预览确认门禁**：Agent 完成检索与大纲编排后不直接落库，先向用户呈现结构化导入预览清单（拟导入的 B站视频列表、文档来源、拟拆分的阶段/节点大纲、抓取受限时的降级说明），支持用户增删来源或调整结构后点击确认再正式导入。
2. **方案 B（分阶段渐进生成节奏）**：
   - 用户确认后**快速完成**：整张 Roadmap 骨架落库 + 已抓取资料切片入 RAG + **第 1 阶段**的完整站内讲义与配套题库生成完毕，让用户立即开始学习。
   - 后续阶段/节点：支持用户点击按需触发生成，或随学习进度在后台异步预生成；单节点生成失败支持独立重试，不阻断整门课程。

---

## 5. 支柱二：“万物皆插件”用户级隔离全栈插件生态（类 DSH 模式）

### 5.1 两种插件生产路径 → 统一标准插件包

无论是哪一种需求，经由 Agent 分析与构建后，均统一产出**标准插件包（Plugin Bundle）**：

- **路径 A（从零生成全栈模块）**：用户通过对话提出新功能需求（包含新数据表 + 后端 CRUD/算法接口 + 前端页面，例如“艾宾浩斯英语背单词模块”），Agent 自动生成并打包。
- **路径 B（类 DSH 分析打包嵌入）**：用户提供已有的网页控制台、外部小工具、API 或代码项目，经 Agent 分析其结构与接口后打包适配，直接嵌入 StudyPilot 侧边栏并接入 Agent 工具集。

### 5.2 标准插件包契约（Plugin Bundle Contract）

每个插件包严格保存在对应用户的隔离目录内，包含 4 个标准部分：

- `manifest.json`：插件元信息、版本号、所需权限声明、后端路由表、前端入口，以及**暴露给主干 Agent 的 Tool Schema**。
- `storage/`：**每用户每插件独立的 SQLite 数据库文件**。支持真实建表、索引与 SQL CRUD，彻底隔绝跨用户串库风险，完全不污染主干 MySQL，卸载插件即干净清理。
- `backend/`：轻量沙箱后端逻辑（**Python / TypeScript 脚本**，支持“声明式 CRUD + 自定义算法函数”），秒级热加载，无需重启 Java 主干。
- `frontend/`：热加载前端包，以**受控沙箱 `<iframe>` + 主干注入轻量 Bridge SDK** 嵌入侧边栏或插件视图——无需重新编译 Vue 主应用，拿不到主站登录凭据且无法破坏主站 DOM，天然适配外部网页控制台的打包嵌入。

### 5.3 主干统一网关与可演进运行时

- **固定不变的主干网关**：Spring Boot 主干仅新增统一网关 `/api/plugins/{pluginId}/**`，负责 JWT 鉴权、校验 `plugin.ownerId == currentUserId`、校验插件状态为 `ENABLED`、限流与操作审计，随后将请求转发给隔离的 `PluginRuntime`。
- **可演进的 `PluginRuntime` 抽象**：MVP 阶段在 4 核 4G 服务器上采用轻量级隔离沙箱运行时 + 独立 SQLite 快速验证；全量版可平滑升级为容器/微沙箱级强隔离，上层标准插件包零改动。

### 5.4 L2 轻耦合联动（Agent 可用，主干零侵入）

- 插件不直接写入或侵入主干核心业务数据库。
- 在 `agent-service` 新增按 `ownerId` 动态加载的 **User Plugin Tool Registry**：当用户审批启用某个插件后，主干悬浮 Agent 在对话中即可自动发现并调用该插件声明的工具，继续遵循 StudyPilot 现有的 `READ` 自动读取 / `WRITE` 预览确认卡治理机制。

### 5.5 插件全生命周期与用户自主审批流

```text
DRAFT（Agent 从零生成或分析打包）
  → SANDBOX_VERIFY（静态安全检查 + 隔离沙箱冒烟测试 + 生成预览界面与权限清单）
  → PENDING_APPROVAL（用户预览界面与权限清单，自主审批上线）
  → ENABLED（正式启用，挂载侧边栏与 Agent 工具） / DISABLED / ROLLBACK / DELETED
```

---

## 6. 分阶段演进路线（先 MVP 验证，再全量版扩展）

1. **Phase 1（MVP-1）：通用学习平台 + 对话式 B站/联网搜学导入**
   - 泛化 Roadmap 与学习空间隔离（兼容保留 Java + AI 内置模板）。
   - 打通“对话提需求 / 给链接 → B站接口 + 联网搜索 → 预览确认卡 → 方案 B 生成全骨架 + 第 1 阶段站内讲义/题库 + B站内嵌播放”。
2. **Phase 2（MVP-2）：用户级隔离全栈插件引擎最小闭环**
   - 落地主干 Plugin Gateway + 独立 SQLite + Python/TS 轻量沙箱后端 + 沙箱 iframe 前端 + L2 Agent 动态工具注册 + 用户自主审批流。
   - 以 2 个标杆插件完成端到端验收：
     1. **从零生成全栈学习模块**（如艾宾浩斯背单词/闪卡插件）；
     2. **类 DSH 打包嵌入**（将一个网页控制台经 Agent 分析打包直接嵌入 StudyPilot）。
3. **Phase 3（全量版演进）**
   - 插件版本管理与一键回滚、多阶段后台异步预生成调度队列、容器/微沙箱级强隔离运行时、资源配额与用量观测、插件包导出/导入与可选模板复用。

---

## 7. 关键风险与待细化设计议题

- **B站接口稳定性与无字幕降级**：B站部分视频可能无官方字幕或触发限流，需在预览阶段明确提示，并自动用公网/GitHub/官方文档补齐讲义。
- **插件沙箱安全与资源隔离**：需限制插件后端的文件系统访问、网络出站白名单、单次执行超时与内存上限，防止恶意或死循环脚本拖垮宿主。
- **iframe CSP 与 Bridge SDK 鉴权边界**：确保插件前端无法读取主站 `localStorage` / Cookie / Token，所有主干能力调用均通过受控 `postMessage` Bridge 转发至网关鉴权。
- **长课程生成的 Token 成本与断点续传**：方案 B 后续阶段的后台预生成需支持任务幂等、失败重试与用量预算控制。
- **内嵌网页控制台的网络策略**：类 DSH 打包嵌入外部控制台时，需在后续详细设计中明确仅允许公网 HTTPS 代理还是支持受控本地服务连接。
