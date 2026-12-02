# 第一批重构实施与验收方案

> **历史快照**：本文记录当时的设计/执行计划，其中的路径、数字与状态不保证与当前代码一致；当前事实以 README、`docs/architecture/` 与代码为准。

> 主题：架构判据修正、Tenant 与 KnowledgeTag 垂直样板、真实 PostgreSQL 租户隔离测试  
> 日期：2026-11-29  
> 用途：交给执行 Agent 按工作包实施，而不是继续停留在蓝图分析。  
> 工作区：`/Users/billy/ragagent`

## 1. 任务目标

本批不追求完成整张架构蓝图，只交付以下三项可复用成果：

1. **可信的架构判据**：架构测试与真实顶层域、真实依赖方向一致，不再依赖失真的域清单和错误例外。
2. **两个垂直重构样板**：
   - Tenant：CRUD、读取、列表、搜索的类型化与依赖注入样板。
   - KnowledgeTag：Mapper／Repository、结果映射和命名值对象的数据访问样板。
3. **真实 PostgreSQL 隔离证据**：通过 Testcontainers、完整迁移和实际数据源链路验证 RLS、Guard、事务及连接复用，而不是继续只依赖 H2。

执行顺序固定为：

```text
WP0 → WP1 → WP2 → WP3 → WP4 → WP5
```

WP3 和 WP4 即使具备并行条件，也建议按顺序执行，以便先复用 Tenant 样板经验，再处理风险更高的 KnowledgeTag 数据链路。

## 2. 执行契约

执行 Agent 必须遵守以下约束：

- 本文件是实施计划；接受执行任务后应实际修改代码和测试，但不得超出本批范围。
- 所有改动限制在工作区内；不得自行提交或推送 Git，除非发起者另行要求。
- 开始实施前检查工作区，保留已有改动，不得 reset、覆盖或格式化无关文件。
- 每个 WP 形成独立、可审查的差异；不做全仓格式化，不顺手修复无关问题。
- 先补表征测试，再做结构修改；不得通过重写 Golden Contract、删除断言或放宽架构规则消除失败。
- 对外 API 路径、HTTP 状态码、错误码和 JSON 契约保持不变，除非本文明确允许 OpenAPI Schema 出现经审查的有意变化。
- 保持 tenant-line 默认 `off`、Guard `enforce`；不得删除手写租户条件、租户参数、Guard 或 RLS。
- 发现真实跨租户数据泄漏时，立即停止受影响样板的结构重构，将正确性问题单独标识、单独做最小修复并验证；不得把行为修复隐藏在重构差异中。
- 无 Docker、迁移失败或测试被跳过时，必须报告“未验证”或“阻塞”，不能宣称 PostgreSQL 隔离测试通过。
- 全量测试未运行或存在失败时，不得宣称本批全部完成。

## 3. 已核对的现状与文件地图

以下结论来自源码静态核查，不等同于全量测试已经通过。

### 3.1 当前基线事实

- Maven 模块已有 `framework`、`model-runtime`、`retrieval-engine`、`agent-engine`、`app`，本批不重做模块拆分。
- 根项目当前使用 Spring Boot `3.3.13`，本批不升级蓝图中的其他版本。
- 全仓仍有大量 `ResponseEntity` 和 Go 兼容工具语义，本批只处理目标切片，不设全仓清零目标。
- `PackageRestructureBoundaryTest` 仍有 299 个注解 SQL 方法的固定基线；本批只要求只减不增，不机械迁移全部 SQL。
- 真实顶层域包含 `channel`、`customer`，架构测试中的域清单需要同步；仍存在 `session -> agentmanagement.service` 例外和 Agent 协作者回引基线。
- `MybatisPlusConfig` 中 tenant-line 默认是 `off`，仅配置为 `auto` 才添加 `TenantLineInterceptor`；`TenantFilterGuard` 和软删 Guard 默认 `enforce`。
- `TenantAwareDataSource` 已负责连接借出时的租户设置、事务内 local 设置、归还清理以及清理失败时 abort 物理连接。
- `migrations/versioned/V12__tenant_rls_roles_and_policies.sql` 已对 57 张表启用并强制 RLS，且区分普通租户表、共享目录表、主体表和 system-only 表。
- 当前未找到 Testcontainers PostgreSQL／RLS 测试，现有相关测试主要依赖 H2。
- `TenantCatalogContractTest` 已有 SpringBootTest＋H2＋Golden Contract 覆盖，不能把它描述为“没有测试”。
- `KnowledgeTagRepository` 当前用 `long[]` 返回知识／Chunk 引用数，调用方依赖 `[0]`、`[1]` 解读。
- `KnowledgeTagMapper` 中部分名称和参数声称带 tenant，但 SQL 未使用该参数；在修改前必须先用真实 PostgreSQL＋Guard 表征行为。
- 原执行计划中的勾选不能作为完成证据；最终状态必须由本次代码和测试结果重新确认。

