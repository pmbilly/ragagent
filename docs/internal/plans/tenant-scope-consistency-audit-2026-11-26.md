# P0：租户作用域一致性审计与修复清单

> 日期：2026-11-26  
> 状态：待实施  
> 执行对象：下一位实施 Agent  
> 前置文档：`tenant-plugin-rls-remediation-2026-11-26.md`、`tenant-plugin-rls-baseline-2026-11-26.md`  
> 触发背景：MCP 判定提交 `811639ca1` 仅做文档记录，没有修改业务代码。

## 0. 给实施者的结论先行

本批目标不是继续逐域删除 `tenant_id`，而是回答并修复一个更基础的问题：

> **每条数据库调用路径中，业务目标租户、`TenantContext`、TenantLine 注入值和 PostgreSQL `app.tenant_id` 是否一致？**

当前主配置默认 `ragagent.persistence.tenant-line=auto`。普通租户表上的手写条件不会被 TenantLine 当作“权威租户”：插件仍从 `TenantContext.currentTenantId()` 取值并追加条件。由此产生两类风险：

1. 显式参数为 A、上下文为 B：SQL 可能形成 `tenant_id = A AND tenant_id = B`，RLS 再按 B 过滤，表现为静默查空或写不中；
2. 后台/回调线程没有上下文：TenantLine 直接抛错；非 MyBatis 路径则可能以空 GUC 得到空集合。

因此，**保留手写条件并不等于后台路径已经兼容 TenantLine/RLS**。本批先修作用域，再做后续的可读性清理。

### 本批硬约束

1. 不以删除多少条 SQL 条件作为绩效或完成指标。
2. 不为了追求“自动注入”而把显式目标租户替换为请求头或任意外部输入。
3. 不把普通单租户后台操作改成 `SYSTEM`，不批量添加 `@IgnoreTenant`。
4. 不在 Repository、OAuth、worker 中分别手写 `SET app.tenant_id` / `set_config`。
5. 不假设 `TenantScope` 会重绑已经借出的事务连接；它只负责 Java `TenantContext` 的 replay/restore。
6. 不假设长连接、虚拟线程、线程池或回调会继承启动时的 ThreadLocal。
7. 不在本批删除共享目录条件、复合键字段、实体/DTO/任务载荷中的 tenant。
8. 不在本批删除 `TenantFilterGuard`、白名单，或修改全局 TenantLine 开关。
9. pgvector 与 `DatabaseQueryTool` 属下一阶段 P1，本批不顺带实施。
10. 如果实际代码与本清单的已核实入口不同，先更新入口清单；语义不明确时记录 `BLOCKED`，不得猜测。

---

## 1. 当前机制与必须维持的不变量

### 1.1 已核实的当前实现

- `TenantLineSqlHandler` 从 `TenantContext` 取正整数租户；缺失、0、负数会拒绝普通表自动注入。
- `TenantAwareDataSource` 在连接借出时写入 `app.tenant_id`，归还时清理并回读校验；清理失败会 abort 物理连接。
- `TenantDatabaseScope.NORMAL` 的数据库身份来自 `TenantContext`；无有效上下文时写入空串，不会自动变成全量。
- `TenantSystemScope` 只切换数据库身份，进入和退出都会触发事务连接 rebind；Java 身份不变。
- `TenantScope` / `TenantScopes` 负责 Java 上下文的捕获、切换和恢复，**没有普通租户切换后的数据库 rebind 语义**。
- `TenantLinePostgresCoexistenceTest` 已覆盖知识库 A/B 的 TenantLine 共存，但其默认 `postgres` 连接本身不能作为 RLS 有效性的证据；RLS 仍需非属主、非 `BYPASSRLS` 角色证明。

### 1.2 每条路径必须满足的不变量

对一次受控的单租户数据库操作，记：

- `T`：已经授权或从可信持久化行解析出的目标租户；
- `C`：`TenantContext.currentTenantId()`；
- `G`：实际连接上的 `current_setting('app.tenant_id', true)`。

则在数据库调用期间必须满足：

```text
T = C = G
T 为正整数
TenantDatabaseScope = NORMAL
```

对有意的系统通道：

