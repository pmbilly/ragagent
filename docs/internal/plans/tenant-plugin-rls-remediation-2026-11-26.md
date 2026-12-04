# 租户插件自动注入 + PostgreSQL RLS 双层隔离实施方案

- 日期：2026-11-26
- 状态：实施中（PR 0~PR 4.5 已完成；PR 5a 验证底座已完成；PR 5b 逐域删条件待做）
- 对应蓝图：D5、5.7、5.11
- 实施方式：拆成多个可独立验收的小批次，禁止一次性替换全部 SQL
- 本方案性质：只规定实施方案；本文件形成时未修改 Java、SQL、应用配置，也未运行项目测试

## 0. 给实施 Agent 的执行约束

1. 先读完整方案，再按第 12 节顺序提交小批次。不得把“加插件、开 RLS、删手写条件、删 guard”放在同一个提交。
2. 不改写 `V1__baseline.sql` 或任何已发布迁移。下文 `V11/V12/V13` 是逻辑名称，实际使用当时下一个可用版本号；冲突则递增。
3. 不以蓝图中的 46 表、72 条白名单、469/470 处手写条件作为当前实测值。每个批次先生成当次清单和基线。
4. 本方案统计到的 Java 文本出现次数不是可执行 SQL 条数。不得宣称“删除了 496 条 SQL”或“清零了所有 `tenant_id`”。验收口径见第 3、16 节。
5. 不用 PostgreSQL 超级用户或表属主连接证明 RLS 有效。业务断言必须走非属主、`NOSUPERUSER NOBYPASSRLS` 的运行时角色。
6. H2 测试只能验证 Java 逻辑和插件渲染，不能作为 RLS 验收。真 PostgreSQL 用例被跳过等同失败。
7. 任何数据回填发现孤儿行、父子租户冲突或无法确定的归属，都必须停止迁移并输出清单，不得猜测租户、归到 0 号租户或静默删除。
8. 不借本任务替换软删除机制、数据库镜像、任务框架、认证框架或外部向量引擎，也不顺带执行其他蓝图重构。
9. 保留外部向量引擎的 KB 归属校验、DatabaseQueryTool 的表/函数白名单和知识范围约束。RLS 不覆盖这些边界。
10. 若实际代码与本方案的“已核实基线”不同，先更新差异清单；涉及语义分类的变化必须停下评审，不得静默继续。

---

## 1. 决策变化与问题定性

### 1.1 本次正式结束 C+ 挂起状态

2026-11-23 的 `w6-d2-quantification-report-2026-11-23.md` 结论是：

- 当时静态核查未发现真实越权漏洞；
- 维持 `TenantFilterGuard` 和解析失败放行；
- RLS 全量批挂起。

本次任务明确要求推进“MyBatis-Plus 租户插件自动注入 + PostgreSQL RLS 兜底 + 删除重复手写租户条件”，视为新的架构决策：结束 C+ 挂起状态，进入分阶段实施。

必须保留事实边界：

- 73 条白名单说明探测规则依赖大量人工分类，**不能证明已经发生越权或防护已经失效**。
- 当前确实只有应用层探测，没有数据库行级兜底；新增查询、复杂 SQL、JdbcTemplate 和上下文传播仍构成持续的架构风险。
- 本次收益是把租户隔离从“每个 SQL 作者记得写”改为“默认机制 + 显式例外”，同时降低业务 SQL 的重复度；不是修复一个已证实的数据泄露事故。

### 1.2 目标

1. 普通租户表的 SELECT/UPDATE/DELETE 由 MyBatis-Plus 自动补租户谓词；通用 INSERT 不错误重复 tenant 列。
2. PostgreSQL RLS 对 MyBatis、JdbcTemplate、JdbcClient、原生 JDBC、pgvector 查询提供第二道边界。
3. 无租户上下文、过期上下文、连接池残留均不能读取或修改其他租户数据。
4. 跨租户行为只能通过有名称、有用途、有测试的系统通道。
5. 普通业务 Repository 不再重复书写租户归属谓词；读者只看到业务键、状态和排序。
6. 全局身份、平台 Key、平台内置目录、跨空间成员关系有清晰且不同的语义，不被“一律 tenant_id = 当前租户”破坏。

### 1.3 非目标

- 不追求代码中 `tenant_id` 字面量为零。
- 不删除实体/DTO 中的 tenantId、任务载荷中的 tenantId、父子行归属赋值、JWT tenant claim、缓存键和配额维度。
- 不把知识库/知识/标签检索范围、`is_builtin`、`tenant_id IS NULL = 平台内置` 等业务条件误删为“重复隔离”。
- 不将 users 的 home 工作空间字段迁移到另一张表作为本批前置工作；见第 5.5 节。
- 不承诺 Elasticsearch、Milvus、对象存储、Redis 被 PostgreSQL RLS 保护。
- 不在本批实现蓝图中的 JobRunr、PGroonga、Sa-Token 或 Testcontainers 全面替换。

---

## 2. 已核实的当前基线

### 2.1 表与守卫

对当前 `migrations/versioned/V*.sql` 的只读盘点结果：

| 项目 | 当前值 | 说明 |
|---|---:|---|
| 物理表 | 57 | 包含 V4 的 `customers`、`passports` |
| 含 `tenant_id` 的表 | 48 | 包含可空列，不等于都可套普通策略 |
| 无 `tenant_id` 的表 | 9 | 其中 5 张需要补直接租户列 |
| `TenantFilterGuard.TENANT_TABLES` | 47 | 缺少 `customers` |
| `ALLOWED_STATEMENTS` | 73 | 注释仍写 72；以代码实际条目为准 |
| 可空 tenant 列 | 3 | `users`、`tenant_api_keys`、`skills` |

主 Java 源码中 `tenant_id` 的文本出现分布在 126 个文件，包含注释、DTO、数据库列映射、业务赋值和 SQL。实施时必须生成“Mapper 方法/SQL 片段级”清单，不能用文本总数充当删除目标。

### 2.2 当前防护的真实边界

`TenantFilterGuard`：

- 只探测 SELECT 主查询的 from-item；不检查 JOIN 次表和 UNION 分支；
- JSqlParser 解析失败直接放行；
- WHERE 字符串包含 `tenant_id` 即通过，子查询中出现也可能被当作通过；
- 不改写 SQL，不能保护 JdbcTemplate/JdbcClient；
- 依赖手工表注册表和语句白名单，当前已漏登记 `customers`。

当前 MyBatis 插件顺序：

```text
Pagination → FullTableWriteGuard → TenantFilterGuard → SoftDeleteFilterGuard
```

当前没有 `TenantLineInnerInterceptor`、自定义 `@IgnoreTenant`、RLS policy、`app.tenant_id` 或相应的数据库会话绑定实现。

### 2.3 当前数据库账号与测试

- `application.yml` 的运行时账号默认是 `postgres`，应用可能以表属主甚至超级用户运行，RLS 在这种连接上不能形成可靠兜底。
- H2 的 `TestSchema` 不支持 PostgreSQL RLS；`check-schema-parity.py` 只对账表名和列名，不校验角色、策略、类型和权限。
- CI 已有 `paradedb/paradedb:v0.22.2-pg17` 服务，并执行全部迁移；应复用它，不必为本任务强制引入 Testcontainers。
- 现有 `GrepChunksRecordingTest`、`DatabaseQueryRecordingTest` 使用 `ZZ_PG_JDBC`，默认以 postgres 建立连接。实施时必须拆分“owner 建种子”和“app/tool 执行业务断言”，否则仍然测不到 RLS。