### 3.2 原始资料

- 架构蓝图：`docs/blueprint/architecture-blueprint.md`
- 原执行计划目录：`docs/blueprint/plans/`
- RLS 迁移：`migrations/versioned/V12__tenant_rls_roles_and_policies.sql`

### 3.3 本批重点文件

| 关注点 | 文件 |
|---|---|
| Tenant 入口 | `backend/app/src/main/java/com/ragagent/auth/controller/TenantCatalogController.java` |
| Tenant 创建协作者 | `backend/app/src/main/java/com/ragagent/auth/controller/TenantCreationService.java` |
| Tenant 管理协作者 | `backend/app/src/main/java/com/ragagent/auth/controller/TenantManagementService.java` |
| Tenant 配置协作者 | `backend/app/src/main/java/com/ragagent/auth/controller/TenantConfigurationService.java` |
| Tenant 既有领域服务 | `backend/app/src/main/java/com/ragagent/auth/service/TenantService.java` |
| Tenant 合同测试 | `backend/app/src/test/java/com/ragagent/auth/controller/TenantCatalogContractTest.java` |
| KnowledgeTag 服务 | `backend/app/src/main/java/com/ragagent/knowledge/service/management/KnowledgeTagService.java` |
| KnowledgeTag Mapper | `backend/app/src/main/java/com/ragagent/knowledge/mapper/KnowledgeTagMapper.java` |
| KnowledgeTag Repository | `backend/app/src/main/java/com/ragagent/knowledge/repository/KnowledgeTagRepository.java` |
| KnowledgeTag 关系测试 | `backend/app/src/test/java/com/ragagent/knowledge/repository/KnowledgeTagRelationTenantTest.java` |
| MyBatis-Plus 配置 | `backend/app/src/main/java/com/ragagent/config/MybatisPlusConfig.java` |
| 数据源租户上下文 | `backend/framework/src/main/java/com/ragagent/framework/persistence/TenantAwareDataSource.java` |
| 租户 SQL Guard | `backend/framework/src/main/java/com/ragagent/framework/persistence/TenantFilterGuard.java` |
| 架构规则 | `backend/app/src/test/java/com/ragagent/arch/ArchitectureRulesTest.java` |
| 包重构边界 | `backend/app/src/test/java/com/ragagent/arch/PackageRestructureBoundaryTest.java` |
| 错误码资源测试 | `backend/app/src/test/java/com/ragagent/config/DomainCodeMessagesTest.java` |
| OpenAPI 快照 | `backend/app/src/test/java/com/ragagent/openapi/OpenApiExportTest.java` |

当前未找到既有 `KnowledgeTagMapper.xml`。如本切片确有动态 SQL、多表投影或复杂结果映射，可按现有 MyBatis 配置新增对应 XML；不得为了形式完整而机械新增空 XML 或迁移简单 CRUD。

## 4. 全批不变量与明确排除项

### 4.1 必须保持不变

- 现有 `/api/v1` 路径及本批涉及端点的 URL。
- 创建、读取、更新、删除的状态码；其中本批 Tenant 创建保持 201，删除保持 204。
- 错误码、错误响应形状、字段名、空值和空集合表现、列表顺序及其他已被合同测试约束的序列化行为。
- tenant-line 默认 `off`、Guard `enforce`。
- 现有手写租户条件、租户参数、RLS 和连接上下文清理机制。
- KnowledgeTag 删除链中的文档／Chunk 清理、异步任务、向量索引删除的步骤、顺序、事务和异步边界。

### 4.2 本批明确不做

- 不升级 Spring Boot，不切换 API 前缀，不迁移 Snowflake ID。
- 不全局开启 tenant-line，不删除 Guard，不删除 Python 守卫。
- 不引入 Modulith、MapStruct、JobRunr、Sa-Token、Redisson、Nimbus 或 MCP SDK。
- 不重构 Tenant 创建补偿、存储配置唯一性、动态 KV 强类型化或旧数据迁移业务。
- 不重构 KnowledgeTag 删除、异步或向量清理流程。
- 不做前端 npm workspaces、共享 API Client 或包管理迁移。
- 不将 299 个注解 SQL 方法清零作为验收指标。

---

## WP0：基线与决策锁定

### 目标

建立可复现的代码、行为和测试基线，确保后续差异可归属、可回滚、可审查。

### 前置条件

无。这是第一个执行工作包。

### 执行清单