```text
TenantDatabaseScope = SYSTEM
G = "system"
存在明确 purpose，并登记到 system-channels 清单
SYSTEM 不用于掩盖“忘记建立普通租户上下文”
```

退出作用域后还必须满足：

- 调用线程原有 `TenantContext` 完整恢复，包括 principal、role、userId、embedIdentity、requestId；
- 数据库作用域和已绑定事务连接恢复；
- 正常返回与异常返回都不能把执行租户泄漏给下一个任务；
- 连接归还后不得残留 `app.tenant_id`。

---

## 2. 范围与非目标

### 2.1 本批范围

按优先级审查以下调用面，而不是把 Mapper 文本出现次数当作调用面：

1. MCP 执行、OAuth token/client、metadata、工具审批及 refresh lease；
2. memory 的显式 `MemoryScope`、后台抽取/整理、客户记忆擦除；
3. channel 的启动、重连、选主、长连接回调与 Embed 路径；
4. customer 的宿主 SSO 建档、状态检查和档案读写；
5. auth 的平台 Key、租户 Key、跨空间管理与异步 last-used；
6. agentmanagement 的显式管理面、共享 Agent 执行租户及 403/404 语义；
7. 审计过程中新发现的、与上述入口同一调用链上的数据库访问。

### 2.2 非目标

- 不批量删除 MCP/memory/channel 等域的手写 tenant 谓词；
- 不重写 `SharedCatalogStatements` 的共享目录策略；
- 不迁移 users.home、认证协议、任务框架或向量引擎；
- 不改变 OAuth refresh lease CAS、工具审批、软删除等业务语义；
- 不借本批实施 P1 的 pgvector / DatabaseQueryTool 改造；
- 不承诺本批完成后所有显式 tenant 参数都可以删除。

---

## 3. 统一分类：按调用语义，不按 tenant 参数来源

每条调用路径必须归入且只能归入一个主分类；组合路径要拆成多个执行段。

| 分类 | 判定标准 | 本批动作 | 后续是否可删重复 WHERE |
|---|---|---|---|
| `SAME` | 目标租户恒等于当前上下文，且整个调用链已建立上下文 | 补证明测试，一般不改代码 | 后续 P2 可评估 |
| `SCOPED` | 操作只针对一个可信目标租户，但目标可能不同于原上下文，或运行于无上下文线程 | 在事务和连接建立之前进入目标 `TenantScope` | 作用域证明后可评估 |
| `SYSTEM` | 业务上确实需要跨租户发现、全局身份定位或平台管理 | 使用窄系统通道，保留人工范围与 purpose | 不走普通自动注入 |
| `SHARED` | 读取“本租户＋平台内置”共享目录 | 保留可见性条件与集中登记 | 不删 |
| `BLOCKED` | 目标租户来源、授权或事务边界无法确认 | 记录证据和未决问题，不改语义 | 不处理 |

### 特别说明

- “参数里带 tenantId”不是 `SCOPED` 的充分条件；必须证明它可信、已授权，并建立执行作用域。
- “认证前”不自动等于 `SYSTEM`：若可先通过全局窄查询定位身份，再得到目标租户，后续普通表操作仍应进入该租户作用域。
- “后台任务”不自动等于 `SYSTEM`：绝大多数后台任务只是 `SCOPED`。
- “跨租户管理”也不意味着整个 Service 都是 `SYSTEM`：应拆分“授权/定位”与“按目标租户执行”两段。

---

## 4. 正确使用现有作用域 API

### 4.1 请求异步派发：携带完整身份快照

适用于同一请求的 SSE、虚拟线程、executor、并行任务：

```java
TenantContextSnapshot snapshot = TenantContextSnapshot.capture();
executor.submit(TenantScope.callable(snapshot, () -> {
    // 数据库调用
    return result;
}));
```

需要更换执行租户但保留调用方身份时：

```java
TenantContextSnapshot execution = snapshot.withTenantId(targetTenantId);
TenantScope.run(execution, () -> {
    // 必须先完成 targetTenantId 的授权/可信来源校验
    // 必须在本作用域内创建事务、借出连接
});
```