### 2.4 已确认的复杂语义

1. `users.tenant_id` 可空，且承担 home 工作空间/登录回退语义，不等于用户只属于一个租户。`User.getTenantId()` 对 null 有 0 值归一，tenantless 插入若写 0 会违反 FK。
2. `tenant_api_keys.tenant_id IS NULL` 表示平台 Key。若策略写 `tenant_id = 当前租户 OR tenant_id IS NULL`，会把平台 Key 暴露给所有租户，明确禁止。
3. `skills.tenant_id IS NULL` 表示全员可见、只读的平台内置技能，语义与平台 Key 完全不同。
4. `models`、`mcp_services`、`custom_agents` 使用 `is_builtin` 表达全员可见的内置目录；普通等值注入会隐藏内置行。
5. `tenants` 没有 tenant_id，租户键是 `id`。
6. `auth_tokens`、`passports`、`system_settings` 是全局/安全元数据，不应伪造 tenant_id。
7. `embeddings` 没有 tenant_id；pgvector/BM25 当前依赖 `knowledge_base_id` 谓词和上游 `ChunkAccessGuard`，PostgreSQL RLS 尚不能兜底。
8. `messages`、`knowledge_processing_spans`、`knowledge_tag_relations`、`resource_access_grants` 也没有 tenant_id，必须明确归属，不能只处理 embeddings。
9. `PgVectorRetrieveRepository` 同时使用事务内 HNSW GUC 和异常后的事务外降级查询；两条路径都必须有租户上下文。
10. `DatabaseQueryTool` 经 JdbcTemplate 执行 SQL；`SqlGuard` 已有表/函数白名单，且已把 `set_config`、`current_setting` 列为危险函数，这些保护必须保留。

---

## 3. 完成定义：删除什么，保留什么

### 3.1 应删除的重复隔离条件

普通租户表中，仅为表达“当前行属于当前请求租户”而存在的条件，例如：

```sql
WHERE id = #{id} AND tenant_id = #{tenantId}
```

在 RLS + 自动注入均启用并经测试后，改成业务查询：

```sql
WHERE id = #{id}
```

同时删除只为该谓词提供值的冗余 `tenantId` 参数和 Wrapper 条件。实体/DTO 是否仍需要 tenantId 由业务契约决定，不能机械删除字段。

### 3.2 必须保留的条件和赋值

以下内容不是本批的“重复隔离条件”：

- `SkillCatalogService.visibleScope` 的“平台内置 OR 当前租户”可见性；
- models/mcp_services/custom_agents 的 `OR is_builtin` 目录可见性；
- 平台管理查询中的 `scope_type = 'platform'`、系统审计查询中的 `tenant_id = 0`；
- users 的 home 工作空间查询语义（在 users 被明确归类为全局身份后）；
- `knowledge_base_id`、`knowledge_id`、`tag_id` 等检索范围；
- 新行写入时从已验证父行复制 tenantId 的赋值；
- 任务载荷携带 tenantId，用于在工作线程恢复上下文；
- 跨租户管理接口里明确的目标租户参数；
- 对外 API 的 tenantId 字段，除非另有兼容迁移方案。

### 3.3 量化验收口径

每批提交必须附三项数字：

1. 本批删除的“可执行 SQL 租户归属谓词”数量，按 Mapper 方法/SQL 片段列出；
2. 本批保留的语义条件数量及原因；
3. 当批前后插件渲染、真 PG 隔离和现有契约测试的结果。

最终不是“470 处文本归零”，而是：

- 普通表不存在需要开发者重复填写的租户归属条件；
- 第 5 节列出的例外均有单点实现、策略和测试；
- 新增普通 Mapper 不需要再修改租户白名单。

---

## 4. 总体架构与安全不变量

```text
认证/已验证任务载荷
        ↓
TenantContext + TenantContextSnapshot（Java 身份）
        ↓
TenantAwareDataSource / 事务协作器（数据库身份）
        ↓
app.tenant_id = 正整数 | system | 空值
        ↓
MyBatis TenantLine（第一道，减少重复 SQL）
        ↓
PostgreSQL RLS（第二道，覆盖所有 JDBC 路径）

特殊路径：
- 系统通道：显式 @IgnoreTenant + system 数据库作用域 + finally 恢复
- 内置目录读：只跳过普通等值注入，不获得 system 权限
- 外部 ES/Milvus：继续走 KB 归属和检索范围校验，不受 PG RLS 保护
```

以下不变量在任何阶段都不能破坏：

1. **无上下文不等于全量。** 空 `app.tenant_id` 对普通租户表只能得到空集合/写入失败。
2. **0 不是系统通道。** tenantId 必须为正整数；0 只保留为既有 DTO/审计数据语义，不能进入数据库身份绑定。
3. **system 不来自请求头。** `X-Tenant-ID` 只接受正整数；`system`、负数、0 都不能成为数据库 system 身份。
4. **超管不自动获得全表权限。** 跨空间超管选择某个工作空间后仍是该租户的数据库身份；只有明确的全局管理方法进入系统通道。
5. **系统通道不借清空 TenantContext 实现。** 原 Java 身份仍用于审计和恢复；数据库作用域单独切换。
6. **内置目录读不等于系统通道。** 它只允许“本租户 + 内置”的读，不允许看其他租户，也不允许写内置行。
7. **一个事务一个普通租户。** 普通事务中不得从一个租户直接切到另一个租户；跨租户工作拆成独立事务/任务。
8. **归还连接必须清上下文。** 清不干净就关闭物理连接，不能把可疑连接归还池。
9. **解析失败不能开启放行。** TenantLine 无法处理的普通 SQL 必须失败并进入显式改造清单。
10. **RLS 不是任意 SQL 沙箱。** 运行时账号和 GUC 管理仍是安全边界；模型生成 SQL 必须继续受 SqlGuard 约束。

---

## 5. 57 张表的最终分类

所有表都要有分类和策略。迁移守卫应阻止“新增表但未登记分类”。

### 5.1 A 类：普通直接租户表，48 张

采用统一策略：`tenant_id = 当前租户 OR 合法 system`。其中 43 张已有直接列：

```text
audit_logs
chunk_revisions
chunks
customers
data_sources
embed_channels
im_channel_sessions
im_channels
knowledge_bases
knowledge_tags
knowledges
mcp_metadata
mcp_oauth_clients
mcp_oauth_tokens
mcp_tool_approvals
memory_doc_affinity
memory_extraction_sessions
memory_item_embeddings
memory_items
memory_subjects
memory_tombstones
memory_topic_stats
message_suggestion_events
message_suggestion_sets
resource_bindings
resources
sessions
storage_backends
sync_logs
task_dead_letters
task_pending_ops
temporary_documents
tenant_api_keys
tenant_invitations
tenant_members
user_kb_pins
user_resource_favorites
vector_stores
web_search_providers
wiki_folders
wiki_page_issues
wiki_page_revisions
wiki_pages
```

新增直接列的 5 张：