- [x] 记录当前分支、工作区状态和完整差异。分析时分支为 `v0.11.7`，执行时以实际状态为准。
- [x] 单独检查 `TenantManagementService.java`：分析时已存在用户改动，仅删除未使用的 `loadFailedCode` 方法。必须保留这项删除，不恢复旧方法。
- [x] 运行并记录现有目标测试，不先修改实现或快照。
- [x] 保存现有 Golden Contract 和 OpenAPI 输出作为比较基准。
- [x] 建立 Tenant 行为矩阵：读取、创建、更新、删除、列表、搜索、未知 ID、校验失败、空值、空字符串、Unicode 空白。
- [x] 建立 KnowledgeTag 行为矩阵：按 ID／序号读取、软删过滤、关系行属主、单个／批量引用统计、跨租户输入。
- [x] 在任务记录中写明本批排除项，避免执行中范围扩张。

### 基线命令

```bash
git status --short
git diff -- backend/app/src/main/java/com/ragagent/auth/controller/TenantManagementService.java

mvn -pl backend/app -am test \
  -Dtest=ArchitectureRulesTest,PackageRestructureBoundaryTest,TenantCatalogContractTest,KnowledgeTagRelationTenantTest,DomainCodeMessagesTest,OpenApiExportTest \
  -Dsurefire.failIfNoSpecifiedTests=false
```

### 验收条件

- 基线命令、实际结果和未运行项均有记录。
- 已存在的失败与本次新增失败可以区分。
- 用户已有改动得到保留。
- 行为矩阵足以比较重构前后响应和错误语义。
- WP0 不修改生产实现，不更新快照。

---

## WP1：修正架构判据

### 目标

让架构测试约束真实代码，而不是维护一份已经失真的包结构快照。

### 前置条件

WP0 基线已经记录；如基线失败，已区分既有失败与本次工作。

### 执行清单

- [x] 盘点 `ArchitectureRulesTest`、`PackageRestructureBoundaryTest` 及其他测试中的所有硬编码顶层域清单。
- [x] 将真实存在的 `channel`、`customer` 等域纳入批准清单，删除已经失效的域或路径。
- [x] 增加“实际顶层包集合 ↔ 批准域清单”的自动对账；新增域未登记、登记域消失和拼写不一致均应失败。
- [x] 批准清单必须是人工维护的约束，不能直接从当前包结构生成期望值。
- [x] 处理并移除 `session -> agentmanagement.service` 错误例外。
- [x] 检查 `AgentConfigJson` 等类型的实际使用方式；仅将确属公开 API 数据形状的类型移到合适公开 API 包。
- [x] 对现有 9 条 Agent 协作者回引逐条分类：公开签名类型、引擎内部依赖、真实架构债务。
- [x] 能在本批通过公开类型归属修正的回引直接消除；剩余项按具体依赖边记录并设置只减不增限制。
- [x] 保持 299 个注解 SQL 方法基线只减不增，不为了降低数字做无关迁移。
- [x] 建立 Java 架构规则与 `scripts/check-*.py` 的覆盖对照；未证明等价前保留 Python 守卫。

### 测试与验收

```bash
mvn -pl backend/app -am test \
  -Dtest=ArchitectureRulesTest,PackageRestructureBoundaryTest \
  -Dsurefire.failIfNoSpecifiedTests=false
```

完成条件：

- 域清单与真实包结构一致，并能发现未登记新增域和失效旧域。
- `session -> agentmanagement.service` 例外已移除。
- 剩余 Agent 回引按具体边列出，数量只减不增。
- 新旧守卫结果一致或新规则更严格。
- 不引入 Modulith，不做无关包移动，不改变业务行为。

---

## WP2：真实 PostgreSQL 隔离测试基座

### 目标

在与部署一致的 PostgreSQL 和扩展环境中，使用完整迁移、真实角色及真实数据源链路验证租户隔离。

### 前置条件

WP0、WP1 已完成。禁止以 H2 测试结果替代本工作包。

### 执行清单

#### A. 环境和镜像

- [x] 检查部署、Docker 和 CI 配置，确认 PostgreSQL 主版本以及 PGroonga、pgvector 扩展来源。
- [x] 优先复用与部署一致的镜像；没有可直接使用的镜像时，新增专用测试镜像构建。
- [x] 不得未经验证直接使用普通 `postgres` 镜像并宣称等价。
- [x] 在任务记录中写明最终使用的镜像、版本和扩展。

#### B. 数据库初始化

- [x] 使用 Testcontainers 启动真实 PostgreSQL。
- [x] 执行 `migrations/versioned` 下当前全部迁移；当前为 V1–V12，后续新增迁移必须自动纳入。
- [x] 禁止使用 `TestSchema`、H2、手写建表或 ORM 自动建表替代迁移。
- [x] 使用迁移拥有者角色执行迁移，使用应用运行角色执行普通隔离测试，单独验证工具角色能力。
- [x] 测试数据按套件隔离，不依赖执行顺序，不通过清理共享目录或系统表制造环境污染。

