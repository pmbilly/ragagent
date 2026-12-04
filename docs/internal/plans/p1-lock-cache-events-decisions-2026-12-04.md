# P1-4 锁 / 缓存 / 事件选型决策（ADR 三则）

> 编制日期：2026-12-05
> 依据：`blueprint-p0-p1-execution-plan-2026-12-04.md` §11
> 性质：证据 + 决策批；本文件只登记偏离与重评条件，不改代码。

## ADR-LK-0：分布式锁继续用自研，不引入 Redisson

**背景**：仓内有 9 个锁相关类型——`framework.concurrent.RedisDistributedLock`、`DistributedLock`、
`RedisWikiFinalizeLock`/`InProcessWikiFinalizeLock`、`RedisWikiSlugLock`/`InProcessWikiSlugLock`、
`WikiFinalizeLock`/`WikiSlugLock`、`MemorySubjectLock`/`MemoryLockedOperations`。
自研实现已含互斥、租约/续期、`fail-open` 降级（Redis 故障时按单实例语义继续）与测试
（`RedisDistributedLockTest` 等 3 个）。

**决策**：不引入 Redisson。理由：

1. 收益（注解化、watchdog、可重入规范）对当前 9 个落点的边际价值低——它们都是“短临界区 + 单键锁”，
   没有可重入/公平锁/多锁联合需求。
2. 代价是替换 9 类 + 全部调用点 + 新增依赖 + 行为回归验证；Redisson 的 watchdog 与现有
   lease 语义需要重新对齐，失败模式（Redis 故障）也要重新定义。
3. `sa-token-redis-jackson`（若 P1-1 GO）与 Redisson 不捆绑，本偏离独立成立。

**重评触发**：出现可重入/公平锁/多键联合锁的真实需求，或自研锁在 >2 副本下出现租约续期缺陷。

## ADR-CA-0：两级缓存不立项（当前无 Caffeine）

**背景**：`rg Caffeine backend --type java` = **0 命中**；现有“缓存”是租户/请求级客户端注册表
（模型/向量库/存储后端按租户 + 配置版本缓存），不是跨副本共享的热点数据缓存。
多副本部署后的热路径 RTT 与一致性缺陷没有实测证据。

**决策**：不引入 Caffeine/两级缓存，不新建缓存层。租户级注册表按现有生命周期（配置版本变更即失效）
继续；若将来做多副本共享缓存，必须先证明“数据库/远端调用是热路径瓶颈”且有失效协议。

**重评触发**：多副本部署后热路径 P95/RTT 实测超阈值，或出现跨副本一致性缺陷（配置版本漂移）。

## ADR-EV-0：暂不引入 Modulith events / 事务事件总线

**背景**：
- 主码 `afterCommit` 落点 2 处（`KnowledgeRecycleService` 恢复点、`KnowledgeFileService` 向量索引更新），
  已是正确的“提交后外部效果”形态；`TenantAwareDataSource` 的 `TransactionSynchronizationManager`
  只用于连接清理，不是事件。
- 当前没有“域反应型”事件的消费场景清单；P1-2 的 outbox 已覆盖**任务型**提交后动作的可靠投递。
- BM 批已排除 `spring-modulith-events-*` 工件；不引入事件工件可避免与 JDBC outbox 双轨。

**决策**：维持排除令，不引入 Modulith events / 自研事务事件总线。事务内的外部调用若被发现，
按“最多修 2 个最重用例”处理（改 afterCommit 或经 outbox 任务化），其余登记另立项。

**重评触发**：出现 ≥2 个真实“提交后域反应”用例（如审计/通知/记忆抽取由多个域共同消费），
且 outbox 的任务化表达不自然。

## 附：本批核验

| 项 | 命令/证据 | 结果 |
|---|---|---|
| Caffeine | `rg Caffeine backend --type java` | 0 |
| afterCommit | `rg 'AFTER_COMMIT\|TransactionSynchronization\|afterCommit' backend/*/src/main/java` | 2 处业务落点 + 1 处连接清理 |
| 锁类 | `rg -l 'class .*Lock\|interface .*Lock'` | 9 类 + 3 个既有测试 |
| 事件工件 | `pom.xml` / 依赖树 | 无 `spring-modulith-events-*` |