`withTenantId` 只改变执行租户，保留 principal/role/userId；不得用它把调用方身份伪造成目标租户管理员。

### 4.2 后台单租户任务：先校验，再进入，再开事务

推荐结构：

```java
public void handle(ValidatedPayload payload) {
    long targetTenantId = payload.tenantId();
    if (targetTenantId <= 0) {
        throw new IllegalArgumentException("invalid tenant");
    }
    validatePayloadOwnership(payload, targetTenantId);

    TenantContextSnapshot execution = TenantContextSnapshot.capture()
            .withTenantId(targetTenantId);
    TenantScope.run(execution, () -> {
        // 在这里面才进入 @Transactional 方法或 TransactionTemplate
        transactionalWork(targetTenantId);
    });
}
```

示例中的 `transactionalWork` 必须实际经过 Spring 代理（例如另一个 Bean 的公共方法），或显式使用 `TransactionTemplate`；同类自调用不会开启代理事务。若外层方法已经带有 `@Transactional`，仅在方法内部再包一层 `TenantScope` 仍然不够，必须把作用域移到外层事务边界之前。

也可沿用现有 `TenantScopes.enter(targetTenantId)`，但必须先确认：

- `targetTenantId > 0`；
- 下游不依赖被该 API 清空的 principal/role/userId；
- 外层没有已借出的数据库连接；
- 任务载荷中的其他归属字段与该 tenant 一致。

**注意：`TenantScopes.enter(tenantId)` 对 `tenantId <= 0` 是不改动当前上下文，不是清空上下文。** 若外层已有租户 A，非法目标 0 可能意外沿用 A，因此不得在未校验时使用它。

### 4.3 事务与连接边界

首选修复方式是把作用域移动到事务之外：

```text
授权/可信行定位
→ 建立目标 TenantScope
→ 开启事务
→ 借出连接（TenantAwareDataSource 写入目标 GUC）
→ SQL
→ 提交/回滚
→ 恢复原 TenantContext
```

禁止未经专项设计就这样做：

```text
事务/连接已按租户 A 建立
→ 仅通过 TenantScope 改成租户 B
→ 假设同一连接已切到 B
```

当前普通 `TenantScope` 不会触发 `TenantDatabaseBinding.rebind()`。即使额外重绑，**同一事务前半段按 A、后半段按 B** 也有事务语义问题，本批不应采用中途换租户作为常规修复。

若某路径确实无法在事务前建立作用域，先登记 `BLOCKED`，单独提出框架级 normal-scope rebind 方案及嵌套恢复测试；不得在业务代码里直接执行 `set_config`。

### 4.4 有意的系统通道

仅用于真正的跨租户段：

```java
TenantSystemScope.run("明确且唯一的用途", () -> {
    // 最小化的跨租户定位/扫描
});
```

使用 `@IgnoreTenant` 时必须确认：

- 方法是 Spring 代理可拦截的 Bean 公共方法；
- 不存在自调用、private 调用或绕过代理；
- purpose 已登记到 `scripts/baselines/system-channels.json`；
- 系统段只读/写必要列，并尽快回到普通租户作用域。

---

## 5. 审计台账：一行代表一条调用路径

在 `docs/internal/plans/tenant-scope-consistency-evidence-2026-11-26.md` 建立证据台账；若执行环境要求只保留一个文档，也可把下表追加到本文件。

| 字段 | 必填内容 |
|---|---|
| ID | 如 `MCP-OAUTH-01` |
| 入口 | Controller / worker / scheduler / callback / 事件处理器 |
| 完整调用链 | 入口 → Service → Runtime/Repository → Mapper/JDBC |
| 触发线程 | 请求线程、虚拟线程、池化线程、长连接回调、启动线程 |
| 目标租户来源 | 已认证上下文、可信任务载荷、数据库行、渠道配置、平台授权 |
| 授权证据 | 为什么允许操作该目标租户 |
| 进入前 C/G | 原上下文与数据库 GUC；未知就写未知，不猜 |
| 事务/连接时点 | 建立 TenantScope 之前是否已开启事务或借连接 |
| 涉及语句 | 只列该路径实际触达的 Mapper 方法/JDBC，不做全域复制 |
| 分类 | SAME / SCOPED / SYSTEM / SHARED / BLOCKED |
| 当前结果 | 正常、查空、写不中、缺上下文异常、潜在越权、未验证 |
| 修复位置 | 尽量是应用边界，不是每个 Repository 方法 |
| 测试 | 单测、插件测试、真 PG 测试名称与结果 |
| 状态 | 待审 / 已证明 / 已修复 / BLOCKED |