#### C. 真实运行链路

- [x] 测试通过现有 `TenantAwareDataSource`、事务和连接池路径执行。
- [x] 验证连接借出时设置租户上下文、事务内使用 local 设置、归还时清理。
- [x] 覆盖连接按“租户 A → 租户 B → 无上下文”复用，确认无上下文残留。
- [x] 覆盖事务提交和回滚后的上下文清理。
- [x] 主测试组合保持 tenant-line `off`、Guard `enforce`；不得改成 `auto` 后声称验证了现有默认链路。

#### D. 表和策略覆盖

- [x] 普通租户表：`knowledge_tags`、`knowledge_tag_relations`。
- [x] 引用统计相关表：`knowledges`、`chunks`。
- [x] 主体表：`tenants`，按 V12 的专门策略验证，不套用普通租户表预期。
- [x] 共享目录表和 system-only 表各选择代表性场景，确认其特权行为没有被错误统一。

#### E. 必测场景

- [x] 同租户正常读取和写入。
- [x] 跨租户 `SELECT` 不可见。
- [x] 跨租户 `UPDATE`、`DELETE` 无效果或被拒绝。
- [x] 跨租户 `INSERT` 和关系行属主不匹配被拒绝。
- [x] 缺少租户上下文时不会暴露租户数据；读取表现为空还是异常，应按实际策略固定预期。
- [x] 引用统计不混入其他租户的知识和 Chunk。
- [x] 系统管理和迁移等特权路径只执行其被允许的操作。

### 失败与停止条件

- 验收环境无 Docker：任务失败或阻塞，不得静默跳过。
- 任一迁移失败：停止后续隔离结论，先报告具体迁移和环境差异。
- 发现跨租户数据泄漏：单独记录为正确性缺陷；不得通过删除断言、放宽策略或只依赖 Guard 掩盖。
- 不使用 `Assumptions` 等方式把缺少 Docker 转成“测试通过但跳过”。

### 验收条件

- 完整迁移在真实 PostgreSQL 上成功。
- 所有上述隔离场景实际运行并通过，报告无隐藏跳过。
- 报告包含镜像、迁移版本、角色、tenant-line／Guard 配置和实际执行命令。
- PostgreSQL 测试接入现有 Failsafe／CI 的方式已根据真实构建配置确定；不得臆造测试命令。

---

## WP3：Tenant 垂直样板

### 目标

以 Tenant CRUD／读取／列表／搜索为样板，完成明确响应类型、HTTP 语义整理和协作者容器注入，同时保持外部行为不变。

### 前置条件

WP0–WP2 完成；现有 Tenant 合同测试和新增 PostgreSQL 基座可用。

### 执行清单

#### A. 先补表征测试

- [x] 保留 `TenantCatalogContractTest` 已有的创建、校验、KV、`search/all` 覆盖。
- [x] 补齐读取、更新、删除、未知 ID 和异常路径。
- [x] 固定空值、空集合、Unicode 空白、列表顺序、状态码、错误码和响应字段。
- [x] Golden Contract 作为重构前后比较基准，不因实现变化自动重写。

#### B. 拆开动态 KV 路由

- [x] 将 `/tenants/kv/{key}` 路由从 `TenantCatalogController` 拆到独立 KV Controller。
- [x] 保持 URL、动态 key、参数、配置语义和响应不变。
- [x] 只对路由和装配做必要调整，不在本批强类型化整个动态 KV 系统。

#### C. 整理三个协作者的装配

- [x] 将 `TenantCreationService`、`TenantManagementService`、`TenantConfigurationService` 从 `auth.controller` 移到合适的 service 包。
- [x] 改为 Spring 容器管理和构造器注入。
- [x] 清除 Controller 中手工 `new` 协作者的方式。
- [x] 移动前确认不存在依赖“每次创建新实例”的请求状态；如存在，先单独报告，不盲目改成单例。
- [x] 不新建统一 Facade，各调用方只注入实际需要的协作者。
- [x] 保留 `TenantManagementService` 中用户原有的 `loadFailedCode` 删除。

#### D. 类型化管理 CRUD

