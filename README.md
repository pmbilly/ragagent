<p align="center">
  <img alt="RagAgent" src="https://github.com/pmbilly/ragagent/blob/main/frontend/apps/console/src/assets/img/RagAgent.webp?raw=true" width="40%">
</p>

<p align="center">
  <img alt="JDK" src="https://img.shields.io/badge/JDK-21-orange">
  <img alt="Spring Boot" src="https://img.shields.io/badge/Spring%20Boot-3.5-6DB33F">
  <img alt="Vue" src="https://img.shields.io/badge/Vue-3.5-42B883">
  <img alt="PostgreSQL" src="https://img.shields.io/badge/PostgreSQL-17%20%2B%20pgvector-4169E1">
  <img alt="License" src="https://img.shields.io/badge/License-MIT-blue">
</p>

<p align="center">
[<a href="https://github.com/pmbilly/ragagent">GitHub</a>] · [<a href="https://github.com/pmbilly/ragagent/tree/main/docs">文档</a>] · [<a href="https://github.com/pmbilly/ragagent/issues">Issues</a>]
</p>

# RagAgent

**企业级 RAG + Agent 平台**：一套可自托管的后端服务与 Web 控制台 —— 文档摄取、知识库问答、Wiki 协作、Agent 工具编排、多渠道接入与 MCP 生态。

---

## 目录