| 表 | 权威父行 | 回填与写入规则 | 必要索引/检查 |
|---|---|---|---|
| `embeddings` | `knowledge_bases.id = knowledge_base_id` | 回填 KB.tenant_id；每批写入按 KB 集合一次取归属，要求同批同一租户；复制/移动 KB 时同时校验源和目标归属 | `(tenant_id, knowledge_base_id)`；按现有检索 SQL 检查是否还需 `(tenant_id, knowledge_id)` |
| `messages` | `sessions.id = session_id` | 回填 session.tenant_id；创建消息从已加载 session 复制；`agent_tenant_id` 不是本行归属的替代品 | `(tenant_id, session_id)`，并覆盖现有游标查询形态 |
| `knowledge_processing_spans` | `knowledges.id = knowledge_id` | 从 knowledge 复制；后台管线仍必须携带并恢复 tenant 上下文 | `(tenant_id, knowledge_id, attempt)` |
| `knowledge_tag_relations` | `knowledges.id = knowledge_id` | 从 knowledge 复制；同时验证 knowledge_tags.tenant_id 与 knowledge.tenant_id 一致，发现跨租户关联则中止 | `(tenant_id, knowledge_id)`、`(tenant_id, tag_id)` |
| `resource_access_grants` | `resources.id = resource_id` | 从 resource 复制；能力链接按 hash 定位属于系统认证通道，找到 resource 后派生租户再读资源 | `(tenant_id, resource_id)`；保留 token_hash 唯一/查询索引 |

统一新增列为 `bigint`。现有 int/bigint 混用不在本批强制归一；PostgreSQL 可与 bigint 策略值比较。

`tenant_api_keys` 留在 A 类，但认证和平台管理走系统通道：

- 普通租户上下文只能匹配 `tenant_id = 当前租户`，NULL 行自然不可见；
- 按 hash 的登录查找、平台 Key 列表/撤销、占位摘要迁移使用狭窄系统通道；
- 认证成功后，租户 Key 后续操作绑定其 tenantId；平台 Key 选择工作空间后也只绑定所选 tenantId；
- **不得**给普通租户策略添加 `OR tenant_id IS NULL`；
- 本批不拆 `platform_api_keys` 表，避免为分类美感增加认证迁移风险。

### 5.2 B 类：带平台内置目录的共享读表，4 张

```text
skills            tenant_id IS NULL = 平台内置
models            is_builtin = true
mcp_services      is_builtin = true
custom_agents     is_builtin = true
```

读策略：

- 当前租户行 + 平台内置行 + 合法 system；
- 空上下文最多只能看到公开内置目录，不能看到任何租户私有行。

写策略：

- 普通租户只能写本租户、非内置行；
- 内置行的创建、修改、删除只能由明确的平台系统通道执行；
- UPDATE 的 USING 和 WITH CHECK 都要防止把私有行改成内置行、把内置行改成私有行或跨租户改归属。

MyBatis 处理：

- 普通 CRUD 仍走 TenantLine 自动注入；
- 只有列入 `SharedCatalogStatements` 的读取语句跳过普通等值注入，且只对本类 4 表生效；
- 跳过注入的读取仍保留单点可见性条件，并由 RLS 再校验；
- 不得复用 `@IgnoreTenant` 实现共享读，否则会把“只读内置目录”提升为“全库 system”。

### 5.3 C 类：租户主体表，1 张

`tenants` 使用：

```text
id = 当前租户 OR 合法 system
```

TenantLine 的默认 tenant_id 列不能机械套到 tenants。将 `tenants` 放进特殊表清单；普通按 id 查询保留主键条件，RLS 负责校验 id 是否等于当前租户。创建租户、全量列表、全量配额更新、跨空间 membership 名称组装分别走具名系统通道。

### 5.4 D 类：全局身份/安全元数据，4 张，system-only

```text
users
auth_tokens
passports
system_settings
```

这些表启用 `ENABLE + FORCE ROW LEVEL SECURITY`，策略不是 tenant 等值，而是“只有合法 system 数据库作用域可读写”。

收益是：普通业务代码即使误注入全局 Repository，数据库也会拒绝，而不是默认看到全局身份。

边界要求：

- 全局 Repository 只能由所属域调用；用 ArchUnit/包依赖规则限制其他域直接使用。
- 系统通道必须落在窄方法上，不能把整个 Controller 或大 Service 标成 `@IgnoreTenant`。
- 返回数据前仍要完成业务授权。例如“列出我所有 membership”只能对当前认证用户执行，不能因 system 能读全表就允许传任意 userId。
- `auth_tokens` 的 refresh/logout/token 签发是认证系统通道；按 token 定位后仍校验 token 类型、吊销、过期和用户。
- `passports` 只允许 customer 域身份通道访问；不能把整个 `CustomerAccountService.ensure` 都置于 system，customers 的写仍应在对应租户作用域完成。

### 5.5 users 的处理决定：本批保留 home 字段，但不把它当隔离列

本批不把 users.home 字段迁出作为前置工程，原因是：

- 当前 users.tenant_id 同时参与登录回退、邀请接受、成员移除、API Key 首位用户选择和外部 UserInfo 映射；
- 直接加普通 RLS 会让切换到非 home 工作空间的合法用户读不到自己；
- 直接删除字段会扩大为认证协议和数据迁移项目。

本批采取明确分类：

1. users 是全局身份表，system-only；users.tenant_id 仅作为历史 home 元数据，不参与 RLS 归属判断，也不由 TenantLine 注入。
2. `UserRepository` 仅允许 auth 域及明确的身份端口使用，所有访问进入窄系统通道。
3. `UserRepository.listIdsByKeyword` 不能先无范围扫全 users 再把 ID 交给调用方。改为先取当前 tenant_members 的 userId，再在全局 users 中按这些 ID + keyword 查询，或进行等价的成员范围两阶段查询。
4. `findByTenantIdFirst` 重命名/注释为 home 语义，保持当前 API Key 身份选择结果，不把它当作租户资源隔离查询。
5. 用户资料修改必须校验目标 userId 与当前主体/系统管理权限，system-only 不等于可修改任意用户。
6. 后续若要把 home 移到独立偏好表，另立兼容迁移方案，保持现有 API tenantId 字段不变；不阻塞本次 RLS。

---

## 6. 数据库角色、权限与策略模板

### 6.1 三账号，不再让运行时连接表属主

| 角色 | 用途 | 必需属性 | 权限边界 |
|---|---|---|---|
| `ragagent_owner` | Flyway/DDL、受控回填 | `NOSUPERUSER NOBYPASSRLS` | 拥有表和迁移对象；FORCE RLS 下也受策略约束 |
| `ragagent_app` | API/worker 正常运行 | `NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE` | 非表属主；只授予必要 DML/sequence 权限 |
| `ragagent_tool` | DatabaseQueryTool 只读执行 | 同上，另设只读和 statement_timeout | 仅 SELECT 白名单三表；无 INSERT/UPDATE/DELETE；无 system 资格 |

角色由幂等 provisioning 脚本创建/更新，密码通过部署秘密注入，不写入迁移或仓库。迁移可以创建 NOLOGIN 角色和策略，启用 LOGIN/设置密码由部署脚本完成。

配置拆分建议：

```text
DB_APP_USER=ragagent_app
DB_APP_PASSWORD=<secret>
DB_OWNER_USER=ragagent_owner
DB_OWNER_PASSWORD=<secret>
DB_TOOL_USER=ragagent_tool
DB_TOOL_PASSWORD=<secret>
```

- `spring.datasource` 使用 app；Flyway 使用 owner；工具独立 DataSource 使用 tool。
- 不允许 RLS 模式下静默回退到 postgres/owner。
- 本地开发脚本和 CI 创建同一组角色；示例秘密只允许用于本地/CI。
- 启动时断言当前角色 `rolsuper = false`、`rolbypassrls = false`、不是受保护表属主，并校验 app/tool 没有用错连接池。
- owner 是否为超级用户的历史环境不能作为安全证据。测试另建非超级用户 owner 验证 FORCE。