- [x] 按现有 JSON 契约引入明确的请求、响应和列表类型，不重新设计字段。
- [x] 本切片的 CRUD／读取／列表／搜索不再返回原始 `Map` 或通用 `ResponseEntity`。
- [x] 创建保持 201。
- [x] 删除由 Service 返回 `void`，Controller 保持 204。
- [x] 读取、更新、列表和搜索保持现有成功状态码。
- [x] 校验失败继续使用现有错误码和错误响应形状。
- [x] 对 `trimGo`、`orGoZero` 等兼容语义先测试再替换为含义明确的 Java 实现；不得假设 `String.trim()` 与 Go 的 Unicode 空白处理天然等价。
- [x] 只在目标切片移除 Go 兼容工具语义，不做全仓替换。

#### E. 架构和 OpenAPI

- [x] 增加或调整架构约束，防止 Controller 包重新承载这些 Service 实现或手工装配。
- [x] 比较 OpenAPI 快照；明确响应类型带来的 Schema 改进可以接受，但每项差异必须人工审查。
- [x] 路径、状态码和实际 JSON 不得发生未审查变化。

### 验收条件

- Tenant CRUD／读取／列表／搜索全部使用明确类型。
- 目标切片无原始 `Map`、通用 `ResponseEntity` 和 Go 兼容工具语义。
- 三个协作者由容器管理，Controller 不再手工创建。
- KV 路由及行为不变。
- Golden Contract 通过，OpenAPI 差异已审查。
- 相关 PostgreSQL 测试通过。
- 创建补偿、API Key、配额 TOCTOU、存储后端、`TenantService` 存储配置和旧数据迁移业务语义均未改变。

---

## WP4：KnowledgeTag 数据访问样板

### 目标

整理 KnowledgeTag 的 Mapper／Repository 边界和返回类型，并用真实 PostgreSQL＋Guard 证明租户、软删和关系属主行为。

### 前置条件

WP0–WP3 完成。真实 PostgreSQL 隔离基座必须可用。

### 执行清单

#### A. 先表征可疑租户方法

- [x] 针对 `selectByTenantAndIds`、`selectByTenantAndSeqId` 准备租户 A／B 数据。
- [x] 覆盖有租户上下文、无租户上下文、跨租户 ID、批量混合 ID 和软删数据。
- [x] 确认当前行为分别由 Guard、RLS、SQL 条件中的哪一层决定。
- [x] 在结论明确前，不删除 tenant 参数，不修改租户 SQL，不通过重命名掩盖问题。

#### B. 风险停止条件

- 如果 Guard 当前会拦截：记录其保护作用，保留参数和 Guard。
- 如果主要依赖 RLS：仍不得据此削弱应用层防护。
- 如果存在真实跨租户读取：暂停结构重构，先建立失败测试并做独立、最小的正确性修复；修复验证前不继续样板重构。
- 正确性修复必须在最终报告中单独列出，不能描述为“纯重构”。

#### C. 按聚合整理持久化边界

- [x] 以 KnowledgeTag 聚合组织 Mapper、可选 XML 和 Repository。
- [x] Service 只依赖 Repository 的明确业务接口，不理解 SQL 投影或数组位置。
- [x] 动态 SQL、多表投影和复杂结果映射优先使用 XML；简单 CRUD 可继续保留 MyBatis-Plus。
- [x] 不将本切片选择推广为全仓注解 SQL 迁移指标。
- [x] 对无歧义的方法统一业务命名；涉及可疑 tenant 参数的方法，必须先完成 A／B 的行为判断。

#### D. 用命名值对象替代数组

- [x] 引入 `KnowledgeTagReferenceCount(knowledgeCount, chunkCount)` 或等价的明确值对象。
- [x] 单个查询返回该值对象。
- [x] 批量查询返回 `Map<String, KnowledgeTagReferenceCount>`。
- [x] 更新所有直接调用方，消除 `[0]`、`[1]` 解读。
- [x] 直接调用方只做签名适配，不改变删除或其他业务流程。

#### E. 固定软删、关系属主和数据库分支

- [x] 保持现有软删过滤条件并补明确断言。
- [x] 保持关系行从父级复制 `tenant_id` 的写入方式。
- [x] 将 `KnowledgeTagRelationTenantTest` 的关系属主覆盖补足到真实 PostgreSQL，而不是只保留 H2 断言。
- [x] 检查 `KnowledgeTagRepository` 的 PostgreSQL／H2 分支。
- [x] 只有该 Repository 相关测试全部迁到真实 PostgreSQL、且不再存在有效 H2 使用场景后，才考虑删除 H2 分支；否则保留并记录原因。

### 必测数据场景

- 零引用。
- 只有知识引用。
- 只有 Chunk 引用。
- 同时存在知识和 Chunk 引用。
- 批量查询中存在无引用 ID、部分缺失 ID 和跨租户 ID。
- 软删数据不被错误计入。
- 关系行不能写入错误租户属主。

### 验收条件