### 审计纪律

1. 必须从入口跟到 SQL，不能只凭 Mapper 方法名下结论。
2. 必须列出所有 `startChannel`、OAuth refresh、异步 cleanup 等调用点，不能只审“正常请求路径”。
3. 涉及异步时，要审任务执行体，而不是只审任务提交体。
4. 涉及 `finally` 清理时，要确认清理仍在同一作用域内，例如 OAuth lease release。
5. 涉及长生命周期对象时，要审后续回调，不是构造时进入一次作用域就结束。
6. 未能执行真 PG 的路径不得标记“已证明 RLS 正确”。

---

## 6. 分域起始清单

以下入口已核实存在，但**除明确写成参考模式外，不代表已经判定安全或存在漏洞**。实施者要沿调用链补齐证据。

### 6.1 MCP：优先 OAuth 刷新与执行路径

起始入口：

- `McpOAuthSupportImpl.createRuntime(...)`
  - 经 `tenantIdOf(config)` 构造绑定 `(tenant, principal, service)` 的 `OAuthRuntime`；
  - 追踪 config 的来源，以及创建 runtime 时的 `TenantContext` 是否恒等于该 tenant。
- `OAuthRuntime.ensureFresh(...)`
  - 覆盖 token 读取、租约获取、刷新前重读、token 保存、永久失败删除；
  - `releaseLeaseQuietly(...)` 在 `finally` 中执行，必须仍处于同一个目标租户作用域。
- `McpOAuthRepository`
  - 覆盖 `findForPrincipal`、token 更新/删除、`tryAcquireLease`、`releaseLease`；
  - 不把 principal 显式参数误当成 TenantContext 的替代品。
- `McpMetadataRepository`
  - 覆盖按 tenant/service/principal 的读取、摘要列表、更新与并发冲突回读。
- `McpWiring` 进入的 MCP 执行路径与工具审批路径
  - 找到实际异步边界；只有在线程池订阅、事件通知等代码真正访问数据库时才纳入。

本域检查问题：

- [ ] runtime 绑定的 tenant 与调用时上下文是否可能不同？
- [ ] refresh 被上游 401 触发后，重试与清理是否仍在目标租户作用域？
- [ ] refresh lease 的 acquire/release 是否使用同一个 C/G？
- [ ] 后台轮询等待后重读是否丢失上下文？
- [ ] 保存 token、删除失效 client/token 是否可能因 A/B 条件叠加而写不中？
- [ ] 所有修复是否保持 refresh lease CAS 和失败分类不变？

明确不在本批修改：

- `McpServiceMapper` 的 4 条共享目录读；
- `updatePartial` / `softDelete` 的重复 tenant 条件只登记，不做可读性删除。

建议首个修复批次只选一条代表性路径：

```text
MCP 执行 → OAuthRuntime.ensureFresh
→ acquire lease → refresh/save → release lease
```

先为该路径建立可失败复现，再修作用域；不要一次改完 13 条 Mapper。

### 6.2 memory：修应用边界，不给 70 个 Repository 方法逐个包作用域

参考模式：

- `MemoryExtractionService.handle(...)` 已在任务入口按 payload tenant 进入 `TenantScopes`，再执行 `handleInScope`；
- 仍需验证 payload tenant 与 `MemoryScope` 一致、外层无预借连接、异步子任务继续显式传递上下文。

重点入口：

- `CustomerMemoryErasureAdapter.eraseAll(tenantId, customerId)`
  - 构造显式 `MemoryScope` 后调用 `repository.deleteAll`、embedding 删除和 topic 删除；
  - 追踪调用方是否已建立相同 tenant 的上下文，不能因三个操作都有显式 tenant 就判定安全。