### 6.2 策略辅助函数

可用两个 `SECURITY INVOKER` 的 STABLE SQL 函数集中表达，避免每个策略手写细微不同的判断：

```sql
-- 名称仅为实施建议；必须 SECURITY INVOKER，不得 SECURITY DEFINER。
ragagent_system_scope() → boolean
  current_setting('app.tenant_id', true) = 'system'
  AND current_user IN ('ragagent_app', 'ragagent_owner')

ragagent_tenant_id() → bigint
  CASE
    WHEN current_setting('app.tenant_id', true) = 'system' THEN NULL
    ELSE nullif(current_setting('app.tenant_id', true), '')::bigint
  END
```

约束：

- tool 不在 system 角色清单中，即使伪造 `app.tenant_id = 'system'` 也不能取得 system 权限。
- 空串/未设置转成 NULL，普通租户表无行；非法非空值允许数据库报错并映射成明确的上下文异常，不能当成全量。
- 函数权限只授予需要执行策略的角色；禁止改为 SECURITY DEFINER。
- system 不是针对 SQL 注入的万能防线。应用仍必须参数化 SQL，工具仍必须拒绝 `set_config` 等危险函数。

### 6.3 A 类策略

```sql
ALTER TABLE <table> ENABLE ROW LEVEL SECURITY;
ALTER TABLE <table> FORCE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON <table>
FOR ALL
USING (
  ragagent_system_scope()
  OR tenant_id = ragagent_tenant_id()
)
WITH CHECK (
  ragagent_system_scope()
  OR tenant_id = ragagent_tenant_id()
);
```

验证重点：INSERT 错租户、UPDATE 改 tenant_id、DELETE 他租户都被拒绝/影响 0 行，不只测试 SELECT。

### 6.4 B 类策略

每张表分别创建 SELECT、INSERT、UPDATE、DELETE 策略，不用一个含糊的 FOR ALL：

```text
SELECT：system OR tenant_id = 当前租户 OR 内置条件
INSERT：WITH CHECK system OR (tenant_id = 当前租户 AND NOT 内置条件)
UPDATE：USING/WITH CHECK system OR (tenant_id = 当前租户 AND NOT 内置条件)
DELETE：USING system OR (tenant_id = 当前租户 AND NOT 内置条件)
```

内置条件：

- skills：`tenant_id IS NULL`；非内置条件是 `tenant_id IS NOT NULL`；
- 其他三表：`is_builtin` / `NOT is_builtin`。

### 6.5 C、D 类策略

- tenants：把 A 类模板中的 tenant_id 换成 id。
- users/auth_tokens/passports/system_settings：FOR ALL 的 USING/WITH CHECK 均为 `ragagent_system_scope()`。

### 6.6 授权与未来表

1. app/tool 不获得 CREATE、ROLE、BYPASSRLS 权限。
2. owner 为未来表配置恰当的 default privileges；迁移仍需显式分类和授权，不能只靠默认权限掩盖遗漏。
3. 新增 CI 守卫读取迁移，断言每张表都属于 A/B/C/D，且存在对应 ENABLE、FORCE、policy 和角色授权。
4. `check-schema-parity.py` 继续负责 H2 表列；新增独立真 PG 策略对账，不把 H2 脚本硬改成模拟 RLS。
5. 校验 `pg_class.relrowsecurity = true`、`relforcerowsecurity = true`、`pg_policies` 和 `pg_roles.rolbypassrls = false`，而不是只扫描 SQL 文本。

---

## 7. 数据库租户上下文生命周期

### 7.1 为什么不能只在 Service 开头 SET LOCAL

当前存在非事务 JdbcTemplate、TransactionTemplate 内外两条 pgvector 路径、连接池、异步虚拟线程和嵌套系统通道。`SET LOCAL` 只在事务内有效，自动提交下会被丢弃。因此需要统一的 DataSource/连接协作，不得在各个 Repository 分别补 SET。

### 7.2 统一实现：TenantAwareDataSource + 连接代理

在 Hikari DataSource 外包一层租户感知 DataSource；Spring、JdbcTemplate、JdbcClient、MyBatis 使用同一代理。

借出连接时：

1. 从当前 `TenantContext`/数据库作用域读取状态：正 tenantId、system、或 empty。
2. `connection.getAutoCommit() == false`：执行参数化的
   `SELECT set_config('app.tenant_id', ?, true)`，即事务内 SET LOCAL。
3. 自动提交连接：执行
   `SELECT set_config('app.tenant_id', ?, false)`，即会话级设置，覆盖非事务 JDBC。
4. 禁止字符串拼接 tenantId 到 SQL；用 set_config 参数绑定。
5. 记录绑定耗时和失败；不记录密钥、token 或完整 SQL。

归还连接前：

1. 清除 `app.tenant_id` 为空串，并清除后续新增的辅助 GUC；
2. 如果清理失败、连接仍处异常事务或实际值与期望不符，关闭物理连接，不归还池；
3. commit/rollback 后不能残留上一个事务的 SET LOCAL；自动提交连接不能残留上一个调用的 session 值。

实现时必须测试“连接在 Spring 事务中已经绑定，DataSourceUtils 再次获取不会重新借物理连接”的情况，不能假设每次 Mapper 调用都会触发原始 getConnection。

### 7.3 系统通道：@IgnoreTenant 的真实语义

新增自定义 `@IgnoreTenant`，它不是“关闭安全”，而是一次受控的数据库 system 作用域：

1. 标注在小的、公开的 Service/Repository 系统入口，必填 `purpose`；
2. 切面保存 TenantContextSnapshot、当前数据库 GUC 和插件模式；
3. 设置数据库 system + TenantLine 跳过；
4. 在 finally 中恢复 Java 身份、数据库原值和插件模式，异常路径同样恢复；
5. 嵌套 A → system → B 后必须精确恢复，不能简单 clear；
6. 事务内恢复用 transaction-local set_config，事务外恢复 session 值；
7. 注解标在 private 方法、自调用方法上不得被误认为生效。架构测试禁止这些用法，必要时改用显式 `TenantSystemScope.call(purpose, ...)`。

建立 `SystemChannelRegistryTest`：扫描所有用途，和已评审的“类名#方法 + purpose”清单比对。新增系统通道必须使测试失败，直到清单和真 PG 测试一并提交。

建议的首批用途：

- 用户注册、登录、refresh/logout、token 签发与吊销；
- 按 hash 的 API Key 认证、平台 Key 管理、启动时摘要迁移；
- 当前用户跨空间 membership/invitation 的读取；
- 启动恢复、超时清理、全局调度发现；
- 全局系统设置、内置目录 reconciler；
- passport 身份定位；
- capability token 按 hash 定位 resource；
- 平台级审计和平台管理。

### 7.4 普通租户切换限制

- 不在同一事务内直接把 app.tenant_id 从 A 改成 B。
- `switch-tenant` 是签发新身份/写偏好，不是在旧事务里随意读 B 的私有资源；需要读目标租户时先通过系统成员关系校验，再建立新的租户任务/事务。
- 后台任务按载荷 tenantId 建立独立 TenantScope 和事务，完成后恢复。
- 任何需要逐租户执行的调度采用“system 只发现任务 ID + 每租户独立执行”，不要让整个业务处理在 system 下运行。