- 不再有调用方通过数组下标解释引用统计。
- 单个和批量引用统计均使用明确类型。
- 软删、关系属主、跨租户读取和写入有真实 PostgreSQL 覆盖。
- 外部 API 契约不变。
- 文档／Chunk 删除、异步任务、向量索引清理的步骤、顺序、事务和异步边界不变。
- tenant 参数和现有 Guard 保留；自动租户条件留待后续专项。

---

## WP5：总验收与真实进度回写

### 目标

用实际执行结果证明本批完成，并明确剩余事项，不把局部样板成果夸大成整份蓝图完成。

### 验收清单

- [x] 运行目标架构测试和包边界测试。
- [x] 运行 Tenant Golden Contract、KnowledgeTag 回归、错误码资源测试。
- [x] 运行并审查 OpenAPI 快照差异。
- [x] 运行真实 PostgreSQL 迁移、RLS、Guard、事务和连接复用测试。
- [x] 对照 Java 架构规则与既有 Python 守卫，确认没有覆盖空洞。
- [x] 运行全量 Maven 构建与测试。
- [x] 检查最终差异只包含本批范围，没有全仓格式化或无关文件改动。
- [x] 确认用户原有 `TenantManagementService` 改动仍被保留。

### 目标回归命令

```bash
mvn -pl backend/app -am test \
  -Dtest=ArchitectureRulesTest,PackageRestructureBoundaryTest,TenantCatalogContractTest,KnowledgeTagRelationTenantTest,DomainCodeMessagesTest,OpenApiExportTest \
  -Dsurefire.failIfNoSpecifiedTests=false

mvn clean verify
```

PostgreSQL 集成测试必须另外使用 WP2 中根据实际 Failsafe／CI 配置确定的命令执行并记录。若全量构建没有覆盖现有 E2E 或检索回归，应单独运行或明确标记未运行，不能用 `mvn clean verify` 代替所有验收。

### 文档回写

- [x] 按真实执行结果更新执行计划状态，不沿用未经验证的旧勾选。
- [x] 记录有意偏差：未升级 Boot、未引入 Modulith、未迁全部 SQL、未开启 tenant-line、未删除 Guard 等。
- [x] 记录剩余债务：其他 Controller 的 `ResponseEntity`、其余 Agent 回引、注解 SQL、Go 兼容工具语义等。
- [x] 区分“本批完成”“源码已存在但未验证”“后续未做”“环境阻塞”。
- [x] 不宣称整张架构蓝图完成。

## 5. 执行 Agent 最终回报格式

执行完成后，按以下结构回报，不只提供“已完成”结论：

```text
1. 总体状态
   - 完成 / 部分完成 / 阻塞
   - 当前分支和工作区状态

2. 工作包结果
   - WP0：结果、基线命令、既有失败
   - WP1：规则变化、剩余依赖边、守卫对照
   - WP2：镜像、迁移、角色、配置、实际测试命令和结果
   - WP3：Tenant 类型化与注入结果、合同和 OpenAPI 差异
   - WP4：KnowledgeTag 表征结论、值对象改造、隔离测试结果
   - WP5：全量验收结果

3. 正确性问题
   - 是否发现跨租户泄漏或其他行为缺陷
   - 如有，列出独立修复和回归测试

4. 文件变更
   - 按生产代码、测试、构建／测试基础设施、文档分类

5. 未运行与剩余风险
   - 未运行的测试及原因
   - Docker／扩展／CI 限制
   - 明确留待后续的事项

6. 用户已有改动保护
   - 确认 TenantManagementService 的既有删除仍保留
```

## 6. 本批完成定义

只有同时满足以下条件，才能把本批标记为完成：

1. 架构测试与真实域结构一致，错误例外已移除，剩余回引只减不增。
2. 真实 PostgreSQL 使用完整迁移和实际运行链路通过隔离测试，无 Docker 隐藏跳过。
3. Tenant 目标切片完成类型化和容器注入，外部合同不变。
4. KnowledgeTag 不再暴露位置化 `long[]` 引用统计，租户、软删和关系属主行为有真实 PostgreSQL 证据。
5. 全量验收命令实际执行；不存在未披露失败、快照重写或范围外改动。
6. 剩余工作和偏差已明确记录，没有将本批成果宣称为整份蓝图完成。

---

## 7. 执行结果回写（2026-11-29，执行 Agent 实测）

> 本节由执行 Agent 按真实执行结果填写，取代上文一切未经验证的分析性表述。
> 基线分支 `v0.11.7`（f5c585f97），执行分支 `v0.11.8`，未提交、未推送。

### 7.1 WP0 基线