- 工作区重置、记忆删除、整理/合并、过期处理、embedding 重建等显式 `MemoryScope` 入口；
- 所有队列 handler、虚拟线程和异步回调。

本域检查问题：

- [ ] `MemoryScope.tenantId()` 与当前 C/G 是否一致？
- [ ] 目标 tenant 是否来自可信客户/会话/任务行，而非任意请求参数？
- [ ] 同一用例中的 items、topics、embeddings、tombstones 是否处于同一作用域？
- [ ] 子任务是否再次显式捕获/恢复上下文？
- [ ] 异常后是否恢复原请求身份，且不会把目标 tenant 留在 worker 线程？

修复应尽量位于 `eraseAll`、worker handler、use-case service 等边界，不在 `MemoryRepository` 每个方法内部隐式切换租户。

### 6.3 channel：启动时建立一次作用域不等于运行时安全

参考模式：

- `ImChannelRuntime.loadAndStartChannels()` 已在系统发现后，按每个渠道 tenant 使用 `withTenantId` 执行 `startChannel`。

必须继续审查：

- `startChannel(...)` 的其他调用点，例如按需启动、配置刷新、选主/重连；
- 长连接 adapter 创建后发生的消息回调、异常回调、自动重连、停止与清理；
- Embed 渠道身份定位后，客户与会话数据库操作是否进入渠道所属 tenant；
- 调度线程执行任务时是否重新建立作用域。

本域检查问题：

- [ ] 每个 `startChannel` 调用点的目标 tenant 与 C/G 是否一致？
- [ ] 回调线程是否把 tenant 作为消息处理载荷的一部分显式传递？
- [ ] 选主成功后的启动、失败后的停止是否使用同一渠道 tenant？
- [ ] 长生命周期对象是否错误依赖构造线程的 ThreadLocal？
- [ ] 跨租户 `listEnabled` 是否仍限制在窄系统通道，未扩大到消息处理？

### 6.4 customer：区分全局 passport 定位与租户内 customer 操作

起始入口：

- `CustomerAccountService.ensure(tenantId, ...)`
  - `PassportRepository` 的全局身份定位已有系统通道；
  - 随后的 `CustomerRepository.findActive`、insert、update 是普通租户表操作，必须证明执行 tenant 等于渠道 tenant。
- `isActive(...)`、`findProfile(...)` 及并发唯一键冲突后的回读。

本域检查问题：

- [ ] tenant 是否来自已验证渠道，而非宿主请求自报？
- [ ] passport 系统段是否在 customer 操作前退出？
- [ ] customer 读写前是否建立目标 tenant 的 NORMAL 作用域？
- [ ] insert 冲突后的回读是否仍处于同一作用域？
- [ ] 是否保持停用客户 403、统一身份归一和并发建档语义？

不要为了消除缺上下文异常，把整个 `CustomerAccountService` 标成 `@IgnoreTenant`。

### 6.5 auth：只审目标租户执行段，不扩大全局身份通道

参考模式：

- `TenantAPIKeyService` 的 last-used 异步更新已区分租户 Key 与平台 Key：租户 Key 携带自身 tenant 快照，平台 Key 才进入窄系统通道。

重点检查：

- 平台 Key 管理选择目标租户前的授权；
- API Key 按 hash 定位后，后续租户资源访问是否进入 key.tenantId；
- 跨空间成员/邀请操作是否把“定位”与“执行”分开；
- 异步更新、启动迁移和清理的连接恢复。

本域检查问题：

- [ ] `canAccessAllTenants` / systemAdmin 等授权是否在使用目标 tenant 前完成？
- [ ] 全局 users/auth_tokens/passports 与租户表是否仍按各自语义处理？
- [ ] 是否避免把整个平台 Service 变成 SYSTEM？
- [ ] 异步任务是否恢复原调用方完整上下文？

### 6.6 agentmanagement：保留授权与共享执行语义

重点检查：