### 7.5 虚拟线程与后台任务

继续使用 `TenantContextSnapshot.capture()` + `TenantScope` 显式传播，不使用 InheritableThreadLocal。

逐条检查并补测试：

- QA 异步收尾、标题生成、记忆蒸馏、知识入库和 wiki 任务；
- 数据源调度、IM 长连接与消息投递；
- API Key last-used 异步更新；
- ApplicationReadyEvent 的恢复/清理；
- TemporaryDocument 清理；
- 自行创建 ExecutorService/Thread.ofVirtual 的 DB 路径。

API Key last-used 优先捕获认证后的 tenant 上下文再异步更新；平台 Key 才使用窄系统通道。不要图省事把全部 last-used 更新标为 system。

### 7.6 H2 模式

H2 不模拟 RLS。上下文绑定器可以提供明确的 no-op/H2 实现以运行现有单元测试，但 CI 必须另有真 PG 测试证明所有安全断言。不得出现“H2 全绿，所以 RLS 已通过”的交付结论。

---

## 8. MyBatis-Plus TenantLine 实施

### 8.1 TenantLineHandler

普通模式：

- tenantId 来自当前 TenantContext，只接受正整数；
- 缺失/0/负数时抛明确异常，不能返回 0、null 或放行；
- system 模式由自定义 TenantLineInnerInterceptor 在 SELECT 和 beforePrepare 的 INSERT/UPDATE/DELETE 路径都跳过；
- SharedCatalog 模式只对登记的 4 张共享目录表跳过等值注入，其他 JOIN 表照常处理；
- D 类全局表、tenants 进入显式特殊清单；
- INSERT 已包含 tenant_id 时不得重复添加列；system 插入平台 Key 时保留 tenant_id = NULL；
- UPDATE 不允许插件悄悄改变业务显式 tenant_id 赋值，跨租户改归属由 RLS 拒绝。

### 8.2 建议顺序与必须实测的点

候选顺序：

```text
TenantLine
→ Pagination
→ FullTableWriteGuard
→ TenantFilterGuard（过渡期）
→ SoftDeleteFilterGuard
```

不能只凭“官方建议”宣布正确。必须用拦截后的 BoundSql/真实结果验证：

1. 主查询已带租户谓词后，TenantFilterGuard 才检查；
2. 分页 COUNT 和主查询都带同一租户条件；
3. COUNT 的别名、括号、ORDER BY 消除不改变结果；
4. JOIN 的每个普通租户表都有各自别名条件；
5. UNION 每个分支、CTE、子查询都被正确处理；
6. FullTableWriteGuard 看到的是最终写 SQL，不误放也不误杀；
7. SharedCatalog/system 跳过只作用于登记语句；
8. 解析失败是响亮失败，不走当前 guard 的 fail-open。

若当前 MyBatis-Plus 版本的分页 COUNT 先于 TenantLine 导致漏条件，停止启用插件，调整顺序/实现并用测试证明，不得上线。

### 8.3 共存期

先保留现有手写条件，再启用 TenantLine：

- 重复但等价的 `tenant_id = ? AND tenant_id = ?` 在过渡期允许；
- 确认不改变结果和计划后，才按域删除手写条件；
- 旧 guard 暂时保留，用来检查最终 SQL；
- 每删除一个域，才移除该域不再需要的白名单；
- 最后才能删除 TenantFilterGuard 和 ALLOWED_STATEMENTS，RLS 与必要的架构守卫永久保留。

---

## 9. 数据迁移与发布步骤

### 9.1 迁移分为 expand → backfill → enforce → contract

不要在同一个 Flyway 大事务中完成全部工作。

#### Expand

- 给第 5.1 节的 5 表新增可空 bigint tenant_id；
- 建必要索引；
- 建角色、辅助函数和策略定义，但暂不启用 RLS；
- H2 TestSchema 同步表列；
- 如要求旧版本在 expand 期间继续写入，使用短期兼容触发器从权威父行补 tenant_id，并校验显式值与父行一致。

#### Backfill

- 用 owner 在受控窗口按键范围分批回填，每批独立事务，记录批次、行数和耗时；
- embeddings 大表禁止无上限单条 UPDATE；建议每批 5,000～20,000 行，按稳定主键/keyset 翻页，不用 OFFSET；
- 大索引如需 CONCURRENTLY，放在明确的非事务运维步骤，不能伪装成普通 Flyway 事务；
- 所有批次后检查 NULL、孤儿行、父子租户冲突和重复关联；
- 输出每表 `total / backfilled / remaining_null / orphan / conflict` 五项计数，全部达标才能继续。

#### Enforce 前置

- 新版本所有写路径已能填新列；旧实例已排空；
- TenantAwareDataSource、系统通道、共享读和真 PG 测试已部署验证；
- 检查没有持续产生 NULL 的新行；
- 将 5 列设 NOT NULL；
- 启用 FORCE RLS，切换 app/tool 账号；
- 所有节点完成切换前不能开放流量。

#### Contract

- 逐域删除手写条件；
- 稳定后移除兼容触发器和旧 guard；
- 兼容触发器不能永久掩盖应用漏写归属的错误；
- 后续 users.home 字段迁移不在本批 contract 范围。

### 9.2 发布顺序

1. 迁移角色和 expand schema；此时 RLS 未启用，行为不变。
2. 部署“会写新列 + 有上下文绑定 + 系统通道”的应用，仍保持 RLS 关闭、TenantLine 关闭。
3. 完成回填与一致性检查，设 NOT NULL。
4. 排空旧实例，启用 RLS，切 app/tool 非属主账号。
5. 手写条件保持不变，运行完整真 PG 和业务回归。
6. 开 TenantLine，与手写条件共存；通过插件矩阵和性能检查。
7. 逐域删除手写条件，每域独立提交和回退。
8. 删除旧 guard、白名单和临时兼容设施。

如果需要滚动发布，RLS 启用点必须是明确的流量闸门：所有旧节点先退出，所有新节点先通过健康检查。不能让未设置 GUC 的旧节点与启用 RLS 的数据库同时服务。

---

## 10. 各域改造清单

每一域都执行“清单 → 插件共存 → 真 PG 隔离 → 删重复条件 → 契约回归”，不能只跑编译。

### 10.1 auth / identity / API Key

- [ ] users/auth_tokens/system_settings 的 system-only 策略和窄通道完成。
- [ ] 注册（tenantless/create_personal）、OIDC、邀请接受、登录、refresh、logout 全链通过。
- [ ] 切换 home/非 home 工作空间、无 membership、失效 last-active 偏好均保持原行为。
- [ ] users 关键字查询先限定 tenant_members，不暴露全平台用户目录。
- [ ] tenant_members.listByUser 等跨空间查询只服务于当前认证用户或明确的平台管理。
- [ ] tenant_api_keys 按 hash 查找走系统通道；普通 Key 后续 DB 操作使用认证后的 tenant。
- [ ] 平台 Key 无 X-Tenant-ID 的 tenant-optional API、带合法 tenant、伪造 system、租户 Key 跨空间切换全部有测试。
- [ ] 平台 Key 的 NULL 行对普通租户 SELECT/UPDATE/DELETE 不可见。
- [ ] last-used 异步更新、占位摘要启动迁移都有上下文和连接恢复测试。
- [ ] 普通租户管理 SQL 删除重复 tenant 条件；`scope_type='platform'` 等语义条件保留。