- [功能特性](#功能特性)
- [架构](#架构)
- [技术栈](#技术栈)
- [快速开始](#快速开始)
- [配置项](#配置项)
- [API 概览](#api-概览)
- [目录结构](#目录结构)
- [开发与测试](#开发与测试)
- [许可与致谢](#许可与致谢)

## 功能特性

<details open>
<summary><b>知识库与检索</b></summary>

- **文档摄取管线**：多格式解析（独立 gRPC 文档解析服务）→ 分块 → 实体/关系抽取 → 向量化，全程可重试、可重处理
- **混合检索**：向量召回 + 关键词召回，融合打分与可插拔**重排**；阈值、TopK、融合策略按知识库配置
- **三种向量/检索引擎适配**：Postgres（默认，pgvector + PGroonga）、Elasticsearch、Milvus —— 知识库之间可混用；其余六种实现保留源码但停用
- **知识形态**：文件 / FAQ / 网页 / 知识图谱；Wiki 页面、文件夹树与链接图
- **连接外部数据源**：飞书、GitLab、Notion、语雀、RSS、IMA 等连接器按计划同步

</details>

<details open>
<summary><b>问答与 Agent</b></summary>

- **流式问答（SSE）**：检索 → 重排 → 生成 → 引用装配的完整链路，全程事件流式推送
- **Agent 执行循环**：ReAct 风格的思考/行动/观察循环，内置上下文压缩、Token 预算与用量统计
- **工具族（27 个注册的内置工具，另有 6 个沙箱族工具名保留常量暂未接线，MCP 服务可再挂载外部工具）**：知识检索、Wiki 读写、文档与图片分析、SQL/数据表分析（DuckDB）、网页搜索与抓取、思维链、待办清单、技能读取……
- **技能（Skills）**：以 `SKILL.md` 为载体的三级注入（元数据 / 正文 / 资源），支持平台内置层与租户自建
- **会话能力**：多轮上下文、长期记忆召回、运行中转向（steer）与取消、消息附件与图片

</details>

<details open>
<summary><b>集成与接入</b></summary>

- **26 家 LLM 提供商**：OpenAI、Anthropic、Gemini、DeepSeek、通义千问（阿里云）、智谱、火山引擎、月之暗面、MiniMax、Ollama 本地部署……统一为同一套模型配置与调用面
- **Embedding / 重排客户端族**：按模型能力自动装配，支持批处理与并发控制
- **MCP（Model Context Protocol）**：接入外部 MCP 服务、按需发现工具、OAuth 授权，高危工具走人工审批闸门；另附独立交付的 MCP 参考服务
- **IM 渠道（9 种）**：飞书、企业微信、钉钉、微信、Telegram、Slack、Mattermost、QQ 机器人、云之家 —— 平台验签回调 + 长连接
- **网页搜索与抓取**：多家搜索提供商 + 受 SSRF 防护的抓取器

</details>

<details open>
<summary><b>平台与治理</b></summary>

- **多租户**：Sa-Token 双逻辑会话 + API Key 双通道，租户成员、邀请与角色权限（RBAC）
- **审计**：三条独立游标流，只追加写入
- **工具审批**：高危工具的人工闸门（申请 / 通过 / 拒绝）
- **文件与存储**：本地 / 对象存储后端、文件代理与预签名访问
- **可观测**：进程内事件总线 + SSE 流管理（内存 / Redis 双后端）、OTLP 追踪导出
- **统一契约**：统一响应外壳 `{code,message,data}` 与错误码约定（健康探针等基础设施端点除外）；前端类型与后端字段由 CI 守卫对齐

</details>

## 架构

五个 Maven 模块，**依赖单向、边界在编译期强制**：越界依赖无法编译，模块之间只认契约。

```
:app               ──►  全部模块（组合根：启动类 + 12 个装配类 + 17 个业务域）
:agent-engine      ──►  :framework  :model-runtime（模型上下文词汇）
:retrieval-engine  ──►  :framework
:model-runtime     ──►  :framework
:framework         ──►  （无模块依赖：技术底座 + 通用面 + 跨域词汇）
```

| 模块 | 职责 | 依赖 |
|---|---|---|
| `:framework` | **技术底座**：Web 统一外壳与错误形态、SSRF 防护、事件总线、SSE 流管理、追踪与装饰、提示词与配置装载、持久化方言与租户过滤、通用面（`error` / `event` / `json` / `text` / `pagination`）、跨域词汇（`vocabulary`）、租户与 API Key（`tenant`） | 无 |
| `:model-runtime` | **模型运行时**：26 家 LLM provider 的传输与出站请求体拼装、Embedding / 重排客户端族、模型上下文协议（工具调用与思考块解析）、抽取、Ollama 本地模型管理、SSE 流泵与 langfuse 装饰 | framework |
| `:retrieval-engine` | **检索引擎**：三种启用向量/检索后端的适配与注册、混合检索融合、重排管线、索引写入与向量店连通性探测 | framework |
| `:agent-engine` | **Agent 引擎**：ReAct 执行循环与阶段（think/act/observe/finalize）、工具注册表与工具框架、技能目录与装载、上下文压缩、预算与转向 | framework · model-runtime |
| `:app` | **应用（组合根 + 业务域）**：17 个业务域（知识库、会话、Wiki、Agent 管理、MCP（含工具审批）、IM、数据源、认证（含租户）、审计、记忆、收藏、系统设置……）含 72 个控制器与持久层，外加应用入口与 12 个全局装配类。只出不进（无任何模块依赖它） | 全部 |

全部模块合计 **72 个业务控制器**（另有 1 个 `/health` 基础设施探针）。

**三条设计原则**

1. **契约面纯 JDK**：跨模块的公开类型集中在各模块的 `api` 包与 `framework.{error,event,json,text,pagination,vocabulary,tenant}`，不允许出现任何框架或实现依赖 —— 它同时是前端契约、API 形状与可测试边界的唯一来源。
2. **端口下沉，实现在下**：业务域通过契约端口消费能力模块（检索、模型、Agent），实现由装配层注入；跨模块协作不靠"互相 import"，靠端口与组合根。
3. **服务端分层**：HTTP 面只编排、领域服务承载用例、仓储封装软删与方言差异；一类型一文件，每个包有 `package-info.java` 说明职责与依赖判据。
4. **业务域模块边界**：17 个域以 Spring Modulith `@ApplicationModule` 建模；跨域只依赖对方 `api`（或经批准的特殊面），`mvn verify` 中的 `ApplicationModules.verify()` 兜底模块环与内部实现泄漏。

**一次问答的数据流**

```
POST（SSE）                                     ← 前端 / 任意 HTTP 客户端
  → :app 会话域（鉴权 · 租户作用域 · 消息落库 · SSE 事件）
    → :agent-engine 执行循环
      ├─ :retrieval-engine  混合检索（向量 + 关键词）→ 重排
      ├─ :model-runtime     LLM 调用（流式）· 工具调用解析 · 用量统计
      └─ 内置/外部工具     知识检索 · Wiki · 数据查询 · 网页抓取 · MCP
  → 事件经 :framework 事件总线与流管理器推送（统一外壳 · camelCase 键）
```

## 技术栈

| 层 | 选型 |
|---|---|
| 语言与框架 | JDK 21（虚拟线程用于管线并发与工具并行）· Spring Boot 3.5 |
| 数据访问 | MyBatis-Plus + XML/仓储门面 · Flyway V1 基线（57 应用表 · bigint 代理键 · timestamptz · RLS）+ V2~V6 增量（归属列收窄、5 张 JobRunr 系统表、事务性 outbox、延迟投递列、V6 DROP `auth_tokens`） |
| 数据库 | PostgreSQL 17 + pgvector（默认以 PGroonga 提供检索能力）· Redis 7（事件流、限流、跨实例协调） |
| 检索引擎 | pgvector · Elasticsearch · OpenSearch · Milvus · Qdrant · Weaviate · 腾讯 VectorDB · Doris · SQLite |
| 模型接入 | 26 家 LLM 提供商 · Embedding / 重排客户端族 · Ollama 本地模型 |
| 文档解析 | 独立 gRPC 服务（proto 随仓库交付，构建期生成本地客户端） |
| 其它 | 数据分析走 DuckDB JDBC · OTLP 追踪导出 · gRPC / protobuf |
| 前端 | Vue 3.5 + Vite 7 + TypeScript + Pinia + Vue Router（国际化支持） |
| 测试 | JUnit 5 + AssertJ + MockMvc + H2；手写 HTTP 桩覆盖 LLM / Ollama / OAuth / IM / 数据源 |

## 快速开始

**前置**：JDK 21、Docker、Node 22+。

```bash
# 1) 配置：dev 端口 8083、检索驱动 postgres、OIDC state / Sa-Token 相关配置都在这里
cp .env.example .env

# 2) 配模型（**首次问答必需**）：复制样例，并在 .env 里补 LLM_BASE_URL / LLM_API_KEY
#    （用本地 Ollama 的话改样例末尾那段，不需要 key）
#    不配的话页面能打开，但第一次提问会失败——系统里没有任何可用模型
mkdir -p config && cp deploy/builtin_models.yaml.example config/builtin_models.yaml
#    （config/ 是运行期目录、不入库，首次需自建）

# 3) 基础设施：PostgreSQL(15432) + Redis(16379) + 文档解析服务(50051)
docker compose up -d

# 4) 启动后端（:8083；脚本先构建再起 jar，环境变量口径与 dev-env.sh 一致）
bash scripts/dev/java-server-up.sh

# 5) 启动前端（:5173，/api 代理到 8083）
cd frontend && pnpm install --frozen-lockfile && pnpm run dev
```

起服前可以先体检，缺什么会直接给修复命令：

```bash
bash scripts/dev/doctor.sh
```

也可以一条命令起基础设施 + 后端（日志落在 `/tmp/ragagent-java-server.log`）：

```bash
bash scripts/dev/dev-up.sh              # 加 --with-frontend 连同前端一起起
```

起服日志会打印一行 `[capabilities]`（检索 / `tokens=sa-token` / 存储目录 / Redis / 流管理器）；检索引擎为空或未注册时会另起 WARN。

完整的文档索引（新人路径 / 维护者路径）见 [`docs/README.md`](docs/README.md)；深度阅读见《[详细技术文档](docs/详细技术文档.md)》——按章拆分在 `docs/` 下的 30 份（模型层 / 检索引擎 / 问答与入库管线 / Agent / 渠道 / 安全 / 配置总表 / 部署基线 / 扩展点总表）。

首次使用先注册账号（自助注册会创建你自己的个人空间，你是该空间的 owner）：

```bash
curl -s -X POST http://localhost:8083/api/admin/v1/auth/register \
  -H 'Content-Type: application/json' \
  -d '{"username":"demo","email":"demo@example.com","password":"Passw0rd!"}'
```

**容器化部署**（镜像内默认 :8080，与 dev 的 :8083 无关）

```bash
docker build -t ragagent-server .
docker run --rm -p 8080:8080 --env-file .env ragagent-server
```

> 容器内的 `localhost` 指向容器自身：`.env` 里的 `DB_HOST=localhost` 只适用于 host-run。
> 容器部署需要把 `DB_HOST`/`REDIS_HOST` 指向容器可达的地址，并为
> `LOCAL_STORAGE_BASE_DIR`（镜像默认 `/app/data/files`）挂持久卷。
> 镜像内已包含 Flyway 迁移脚本，路径与镜像的 `WORKDIR` 绑定；调整工作目录或迁移位置时需同步 Dockerfile。

## 配置项

配置集中在 `backend/app/src/main/resources/application.yml`，全部为 `${ENV_VAR:default}` 形式，无 profile 分文件。常用变量：

| 变量 | 缺省 | 说明 |
|---|---|---|
| `SERVER_PORT` | 8080 | 服务端口（dev `.env` 用 8083） |
| `DB_HOST` / `DB_PORT` | localhost / 15432 | PostgreSQL（PGroonga） |
| `DB_USER` / `DB_PASSWORD` | postgres / postgres123!@# | 数据库凭据，与 compose 容器一致 |
| `DB_NAME` | RagAgent | 库名，与 compose 容器初始化库名一致 |
| `REDIS_HOST` / `REDIS_PORT` | localhost / 16379 | 事件流、限流、跨实例协调与会话存储（Sa-Token） |
| `REDIS_PASSWORD` | — | 仅当 Redis 开启 requirepass 时设置 |
| `DOCREADER_ADDR` | localhost:50051 | 文档解析 gRPC 地址 |
| `SYSTEM_AES_KEY` | — | 敏感配置（模型密钥等）的落库加密密钥，必填 |
| `RAGAGENT_AUTH_OIDC_STATE_SECRET` | 随机生成 | OIDC state 的 HMAC 密钥；不设则进程内随机（未完成的 OIDC 登录重启后失效） |
| `RETRIEVE_DRIVER` | 空 | 检索引擎列表；**为空 = 检索关闭**，dev 填 `postgres` |
| `LOCAL_STORAGE_BASE_DIR` | `${user.home}/ragagent-data/files` | 本地存储根目录，必须持久化；勿放 `/tmp` |
| `SPRINGDOC_ENABLED` | false | 本地 Scalar API 文档 / OpenAPI 开关 |

完整清单见 [`.env.example`](.env.example)；全部可调开关（模型并发、流管理器后端、各域 Redis 开关等）见 `application.yml`。

## API 概览

- **风格**：REST + JSON（键一律 camelCase），流式接口走 SSE
- **认证**：`Authorization: Bearer <Sa-Token access>`；服务间/脚本可用 API Key
- **响应外壳**：统一 `{ "code": …, "message": …, "data": … }`，错误码与可空字段显式声明
- **API 文档**：默认关闭；本地 `SPRINGDOC_ENABLED=true bash scripts/dev/java-server-up.sh` 后访问 `http://localhost:8083/scalar`（Scalar UI，生产保持 false）

三组前缀：`/api/admin/v1`（控制台会话）、`/api/open/v1`（API Key / MCP 集成）、
`/api/v1`（访客/挂件与基础设施）。同一能力可双挂（如知识库、模型、会话；控制器方法相同）。

| 资源 | 前缀 |
|---|---|
| 认证与账号 | `/api/admin/v1/auth` |
| 知识库与文件 | `/api/admin/v1/knowledge-bases`（控制台）· `/api/open/v1/knowledge-bases`（集成） |
| Wiki | `/api/admin/v1/knowledgebase/{kbId}/wiki` · `/api/open/v1/knowledgebase/{kbId}/wiki` |
| 会话与消息 | `/api/admin/v1/sessions`（控制台）· `/api/open/v1/sessions`（MCP 会话工具） |
| Agent 与技能 | `/api/admin/v1/agents`（技能/收藏/审批仅 admin） |
| 模型管理 | `/api/admin/v1/models` · `/api/open/v1/models` |
| MCP 服务 | `/api/admin/v1/mcp-services` · `/api/open/v1/mcp-services` |
| 向量库配置 | `/api/admin/v1/vector-stores` · `/api/open/v1/vector-stores` |
| 网页搜索提供商 | `/api/admin/v1/web-search-providers` · `/api/open/v1/web-search-providers` |
| 存储后端 | `/api/admin/v1/storage-backends` · `/api/open/v1/storage-backends` |
| 系统设置与运维 | `/api/admin/v1/system` |
| 访客/挂件 | `/api/v1/embed/**` · `/api/v1/embed-frame-policy/{channelId}` |
| 运维探针与指标 | `/actuator/health` · `/actuator/info` · `/actuator/metrics`（三个端点都走认证链：匿名 401，登录态 200；`/health` 才是匿名探针） |
| 文件代理 / 预签名 | `/api/v1/files/presigned` · `/r/{token}` |

## 目录结构

```
.
├── backend/             # 五个 Maven 模块的父目录
│   ├── framework/       # :framework  技术底座 + 通用面 + 跨域词汇
│   ├── model-runtime/   # :model-runtime  模型运行时
│   ├── retrieval-engine/ # :retrieval-engine  检索引擎
│   ├── agent-engine/    # :agent-engine  Agent 引擎
│   └── app/             # :app  组合根 + 17 个业务域
├── frontend/            # Vue 3 + Vite：apps/{console,widget} + packages/*
├── docreader/           # 文档解析 gRPC proto
├── mcp-server/          # MCP 参考服务（独立交付物，不参与 Java 构建）
├── migrations/          # Flyway 迁移脚本
├── scripts/             # 工程脚本（起停、契约校验、架构守卫）
├── deploy/              # 生产部署物料（编排、镜像定义、构建脚本、内置模型样例）
├── docs/                # 文档：索引 README、详细技术文档（30 章）、architecture/ 专题与机器索引、internal/ 维护者记录
├── pom.xml              # 根 pom：版本唯一来源 + Boot BOM + 公共插件配置
├── docker-compose.yml   # 本地基础设施
└── Dockerfile           # 服务镜像
```

## 开发与测试

Agent/自动化请先读 [`AGENTS.md`](AGENTS.md)；日常与全量的命令口径如下。

```bash
# 日常快检（约 4 分钟；跳过 @SpringBootTest 与 @Tag("slow")，含 64 守卫）
bash scripts/dev/fast-check.sh

# 后端全量闸门（PR/发布前；全部 app 测试 + 64 守卫 + javadoc）
mvn -B clean verify

# 定向测试（迭代用；单模块构建前需先 `mvn -B -DskipTests install`，否则跨模块夹具解析不到）
mvn -B -pl app test -Dtest='com.ragagent.session.*'

# 仅跑架构守卫（包循环、契约纯度、模块依赖矩阵、命名口径……只许减不许增的棘轮）
bash scripts/run-guards.sh

# 前端：类型检查 + 单测
cd frontend && pnpm run type-check && pnpm test
```

**质量保障**

- **契约金片**：1,366 份逐字节钉死的 JSON 响应样本，另有 5 份下载/导出类样本（`.body` + `.headers` 成对）—— 改动响应形状必须显式重录，杜绝"接口悄悄变了"
- **架构规则**：模块依赖矩阵、契约层纯度、禁止裸读环境变量、禁止双装配与分层倒挂等，均由 ArchUnit + 脚本守卫在 CI 强制
- **测试**：5,500+ 条用例；Redis / 外部驱动等环境相关用例可跳过，但跳过项需登记理由（覆盖的消失是累积性的）
- **集成测试**：Milvus / Elasticsearch 驱动的 `*IT` 用 Testcontainers 自起真实容器，**本地按需执行**（`-Pit`），不进 CI 常态
- **CI**：四个 job —— 后端（真实 PostgreSQL + Redis + 全量测试 + 64 守卫）· 镜像构建与迁移自检 · 前端 · PG 租户隔离 IT

**参与贡献**

1. 从 `main` 切出特性分支，保持提交粒度可回滚；
2. 提交前本地跑通 `bash scripts/dev/fast-check.sh`；PR/发布前跑 `mvn -B clean verify`（与 CI 同口径）与前端 `pnpm run type-check && pnpm test`；
3. 涉及 HTTP 契约的改动，请同步前端类型并重录契约金片；
4. 新增依赖请登记到根 `pom.xml` 的 `<properties>` + `<dependencyManagement>`（版本唯一来源），不要写在模块 pom 里。

## 许可与致谢

本项目以 [MIT License](LICENSE) 发布。

致谢：[Tencent/WeKnora](https://github.com/Tencent/WeKnora) —— 本项目大量参考、复用了该项目。