- 显式 `(id, tenant)` 查询所服务的 403/404 分歧，不能在作用域修复中意外改变；
- 共享 Agent 的 owner tenant / effective tenant 解析，参考 `QaTurnExecutor`、`QaTurnFinalizer` 的显式执行租户方式；
- 管理面跨空间操作与执行面模型/KB/MCP 解析是否使用同一个已授权 effective tenant；
- `custom_agents` 虽被归为共享目录表，但当前 `CustomAgentMapper` 的已核实读取是租户私有读；不得仅因表分类就盲目加入 `SharedCatalogStatements`。只有未来确实需要读取内置行时才增加登记和测试。

---

## 7. 可证伪测试要求

每个被修复的“路径模式”至少要有以下测试；同一模式的多条相似语句可以复用代表性测试，但必须说明覆盖范围。

### 7.1 Java 作用域单元测试

至少覆盖：

1. 无线程上下文、payload 带合法 tenant：任务体看到目标 tenant；
2. 原上下文为 A、目标为 B：授权后任务体看到 B，返回后恢复 A；
3. 异常返回：同样恢复 A；
4. principal/role/userId/embedIdentity/requestId：按设计保留或恢复，不被意外清空；
5. 非法 tenant（null/0/负数）、payload 与行 tenant 不一致：数据库访问前失败；
6. executor/虚拟线程：执行体而非提交体看到正确 tenant；
7. `finally` 清理：仍看到目标 tenant，退出后才恢复。

测试必须可证伪：去掉本次作用域修复后，关键用例应失败。仅 mock Mapper 返回成功、却不观察执行上下文，不算证明。

### 7.2 TenantLine 行为测试

对代表性显式 SQL 证明：

- C 与目标 tenant 一致时，重复条件不缩小合法结果；
- C 与目标 tenant 不一致时，修复前能复现查空/写不中或缺上下文异常；
- 修复后实际操作只落在目标 tenant；
- SYSTEM 段不被 TenantLine 改写，SHARED 段保持“本租户＋内置”可见性。

不要把 H2 `tenant-line=off` 的测试当成自动注入证据。

### 7.3 真 PostgreSQL 测试

每个新增修复批次至少一个真实应用路径用例，要求：

- `tenant-line=auto`；
- 使用 `TenantAwareDataSource`；
- 种子数据至少两个租户；
- 断言目标行可读/可写，另一租户行不可见且未被修改；
- 对后台入口从“无 TenantContext”开始；
- 对显式切换入口从“上下文 A、目标 B”开始，并验证恢复；
- 如宣称 RLS 兜底，则必须使用非属主、`NOSUPERUSER NOBYPASSRLS` 角色，或复用 `TenantRlsPolicyPostgresTest` 的 `SET ROLE` 证据链。

默认使用超级用户 `postgres` 的共存测试只能证明 TenantLine/业务结果，不能单独证明 RLS。不得为了测试方便在生产装配中跳过角色断言。

### 7.4 连接与恢复测试

对涉及事务或连接复用的修复，增加：

- 同一连接先用于 A、归还后再用于 B，无残留 tenant；
- 正常与异常退出后 GUC 恢复；
- 在作用域内首次借连接时，GUC 与目标 tenant 一致；
- 若存在预借连接的候选路径，测试必须先暴露问题，再决定如何移动事务边界。

---

## 8. 分批实施顺序

每批只处理一条调用链或一个高度相似的模式。不要把所有域的“作用域修复”做成一个大型提交。

| 批次 | 内容 | 完成条件 |
|---|---|---|
| P0-0 | 建立台账，补齐 MCP OAuth 代表性调用链 | 入口、授权、C/G、事务时点、分类和复现结果齐全；无业务代码改动 |
| P0-1 | MCP OAuth ensureFresh + lease 生命周期 | 可证伪单测＋真 PG A/B；refresh CAS 与失败语义不变 |
| P0-2 | MCP metadata/approval 中由同一执行入口触达的路径 | 每条分类；只修已证明的不一致，不批量删 SQL |
| P0-3 | memory 客户擦除与一个后台代表路径 | 多表操作同域、异常恢复、无上下文入口验证 |
| P0-4 | channel 启动外的重连/选主/回调代表路径 | 回调执行体建立作用域，启动系统通道不扩大 |
| P0-5 | customer/auth/agentmanagement 的已确认问题 | 授权、403/404、身份语义不变；无疑难问题则记录已证明 |
| P0-6 | 汇总裁决与 P1 交接 | 无“未分类高风险路径”；所有 BLOCKED 有责任边界与下一步 |