### 10.2 knowledge / wiki / datasource

- [ ] KB、knowledge、chunk、tag、revision 的普通 CRUD 由插件处理。
- [ ] `getById` 等原先依赖上层守卫的路径也由 RLS 兜底，不再靠 UUID 不可猜作为安全理由。
- [ ] knowledge_processing_spans 和 knowledge_tag_relations 完成加列、回填、写入和索引。
- [ ] tag relation 的 knowledge/tag 同租户一致性有数据库与业务测试。
- [ ] Wiki 的复杂 JOIN/列表/count/search/cursor 全部通过插件渲染和真 PG 对照。
- [ ] task_pending_ops/task_dead_letters 的“scope 三元组”保留业务含义，但不再替代 RLS。
- [ ] 启动恢复、housekeeping、pending-op replay 用 system 只做全局发现，实际处理按 tenant 独立执行。
- [ ] DataSource selectActive、sync_logs 全局调度发现与每租户处理分离。
- [ ] `knowledge_base_id/knowledge_id/tag_id` 检索谓词全部保留。

### 10.3 session / channel / customer

- [ ] messages 新 tenant_id 由 session 提供，创建/更新/检索/游标/memory 读取均验证。
- [ ] message_suggestion、临时附件、会话列表/count/分页条件删除后结果不变。
- [ ] QA 收尾、stop watcher、标题生成、异步记忆等虚拟线程路径无上下文丢失。
- [ ] IM bot identity 的预认证定位走窄系统通道，随后绑定 channel.tenantId。
- [ ] customers 纳入表注册、插件和 RLS；普通客户档案操作不能跨租户。
- [ ] passports 只在 customer 身份系统通道中访问；identifier 中 tenantId 的格式和唯一约束不变。
- [ ] `CustomerAccountService.ensure` 先验证渠道 tenant，再分步操作 passport 和 customer，不能整个过程以 system 写 customers。
- [ ] C 端 customer 身份与 web_user 不混用，停用客户仍按原契约拒绝。

### 10.4 storage / resource / capability token

- [ ] resources/resource_bindings 的普通租户查询由插件或 RLS 处理，JdbcClient 路径有真 PG 测试。
- [ ] resource_access_grants 加列并从 resources 回填。
- [ ] 按 token_hash 查 grant 是窄系统通道；取得 resourceId 后读取 resource，派生并验证其 tenant，再进入该租户上下文。
- [ ] 不能把文件代理整个方法置为 system，也不能因 capability token 有效就获得全库资源访问。
- [ ] 过期 grant 全局清理由系统通道执行；撤销/过期语义不变。
- [ ] 删除手写 JOIN 归属条件后，资源引用判定仍限制在授权 KB/知识范围。
- [ ] 物理文件、对象存储和本地路径权限仍需应用层校验，明确不属于 PG RLS 边界。

### 10.5 memory / mcp / model / agent / skills

- [ ] memory 各 Mapper 是手写条件高密度区域，按 item/subject/embedding/topic/tombstone/extraction 分批，不一次全删。
- [ ] MemoryScope 的 tenantId 继续用于任务、缓存、配额和父行归属；只删除重复 SQL 谓词。
- [ ] 向量召回保留 subject/model/dims 等条件，并新增 A/B 租户交叉测试。
- [ ] models/mcp_services/custom_agents/skills 的普通 CRUD 与共享目录读分开处理。
- [ ] SharedCatalogStatements 逐方法登记，普通私有行查询不得误入。
- [ ] 内置行对所有租户可读；租户 A 不能改/删内置行，不能把私有行改成内置，不能看到租户 B 私有行。
- [ ] 平台 reconciler/平台管理写内置行走系统通道，普通管理员的权限变化有明确测试。
- [ ] `tenant_id = 当前租户 OR is_builtin` 等可见性条件集中到领域目录，不散落到新调用方。

### 10.6 pgvector / ParadeDB

- [ ] embeddings 完成直接 tenant_id 列；所有 INSERT/MERGE/COPY/MOVE 都从已验证 KB 填值。
- [ ] VectorStoreService 每批按 knowledgeBaseIds 一次取归属，避免逐行 N+1；多租户混批直接拒绝。
- [ ] copyIndices 校验 source/target KB 均属于当前租户；目标行 tenant_id 取目标 KB，不取源行。
- [ ] moveKnowledgeIndices 同时更新 knowledge_base_id 和必要的 tenant 归属；跨租户移动默认拒绝。
- [ ] keywords/vector、事务内 HNSW 和事务外 fallback 都经 TenantAwareDataSource。
- [ ] 保留 `ChunkAccessGuard`、KB 列表、知识/标签和 is_enabled 条件；它们不是本批要删的重复 tenant 条件。
- [ ] A/B 两租户放置相同 chunk/source/knowledge 业务键及“B 的向量更接近查询”的对抗数据，验证 A 不泄漏且 topK 不被错误截断。
- [ ] BM25 和 halfvec 都执行 EXPLAIN/结果数检查，防止 RLS 过滤后近似检索静默少结果。
- [ ] Elasticsearch/Milvus 继续原有 KB 校验，并在文档和交付结论中明确不受 PG RLS 保护。

### 10.7 DatabaseQueryTool / SqlGuard

- [ ] 独立 ragagent_tool DataSource，只有 knowledge_bases/knowledges/chunks 的 SELECT 权限。
- [ ] 连接/事务设置 read-only、statement_timeout、租户 GUC；每条查询结束清理。
- [ ] 删除 `SqlInjectionAnalyzer.injectTenantConditions` 的调用和不再使用的 tenantId provider；不删除表、函数、system column、CTE、schema、危险函数检查。
- [ ] 保留 soft-delete、hidden-KB、chunk-enabled 和 structured search scope 注入；这些不是普通租户归属重复条件。
- [ ] 更新工具 schema/DESCRIPTION 中“自动 tenant_id 字符串注入”的说明为“数据库租户作用域 + RLS”，但不改变对外工具名和结果格式。
- [ ] `set_config`、`current_setting` 继续在危险函数清单中，新增 SELECT 子查询/CTE/别名中调用 set_config 的攻击回归。
- [ ] tool 角色即使直接伪造 system 也不能通过 `ragagent_system_scope()`；模型 SQL 中的危险函数仍由 SqlGuard 拒绝。
- [ ] JOIN/UNION/COUNT/分页、A/B 同 ID、隐藏 KB、禁用 chunk 的现有 golden 结果不变。
- [ ] 如果 data_analysis 或其他工具复用 JDBC 执行面，也走相同上下文绑定和只读边界，不留旁路。

注意：任何能直接拿 ragagent_tool 凭据执行任意 SQL 的客户端都可能尝试修改自定义 GUC。RLS 不能替代 SqlGuard，也不能把该账号当作可公开下发的任意 SQL 沙箱。凭据仅限受控工具连接池使用。

### 10.8 audit / vectorstore / websearch / favorite / platform

- [ ] 普通租户审计查询自动注入；tenant_id = 0 的平台审计流只经系统管理通道读取。
- [ ] 系统事件写 tenant_id = 0 是业务数据语义，不等于数据库 system GUC；写入仍需相应系统权限。
- [ ] vector store、web search provider、favorite 的普通租户条件删除后，列表、详情、删除和引用计数保持一致。
- [ ] 平台配置、默认存储配额的全租户更新走具名系统通道，保留 FullTableWriteGuard 的显式登记直到该守卫另行评审。