- 目标测试基线 **39/0 全绿**（Arch 22 + Boundary 2 + TenantContract 11 + TagRelation 1 + DomainCode 1 + OpenAPI 2）。
- OpenAPI 快照基线留存于临时目录用于差异审查；`loadFailedCode` 删除已在基线提交 1cc2cdd81 内，全程无残留。
- 行为矩阵以表征测试落地（WP3.A），不依赖口头记录。

### 7.2 WP1 架构判据（完成）

| 修复项 | 证据 |
|---|---|
| `SourceRoots` 仍是 Gradle 模块清单（domains/boot/platform），四条规则自 Maven 迁移起**静默空扫** | 换锚 5 个真实 Maven 模块；恢复扫描后 A5 立即抓到 `TencentVectorDbRetrieveRepository.java` 含裸 NUL 字节的真实违例（已改为 `\0` 转义，编译产物字节一致） |
| 域清单失真：19 域含 9 个不存在（wiki/im/system/embedchannel/tenant/settings/approval/evaluation/skill），漏 channel/customer | 换锚 17 实域；`PackageRestructureBoundaryTest` 新增 R-3 双向对账测试（未登记即红/消失即红/两份清单不同源即红），与 `ArchitectureRulesTest` 的适配包名单锁死同源 |
| `session -> agentmanagement.service` 跨域例外 | 唯一边是 4 个 session 类 import `AgentConfigJson`（jsonb 契约语义属公开 API 面）；移入 `agentmanagement.api` 后 R-1 基线**清零**（纯移动+改包名，无行为变化） |
| A18a 的 9 条引擎回引 | 逐条分类：全部为引擎内部依赖（同模块同包、包私有构造由引擎装配，读运行态字段/窄方法），无法靠公开类型归属消除；基线维持只减不增并记录分类 |

### 7.3 WP2 真实 PostgreSQL 隔离基座（完成）

- **镜像**：`paradedb/paradedb:v0.22.2-pg17`（docker-compose.yml 部署同款；V1 需 pg_search 扩展，普通 postgres 镜像不等价）。Docker 环境：OrbStack（本机 `~/.testcontainers.properties` 曾被失效的 Docker Desktop socket 劫持，已移除该行）。
- **迁移**：Testcontainers + Flyway `filesystem:migrations/versioned`（V1–V12 全部，V6/V7 不存在——分析文档"V1–V12"表述不精确）。管理员账号跑迁移（对应生产 DB_OWNER_USER），V12 三个 NOLOGIN 角色按部署语义启用 LOGIN。
- **链路**：应用上下文经 `TenantDataSourceWiring`（Hikari + `TenantAwareDataSource`，启动即断言 ragagent_app NOSUPERUSER/NOBYPASSRLS/非表属主）；单连接池坐实 A→B→无上下文复用无残留；事务提交/回滚后上下文均清理。
- **配置矩阵**：off+enforce（16 用例）+ auto（3 用例）共 **19 用例全绿**，命令：`RAGAGENT_PG_IT=true mvn -pl backend/app -Dit.test=... failsafe:integration-test failsafe:verify`；CI 已接 `pg-tenant-isolation-it` job（-Pit + RAGAGENT_PG_IT，Testcontainers 自起容器）。
- **正确性发现（非泄漏，是表征实证）**：`selectByTenantAndIds`/`selectByTenantAndSeqId`/`selectByTenantKbAndName`/`listByKB` 的 tenantId 形参**未进 SQL**——off+enforce 下被 TenantFilterGuard 拒绝；产线靠 tenant-line auto（application.yml 出厂缺省）改写注入兜住。**无真实跨租户数据泄漏**（RLS 权威兜底全部实证）。
- **修正分析文档两处失实**：①"`tenant-line` 默认 off"——实际 application.yml 缺省 `auto`（Java @Value 兜底才是 off），两档组合均已测试；②五表（embeddings/messages/knowledge_tag_relations/knowledge_processing_spans/resource_access_grants）不在 Guard 注册表是分类清单 `probeRegistry=false` 的**刻意决定**（范围由父行传递+RLS 兜底），非漏洞——曾短暂补登后被分类守卫纠正，回退并改写 `TenantFilterGuard` 注释。

### 7.4 WP3 Tenant 垂直样板（完成）