如果 P0-0 已能证明某候选没有 A/B 分离或异步问题，直接记录证据并跳过对应修复批，不为凑批次改代码。

---

## 9. 每批验收与回退

### 9.1 每批必须交付

- 更新后的调用路径台账；
- 修复前后的行为说明，区分“已复现”与“静态推断”；
- 新增/修改测试及结果；
- 真 PG 测试实际执行结果，不能用 H2 结果替代；
- 现有相关域定向测试；
- 按项目既有要求运行全量 verify、架构守卫和契约金片检查；
- 明确声明本批是否删除 SQL 条件。本批预期为 0；若非 0，必须单独说明理由。

文档中已有的全量测试数字只能作为历史记录，执行者必须重新运行后才能写成本批结果。

### 9.2 立即停止并登记 BLOCKED 的情况

- 无法证明目标 tenant 的可信来源或授权关系；
- 需要把普通单租户操作扩大成 SYSTEM 才能通过；
- 必须在已按 A 开启的事务中切到 B，且无法把作用域移到事务外；
- 需要改变 OAuth CAS、客户建档、共享 Agent、403/404 等业务契约；
- 真 PG 无法运行，或只能以超级用户得到所谓 RLS 证据；
- 发现实际跨租户读写，而不是单纯查空/写不中。

`BLOCKED` 不是默认收尾状态：已复现的跨租户读写、目标 tenant 不可信、授权关系不明或事务边界未解决的高风险路径，必须升级评审并完成处置，不能带着这些项宣布 P0 完成。只有不影响既有运行、且已有明确隔离边界的待决设计项，才可作为普通遗留交接。

### 9.3 回退

- 每批独立回退，不依赖后续批次；
- 回退优先恢复原调用边界和测试，不通过全局关闭 TenantLine/RLS 掩盖问题；
- 若生产出现紧急故障，全局开关降级属于独立运维决策，不作为本批默认回退方案。

---

## 10. P0 完成定义

只有同时满足以下条件，才能宣布 P0 完成：

- [ ] 第 2 节范围内的入口均有逐调用路径分类和证据；
- [ ] 所有 `SCOPED` 路径在数据库调用时满足 `T = C = G`；
- [ ] 所有异步/回调路径都在执行体建立上下文，不依赖线程继承；
- [ ] 所有被修复路径都有正常与异常恢复测试；
- [ ] 没有通过扩大 SYSTEM 通道解决普通租户问题；
- [ ] 没有把作用域包进大量 Repository 方法来掩盖应用边界缺失；
- [ ] 共享目录 4 条 MCP 读取保持原语义；
- [ ] OAuth lease、客户建档、渠道运行、授权和 403/404 契约无未评审变化；
- [ ] 本批未顺手删除手写 tenant 条件、Guard 或白名单；
- [ ] 剩余 `BLOCKED` 均有明确原因，且没有被计入“已证明安全”；
- [ ] P1 所需输入已列出：pgvector 两条查询路径、DatabaseQueryTool 工具角色与 SqlGuard 边界。

P0 的成功标准是：**高风险调用路径的租户执行语义可解释、可测试、可恢复。**

不是“所有域都保留”，也不是“所有重复条件都删完”。

---

## 11. 给 P1 的交接格式

P0 结束时为 P1 留下以下信息，不提前实施：

1. pgvector 调用入口及目标 tenant 来源；
2. 事务内 HNSW 与事务外 fallback 各自建立连接时的 C/G；
3. DatabaseQueryTool 的执行 DataSource、实际数据库角色、只读与超时配置；
4. 哪些 `SqlGuard` 条件属于租户隔离，哪些属于软删除、隐藏 KB、chunk enabled、知识范围或危险函数防护；
5. 仍存在的非 MyBatis 数据库访问清单；
6. 可在非属主 app/tool 角色下复用的真 PG 测试基座。

P1 仍应统一使用租户感知 DataSource；不得把本批修复演变成各 Repository 自己设置 `app.tenant_id`。