---

## 11. 真 PostgreSQL 测试设计

### 11.1 测试基础设施

优先复用 CI 现有 PG service 和 `ZZ_PG_JDBC`，新增：

```text
ZZ_PG_OWNER_USER / ZZ_PG_OWNER_PASS：建库、迁移、种子
ZZ_PG_APP_USER / ZZ_PG_APP_PASS：普通业务断言
ZZ_PG_TOOL_USER / ZZ_PG_TOOL_PASS：工具断言
```

- 每个安全测试类使用独立数据库或可靠隔离的数据前缀，测试后清理。
- owner 只负责 DDL 和种子；被测 Repository、DataSource 和工具执行必须用 app/tool。
- 至少一个 fixture 的表属主是非超级用户 ragagent_owner，验证 FORCE；postgres 超级用户只负责环境初始化。
- 不用 `Assumptions` 跳过 PG 不可用；CI 缺库直接红。
- 保留现有 H2 单元测试，但报告分别列出 H2 与真 PG 结果。

### 11.2 A/B 隔离矩阵

至少 tenants A=910001、B=910002，数据包含相同业务键、相同名称和互相更接近的向量，避免测试因“天然没有冲突数据”失真。

| 面 | 必须断言 |
|---|---|
| SELECT | A 只能读 A；按 B 的 id 查询为 empty/0 行；B 对称 |
| INSERT | A 写 B.tenant_id 被拒绝；缺 tenant 上下文写普通表失败；合法 A 成功 |
| UPDATE | A 按 B.id 更新影响 0 行；A 把自己的行改成 B.tenant_id 被拒绝 |
| DELETE | A 按 B.id 删除影响 0 行，B 行仍存在 |
| JOIN | 主表/次表均不泄漏；跨租户父子关联不能借 JOIN 返回 |
| UNION/CTE/子查询 | 每个分支受同一限制，不能用 UNION 或标量子查询探测 B |
| COUNT/分页 | total 只含 A；页内容与 COUNT 一致；B 不计入 |
| 上下文缺失 | 普通表返回空/应用抛明确异常；不能全表；D 类全局表也不能读 |
| 非法上下文 | 0、负数、非数字、伪造 system 均不获得数据 |
| 连接池 | A 用完后归还，B/无上下文复用同一物理连接不残留 A |
| 事务 | commit/rollback 后 GUC 不泄漏；自动提交路径同样有效 |
| 嵌套作用域 | A → system → B、异常退出、重复嵌套都恢复原 Java/DB 状态 |
| 虚拟线程 | 多租户并发交错执行，tenantId 和结果始终匹配 |
| 系统通道 | 只有登记方法可跨租户；方法外恢复；purpose 清单无遗漏 |
| 共享目录 | 所有租户可读内置，不能读他租户私有，不能写内置 |
| 全局表 | 非 system 不可读写；system 方法仍有业务授权 |
| JdbcTemplate/JdbcClient | 禁用 TenantLine 仍由 RLS 隔离 |
| pgvector | BM25/vector、事务内外两条路径都无交叉且结果数正确 |
| DatabaseQueryTool | 只读、超时、表/函数白名单、scope、RLS 全部生效 |

### 11.3 认证和后台链路的专门回归

必须跑通而不只是 mock：

1. tenantless 注册 → 接受邀请 → 登录 → switch 到非 home → refresh → logout；
2. 创建个人空间、成员移除、最后 Owner 保护、token 吊销；
3. 租户 Key、平台 Key、无 tenant 的平台可选接口、错误 X-Tenant-ID；
4. 启动恢复、超时清理、数据源调度、wiki replay；
5. QA 异步收尾、API Key touch、临时附件清理；
6. customer/passport 首次登录、重复登录、停用、跨租户同主体；
7. capability token 正常、过期、撤销、跨租户 resource；
8. 内置 models/mcp/custom_agents/skills 的读与平台写。

### 11.4 反向探针：证明测试不是“永远绿”

在一次性测试数据库/独立 schema 中做，不能对共享开发库做破坏性操作：

1. **不设置 GUC**：跨租户断言必须失败/普通表无行，证明测试依赖真实上下文。
2. **非超级用户表属主连接**：FORCE 下仍不能绕过；同时断言 rolsuper=false、rolbypassrls=false。
3. **临时 DISABLE RLS**：反向探针必须能观察到 B 行，从而证明原断言确实能发现泄漏；随后丢弃该测试库。
4. **去掉 nullif 的变体策略**：空上下文触发错误的探针必须变红，证明没有误把空串当全量。
5. **tool 伪造 system**：设置 `app.tenant_id='system'` 仍不能读取，因为 tool 无 system 资格。
6. **模型 SQL 调用 set_config**：SqlGuard 必须拒绝，包括藏在 SELECT 表达式、CTE 和子查询里的形式。
7. **移除某个共享读登记**：私有行/内置行的预期结果必须出现可检测差异。
8. **关掉 TenantLine**：在普通条件尚未删除时 guard 应报警；在删除后，直接 JDBC 仍由 RLS 兜底。

反向探针脚本使用独立数据库并输出每项 PASS/FAIL；任何一项“应该失败却成功”都使 CI 失败。不要仅由开发者在本地手工试一次。

---

## 12. 推荐提交批次与检查单

### PR 0：基线和分类守卫（无行为变化）

- [ ] 生成 57 表分类、73 条白名单、Mapper 方法级 tenant 条件清单。
- [ ] 把 customers 纳入当前探测注册表，补齐相应测试；这不是 RLS 完成的标志。
- [ ] 保存现有 API golden、关键 SQL 结果和分页 COUNT 基线。
- [ ] 加表分类守卫，未分类新表直接失败。

### PR 1：expand schema + 写新列（RLS 仍关闭）

- [ ] 新增 5 表 tenant_id、索引、H2 对账和短期兼容机制。
- [ ] 所有新写入路径从权威父行填 tenant。
- [ ] 分批回填和孤儿/冲突报告完成。
- [ ] 现有全量测试不变。

### PR 2：数据库身份绑定 + 系统通道（RLS 仍关闭）

- [ ] TenantAwareDataSource、清理、嵌套恢复、自动提交覆盖完成。
- [ ] @IgnoreTenant/purpose 和 SystemChannelRegistryTest 完成。
- [ ] users/auth_tokens/passports/system_settings、认证、调度、capability token 完成显式通道。
- [ ] 虚拟线程后台链路上下文测试完成。

### PR 3：角色 + RLS（保留全部手写条件，TenantLine 关闭）

- [ ] owner/app/tool 三角色和部署配置完成。
- [ ] 5 列 NOT NULL，所有表 ENABLE/FORCE，策略与授权生效。
- [ ] A/B CRUD、连接池、认证、pgvector、工具、共享目录真 PG 测试全绿。
- [ ] 现有手写条件保留，证明 RLS 与旧代码可以共存。

### PR 4：TenantLine 共存（手写条件仍保留）

- [ ] TenantLine、SharedCatalogStatements、system 跳过实现完成。
- [ ] 分页 COUNT/JOIN/UNION/CTE/INSERT/UPDATE/DELETE 渲染矩阵通过。
- [ ] 解析失败响亮失败，没有 fail-open 旁路。
- [ ] 重复条件下结果、执行计划和 golden 不变。

### PR 5+：逐域删除重复条件

推荐顺序：