- **表征先行**：`tenantCrudCharacterization` 12/12 绿，钉住：单列表形状、秘密字段角色门控（viewer null/admin 有值）、PathTenantMatch 中间件拒绝形态（非数字 400/外租户 403/租户行删除后上下文解析 401 invalid workspace——Service 层 500 不可达）、PUT Unicode trim（含全角空白 400）、204 空体语义（MockMvc 幻影体差异已注释）。
- **结构改造**：三协作者 + `TenantRequestValidator` 迁 `auth.service` 并 `@Service` 容器化构造器注入；`trimGo` 改名 `stripToEmpty`（String.strip，语义一致）；KV 路由拆独立 `TenantKVController`（URL/信封/权限规则不变）；新增 `TenantListResponse`/`TenantSearchResponse` 类型，CRUD/列表/搜索不再返回裸 `Map`/`ResponseEntity`。
- **新增架构规则**：A21a（controller 包不承载 Spring Service Bean，基线=filter/WsAuthService 一条）+ A21b（controller 不得手工 new service 包类，零容忍）。
- **合同与 OpenAPI**：Tenant Golden Contract 12/12 绿；OpenAPI 快照差异审查通过——仅 `/api/v1/tenants`（列表）与 `/api/v1/tenants/search` 的 200 响应 schema 从 free-form object 变 `$ref`（类型化目标本身），路径/方法/状态码/请求体零变化；快照已重录同提交。
- **守卫台账**：contract-types 基线 KV 条目迁至新控制器、listTenants/searchTenants 条目收紧删除；方法长度/参数数量基线随搬迁同步；README 控制器数 60→61。

### 7.5 WP4 KnowledgeTag 数据访问样板（完成）

- **值对象**：新增 `KnowledgeTagReferenceCount(knowledgeCount, chunkCount)`（含 ZERO/hasAnyReference），`countReferences`/`batchCountReferences` 返回值对象，两个调用点（分页统计 `KnowledgeTagWithStats.from`、删除保护 `deleteTag`）消除 `[0]`/`[1]` 解读。无 XML 新增（现有注解 SQL 均为简单 CRUD/聚合，动态 SQL 场景不成立）。
- **表征结论（A/B 停止条件）**：可疑 tenant 方法=tenantId 形参未进 SQL（见 7.3），无跨租户泄漏，**未做正确性修复**（不存在需要修复的缺陷）；tenant 参数全部保留。
- **PostgreSQL 覆盖补齐**：新增软删过滤 IT 用例（软删知识的关系不计入 knowledge-ref 计数、软删 chunk 不计入 chunk-ref 计数）；关系属主（父级复制 tenant_id、伪属主拒绝）在主 IT 已覆盖。IT 合计 19 用例。
- **H2 分支**：保留，原因已写入 `KnowledgeTagRepository` 注释（契约测试 w5a-tag 金片跑 H2、库内无 PG 序列）。

### 7.6 WP5 全量验收

- 目标测试套件：**Arch 22 + Boundary 3（新增 R-3）+ TenantContract 12 + TagRelation 1 + DomainCode 1 + OpenAPI 2 = 41/0 全绿**。
- 全量 `mvn clean verify`：4449/0/0（各模块合计，含 56 守卫与 javadoc -Werror）；修复 javadoc 跨包引用 3 处（协作者搬迁遗留 `{@link TenantCatalogController}`）。
- 真实 PostgreSQL IT：19/0/0（Testcontainers 实跑，无隐藏跳过）。
- 差异审查：39 修改 + 6 新增文件全部映射到 WP1–WP4；无全仓格式化、无前端改动、无范围外修复。

### 7.7 有意偏差（全部登记）

1. 未升级 Spring Boot（保持 3.3.13）、未引入 Modulith/MapStruct/JobRunr/Sa-Token 等任何新框架（Testcontainers 除外——WP2 的存在前提）。
2. 未迁全部注解 SQL、未将 299 基线清零（R-2 棘轮维持只减不增）。
3. tenant-line 保持出厂缺省 auto 未动、Guard 未删除、手写租户条件未删。
4. A18a 的 9 条引擎回引未消除（全部为引擎内部依赖，见 7.2）。
5. `filter/WsAuthService` 留在 controller.filter（A21a 基线一条）：迁移涉鉴权链路，属后续专项。
6. R-3 对账只覆盖 app 组合根的顶层包（其他模块无业务域包结构，无对账对象）。

### 7.8 剩余债务（未在本批范围）

- 其余控制器的 `ResponseEntity`/`bareObjectReturn`/Map 返回（contract-types 台账余量 44 端点，含 KV 动态分发 2 条登记）。
- 其余域的数据访问样板化（本批只立 Tenant + KnowledgeTag 两个样板）。
- agentmanagement 的 `AgentPlaceholders`/`AgentTypePresets` 仍在 `service.config`（域内消费，无跨域边）。
- `AgentEngineHandleAdapter` 等运行态协作者的窄端口化（阶段 6 消化项）。
- 现有 E2E/检索对拍未在本批运行（`mvn clean verify` 不含真实驱动 IT——检索引擎 IT 需 `RAGAGENT_*_IT=true` 且外部 Milvus/Weaviate，本机无）；PG IT 已实跑。