1. knowledge + wiki；
2. memory；
3. session + messages；
4. channel + customer；
5. storage + grants；
6. datasource；
7. mcp + model + agent + skills；
8. pgvector；
9. DatabaseQueryTool；
10. auth、audit、vectorstore、websearch、favorite 收尾。

每域独立 PR，不把 auth 的全局语义改造与普通条件删除混在大 PR 中。

### 最终 PR：移除旧探测设施

- [ ] 普通 Mapper 已无需手工 tenant 条件，例外登记和测试齐全。
- [ ] TenantFilterGuard 和 73 条 ALLOWED_STATEMENTS 删除，或保留一个只验证“最终 SQL”的轻量架构测试；不得继续维护双份手工白名单。
- [ ] 临时兼容触发器、迁移辅助代码和过渡配置删除。
- [ ] 保留 RLS、角色、TenantLine、系统通道注册、共享目录注册和真 PG 测试。

---

## 13. 性能、观测与 SQL 计划

### 13.1 必测场景

对以下 SQL 在相同数据、相同参数、预热条件下比较改造前后：

1. KB 列表和分页 COUNT；
2. knowledge/chunks 按父键查询；
3. messages 按 session 游标分页；
4. memory item/vector 按 tenant + subject + model/dims；
5. embeddings BM25 和 halfvec topK；
6. DatabaseQueryTool 的 JOIN + COUNT。

执行 `EXPLAIN (ANALYZE, BUFFERS)`，保存计划。验收重点：

- 不新增大表无条件 Seq Scan；
- tenant_id 与现有业务键的索引顺序匹配；
- COUNT 与主查询条件一致；
- 近似向量检索没有因跨租户候选被过滤而异常少结果；
- 连接绑定每次新增 round-trip 的耗时有记录。

建议将核心查询 p95 回退超过 10% 或出现明显计划退化设为停止线；这是工程告警阈值，不是对所有数据规模的绝对性能承诺。若数据量太小，不得据此宣称生产性能已证明。

### 13.2 指标和日志

建议增加：

- tenant DB bind 成功/失败、耗时；
- missing/invalid tenant context 次数；
- system channel 按 purpose 的调用次数和耗时；
- 连接清理失败并强制关闭次数；
- TenantLine parse failure 按 Mapper statement 计数；
- RLS 错误类别和受影响表，不记录敏感行内容。

日志不得输出 API Key、token、明文向量或完整敏感 SQL。

---

## 14. 回退与事故处理

### 14.1 各阶段回退

| 阶段 | 回退方式 |
|---|---|
| expand 后、RLS 前 | 回滚应用；新增可空列和索引可保留，不需反向删列 |
| 上下文绑定后、RLS 前 | 回滚绑定/系统通道版本；数据库行为仍由旧手写条件维持 |
| RLS 已开、手写条件仍在 | 可关闭 TenantLine；RLS 问题由 owner 执行小迁移修策略，必要时受控禁用受影响表 RLS，旧手写条件继续兜底 |
| 手写条件已逐域删除 | 不能只关 TenantLine，否则应用层条件也没了。优先修插件/绑定；或回滚到恢复该域手写条件的完整应用版本 |
| 全局 system-only 策略异常 | 修复通道/策略，不把运行时账号切回 postgres/owner 作为“回退” |
| 数据回填异常 | 停止 enforce，保留 expand；根据批次日志重跑，不继续设 NOT NULL/开 RLS |

### 14.2 紧急禁用 RLS 的条件

只有明确的错误策略导致大面积不可用，且插件/手写条件仍能提供隔离时，才由变更负责人用 owner 在受控窗口禁用受影响表 RLS：

1. 记录表名、原因、开始时间、操作者；
2. 不同时关闭 TenantLine 和剩余手写条件；
3. 禁用期间加强审计，尽快修复并重新启用；
4. 已删除手写条件的域必须回滚应用或保留 TenantLine + 正确插件条件；
5. 绝不通过给 ragagent_app 加 BYPASSRLS、改超级用户或改表属主来回退。

### 14.3 数据回退

新增 5 列的 expand 可保留。若最终必须删除，另行评估旧版本兼容，不在事故中直接 DROP COLUMN。迁移前备份和恢复演练是 enforce 的强制前置条件。

---

## 15. 最终验收命令与证据

按仓库当前 CI 口径，至少执行：

```bash
bash scripts/run-guards.sh
mvn -B spotless:check
mvn -B verify
bash scripts/dev/ci-smoke.sh
```

同时：

- CI 的 ParadeDB 服务中执行全部版本化迁移和新增 RLS 反向探针；
- 明确设置 `ZZ_PG_JDBC` 及 owner/app/tool 三组测试账号；
- 测试汇总中 RLS/PG 用例不得 skipped；
- 现有 API/OpenAPI、工具 golden、SSE 契约和数据库录制回放不变，除非有单独批准的兼容说明；
- 附迁移前后每表计数、策略对账、角色属性、EXPLAIN 样本、性能对比和反向探针输出。

实施 Agent 最终报告必须列出：

1. 实际新增/修改的迁移版本；
2. 每域删除和保留的 SQL 条件清单；
3. 真 PG 测试类、执行条数、跳过条数；
4. 反向探针输出；
5. 回退点；
6. 未解决边界，尤其是 ES/Milvus、对象存储和任意 SQL 客户端。

---

## 16. 最容易实施错误的 15 条（交付前逐条自查）

- [ ] 没有用 owner/postgres 的业务查询冒充 RLS 验证。
- [ ] 没有 `OR tenant_id IS NULL` 的普通 tenant_api_keys 策略。
- [ ] 没有把 users.home 当成唯一租户归属。
- [ ] 没有把 skills 的平台内置 NULL 与平台 Key NULL 混为一谈。
- [ ] 没有让 models/mcp_services/custom_agents/skills 的内置行被普通等值注入隐藏。
- [ ] 共享目录读没有复用 system 通道。
- [ ] 没有把 `@IgnoreTenant` 实现成关闭所有安全或清空后不恢复。
- [ ] 不只测 SELECT；INSERT/UPDATE/DELETE、改 tenant_id 都测。
- [ ] 不只测事务；自动提交 JdbcTemplate、pgvector fallback 都测。
- [ ] 分页 COUNT、JOIN、UNION、CTE、子查询都有证据。
- [ ] 连接池复用和虚拟线程交错测试通过。
- [ ] embeddings/messages/spans/tag_relations/grants 五张无列表全部处理，无孤儿行被静默吞掉。
- [ ] 没有删除 KB scope、soft-delete、is_enabled、SqlGuard 危险函数检查。
- [ ] 没有宣称 ES/Milvus/对象存储受 PG RLS 保护。
- [ ] 没有用“文本中 tenant_id 还剩多少”替代架构和安全验收。

---

## 17. 最终架构判断

这项改造的价值不只是删除重复 SQL，而是把三种当前混在一起的概念分开：

1. **租户资源归属**：普通表由 TenantLine + RLS 默认处理；
2. **全局身份与系统动作**：users/auth_tokens/passports/system_settings 通过窄系统通道，数据库 system-only；
3. **共享目录与检索范围**：内置目录读、KB/知识/标签范围是业务语义，保留集中表达，不机械删除。

按本方案实施后，新增普通业务查询的默认状态应是“不写租户条件也安全”，新增系统通道则必须显式登记并通过数据库隔离测试。旧的“白名单记得够不够全”不再是主要防线，代码易读性和架构清晰度才能真正同时提升。
