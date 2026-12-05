# JobRunr 迁移台账（JR-0 盘点）

> 编制日期：2026-12-04（2026-12-05 回填执行状态）
> 方案依据：`blueprint-p0-p1-execution-plan-2026-12-04.md` §8（P1-2）
> 状态：**JR-0~JR-4 全部完成（2026-12-05）。** JR-1 关键结论：JobRunr OSS 不能加入 Spring 事务（Pro 功能），经用户拍板改为 outbox + JobRunr；执行记录见 §8~§10（本文件头部保留编制时点的历史状态行，以 §10 完成态为准）。

## 8. JR-1 执行结果（2026-12-05）

- **依赖**：`org.jobrunr:jobrunr-spring-boot-3-starter:9.0.1`；其 POM 依赖 `spring-boot-starter:3.5.16`，与仓内 Boot 同版；无 Jackson 冲突。
- **存储**：V3 `jobrunr_*` 5 张系统表（官方 v000~v017 最终 schema，`skip-create=true`）；分类新增 **S 类**（无 tenant_id、不挂 RLS），schema/租户/RLS/属主守卫同步；H2 `TestSchema` 加对照表。
- **同事务结论**：JobRunr OSS `DefaultSqlStorageProvider` 每次操作 `dataSource.getConnection()` + `Transaction.commit()`，不读 Spring 事务；官方文档亦把 Spring 事务集成列为 Pro。用户拍板 A：**V4 `job_outbox` + relay**。
- **outbox 基座**：V4 `job_outbox`（A 类租户表，RLS `tenant_isolation`）；`framework.task.JobOutboxWriter` 用 `JdbcTemplate` 加入调用方事务。H2 证明回滚双零/提交双行；真 PG `JobRunrStorageIT` 证明 V3/V4 schema、app 角色 DML、JobRunr 可 enqueue。
- **尚未接线**：outbox relay、JobRequestHandler/队列切换、删 Redis 队列族、dashboard/SystemController。当前 `jobrunr.background-job-server.enabled` 默认 false（生产开关 `JOBRUNR_WORKER_ENABLED`）。

JR-1 两个实现坑（已修）：v000 不能用全零 UUID（JobRunr 迁移锁哨兵）；`installedOn` 必须是过去的 `Instant`（未来时间会等待迁移锁超时）。

## 1. 现状：两套语义并存

本仓的“队列”不是一个东西，至少三层：

1. **框架传输基座** `com.ragagent.framework.task`：
   `TaskQueue` 契约 + `InProcessTaskQueue`（虚拟线程 + 退避）+ `RedisRetryingTaskQueue` /
   `RedisTaskQueueCore`（ZSET ready/proc、租约 180s、续期 60s、崩溃回收、Lua 原子认领、
   幂等键 SETNX）。**租约/重试/死信/幂等已经存在**，不是空白。
2. **域投递端口**：每个域保留自己的语义（延迟、TaskID 去重、超时、投递失败要抛），
   再按 `redis-enabled` 开关装配进程内或 Redis 实现。
3. **域状态机/运行时协调**：`WikiPendingQueue`（DB 待办行 FIFO/认领）与 `QaQueue`
   （有界请求队列 + 每用户限额 + 全局闸门）不是后台任务传输。

JobRunr 的增量价值是：**入队与业务写库同事务**、开箱的重试/失败列表/定时任务/管理面板、
统一存储。它不会自动提供本仓已有的 TaskID 去重语义（需用 JobRunr 的 job id/幂等设计映射）
和领域超时中断语义（需 handler 内实现）。

## 2. 队列类盘点（含计划外相邻类）

| # | 类 | 层 | 定性 | 处置 |
|---:|---|---|---|---|
| 1 | `framework.task.TaskQueue` | 框架 | 传输契约（name/start/stop/测试钩子） | 迁移后保留为**窄端口**或删除；由 JR-3 决定 |
| 2 | `framework.task.InProcessTaskQueue` | 框架 | 进程内传输 | 替身下沉 testFixtures（JR-3） |
| 3 | `framework.task.RedisRetryingTaskQueue` | 框架 | Redis 传输 + 重试循环 | 迁移完成后删除 |
| 4 | `framework.task.RedisTaskQueueCore` | 框架 | Redis 租约/回收/幂等基座 | 迁移完成后删除 |
| 5 | `datasource.domain.sync.DataSourceSyncTaskQueue` | 域端口 | 同步任务：确定性 TaskID 去重 + 重试 + 超时 | 切 JobRunr（job id = TaskID） |
| 6 | `datasource.task.InProcessDataSourceSyncTaskQueue` | 域实现 | 单实例传输 | 替身下沉 testFixtures |
| 7 | `datasource.task.RedisDataSourceSyncTaskQueue` | 域实现 | 跨实例传输 | 切 JobRunr 后删除 |
| 8 | `datasource.config.DataSourceTaskQueueWiring` | 装配 | `datasource.redis-enabled` 切 Redis 实现 | 切 JobRunr 后删除 |
| 9 | `knowledge.task.queue.ChunkExtractTaskQueue` | 域端口 | 分块抽取 fan-out（投递失败释放 finalizing 槽） | 切 JobRunr |
| 10 | `knowledge.task.queue.InProcessChunkExtractTaskQueue` | 域实现 | 单实例传输 | 替身下沉 |
| 11 | `knowledge.task.queue.RedisChunkExtractTaskQueue` | 域实现 | 跨实例传输 | 切 JobRunr 后删除 |
| 12 | `knowledge.task.queue.QuestionGenerationTaskQueue` | 域端口 | 问题生成批任务 | 切 JobRunr |
| 13 | `knowledge.task.queue.InProcessQuestionGenerationTaskQueue` | 域实现 | 单实例传输 | 替身下沉 |
| 14 | `knowledge.task.queue.RedisQuestionGenerationTaskQueue` | 域实现 | 跨实例传输 | 切 JobRunr 后删除 |
| 15 | `knowledge.task.queue.AbstractRedisKnowledgeTaskQueue` | 域基座 | 知识域 Redis 队列共用件 | 迁移完成后删除 |
| 16 | `knowledge.config.KnowledgeRedisWiring` | 装配 | 知识域 Redis 队列 Bean | 切 JobRunr 后删除 |
| 17 | `knowledge.wiki.repository.ingest.WikiIngestTaskQueue` | 域端口 | wiki ingest：延迟 30s + TaskID 合并 + 重试 + 超时 | 切 JobRunr |
| 18 | `knowledge.wiki.repository.ingest.InProcessWikiIngestTaskQueue` | 域实现 | 单实例传输 | 替身下沉 |
| 19 | `knowledge.wiki.repository.ingest.RedisWikiIngestTaskQueue` | 域实现 | 跨实例传输（含死信归档） | 切 JobRunr 后删除 |
| 20 | `knowledge.wiki.WikiRedisWiring` | 装配 | wiki Redis 队列 Bean | 切 JobRunr 后删除 |
| 21 | `memory.domain.extraction.MemoryExtractTaskQueue` | 域端口 | 蒸馏：延迟 + 重试 2 + 投递失败释放槽 | 切 JobRunr |
| 22 | `memory.runtime.InProcessMemoryExtractTaskQueue` | 域实现 | 单实例传输 | 替身下沉 |
| 23 | `memory.runtime.RedisMemoryExtractTaskQueue` | 域实现 | 跨实例传输 | 切 JobRunr 后删除 |
| 24 | `memory.runtime.MemoryTaskQueueWiring` | 装配 | `memory.redis-enabled` 切 Redis 实现 | 切 JobRunr 后删除 |
| 25 | `knowledge.wiki.service.ingest.WikiPendingQueue` | 域状态机 | DB `task_pending_ops` 的 FIFO 窥视/认领/删除、last-write-wins 去重 | **保留**（不是传输队列） |
| 26 | `channel.runtime.QaQueue` | 运行时协调 | 有界请求队列 + 每用户限额 + 全局并发闸门（RedisPort） | **保留**（不是后台任务） |
| 27 | `knowledge.task.ingest.KnowledgeProcessWorker` | 域 worker | 实现 `KnowledgeProcessingQueue`（名字像队列，实际是虚拟线程执行器 + 状态机 + 启动恢复） | **本批不动**；JobRunr 可作为后续统一候选 |

> 计划的“15 个队列类”与实测的差异：计划未计框架 4 类、`KnowledgeRedisWiring`/`WikiRedisWiring`、
> `KnowledgeProcessingQueue` 相邻类。本表按**证据完整**列 27 行，迁移靶子仍是计划的 Redis 任务队列族。

## 3. 入队点（证据）

| 入队点 | 目标端口 | 说明 |
|---|---|---|
| `KnowledgeFinalizingStage:248/278` | ChunkExtract / QuestionGeneration | post-process fan-out；失败释放 finalizing 槽 |
| `KnowledgeIngestAdapter:39`（由 DocumentImport/BatchOps/Move/File/Parse/MapperKnowledgeBridge 调用） | `KnowledgeProcessingQueue` | 知识解析主链的进程内 worker（状态机 + 启动恢复） |
| `WikiIngestFollowUpScheduler:69`、`WikiIngestEnqueuer:143/202/317/340/362/410`、`WikiIngestBatchHandler:415` | WikiIngestTaskQueue | 延迟触发、TaskID 合并、重试/死信 |
| `MemoryExtractionService:254` | MemoryExtractTaskQueue | 轮次结束延迟蒸馏；失败释放槽 |
| `DataSourceService:581`、`Scheduler:330` | DataSourceSyncTaskQueue | cron 绝对墙钟触发；TaskID 全局去重 |
| `ImTurnOrchestrator:274` | `QaQueue` | IM 轮次请求的运行时排队（保留） |

## 4. JobRunr 映射与必须保留的语义

| 现有语义 | JobRunr 映射 | 风险/验证点 |
|---|---|---|
| 后台任务入队 | `BackgroundJobScheduler.enqueue(...)` / `schedule(...)` | **同事务**要求 JobRunr 的存储连接加入当前 Spring 事务；JR-1 必须先 spike 证明 |
| 延迟投递（wiki 30s / memory ExtractDelay） | `schedule(Instant)` 或 `enqueue` + 延迟参数 | 需确认延迟任务在重启后仍在（SQL 存储应满足） |
| TaskID 去重 / 合并 | JobRunr job id（同一 id 重复入队的策略需实测）；或在 handler 内保留状态机 | **不能静默丢**：wiki 把重复入队当合并信号（返回 false），datasource 记为 canceled |
| 重试预算 + 退避 | `@Job(retries=...)` / `RetryFilter` | 重试次数/退避公式与现有 `RetryPolicy` 的差异要逐域对照 |
| 单次执行超时（datasource 30m / wiki 60m） | JobRunr 无内建中断超时；handler 内 `Future.get(timeout)` + 中断 | 平台差异必须写进 JR-2 |
| 死信/失败列表 | JobRunr 的失败列表/`JobStats`；wiki 现有死信归档表 | 死信归档行为可保留在失败回调 |
| 租约/崩溃回收/续期 | JobRunr SQL 存储的 worker 心跳/孤儿回收 | **替换掉自研 lease**；多实例行为需 IT |
| 幂等键（Redis SETNX） | job id 或业务侧幂等表 | 无 Redis 依赖后需要新的语义落点 |

## 5. JR-1 前置风险（未解决前不许动代码）

1. **同事务入队**：JobRunr 默认用独立连接提交任务；需要事务感知的 `DataSource`/`StorageProvider`
   包装，证明“业务行回滚 → jobrunr 行也回滚”。这是 P1-2 的核心验收，JR-1 先 spike。
2. **建表与租户红线**：默认 A（JobRunr 自建 `jobrunr_*` 表）必须在
   `tenant-table-classification` 登记系统表 + `TenantLine` ignoreTable 清单登记；
   漏登会因注入 `tenant_id` 立即炸（方案已标“第一坑”）。B（V3 增量迁移）涉及新增迁移文件，
   触发 §13 拍板项 3。
3. **Jackson 版本**：JobRunr 9.0.1 的 Jackson 与 Boot BOM 的 Jackson 2.21 需依赖树实测；
   有冲突先锁版本或排除传递。
4. **H2 单测面**：JobRunr SQL Storage 在 H2 的行为（建表/轮询线程/事务）需实测；
   JR-3 的端口 + 替身是兜底方案。

## 6. JR-3 测试面决定（草案）

- 保留 `TaskQueue` 作为域投递窄端口（或按域保留 5 个端口），主码只注册 JobRunr 实现；
- `InProcess*TaskQueue` ×5 迁 `src/testFixtures`，供 H2/无 PG 单测作替身；
- 主码队列类清零；若 JobRunr+H2 单测开销可接受，也可直接删替身（以 Surefire 时间实测决定）。

## 7. 结论

- JR-0 完成：27 个相关类的定性、入队点、映射与风险已落盘。
- JR-1 是**同事务 + 建表 + 租户登记**三件事的 spike 批；未通过前不进入 JR-2。
- 本批没有改任何队列代码。

## 9. JR-2 实施设计（2026-12-05 已完成）

> 完成状态：outbox relay + `OutboxJobRequestHandler` 已落；memory/chunk/question/wiki/datasource
> 五队列全部切 outbox → JobRunr；Redis/InProcess 队列族与框架 `RetryPolicy`/`RedisTaskQueueCore` 已删。
> outbox 状态机为 `pending → dispatched → sent/dead`（V5 `not_before`/`max_retries`/dedupe 唯一索引）。
> `SystemController` runtime 端点保持 Lite（无 asynq→JobRunr 等价映射）；dashboard 默认关闭。
> 验证：handler 2/2、真 PG `JobRunrStorageIT` 2/2（含 TaskID 去重/延迟）、五队列相关测试绿。

### 9.1 relay 与 handler

- **relay**：独立 Bean（`JobOutboxRelay`）：
  - 启动后 daemon 调度（1s）扫 `job_outbox status='pending'`（`TenantSystemScope` 下按 `created_at` 升序，limit 100）；
  - 每条经 `JobRequestScheduler.create(JobBuilder…withName/withLabels/withAmountOfRetries…)` 投 JobRunr，成功即 `status='dispatched'`（**sent/dead 由 worker 侧收口**）；
  - **enqueue 失败**才 `attempts+1, last_error`，attempts 超阈值置 `dead`（保留行供排查）；
  - 与业务提交解耦：业务只写 outbox；relay 是 at-least-once，handler 幂等。
- **handler**：单一 `OutboxJobRequestHandler implements JobRequestHandler<OutboxJobRequest>`：
  - `OutboxJobRequest` 字段 `outboxId/tenantId/jobType/payload/maxRetries`；
  - 首行 `TenantContext.set(tenantId, ...)`，finally `clear()`；
  - 成功 → `markSent`；**终态失败 → `markDead`（2026-12-05 修正：此前回 `pending` 会触发 relay 再入队、整个 JobRunr 生命周期重跑——maxRetries=3 时确定性失败任务最多执行 ~12 次、wiki 死信归档 3 行；重试预算已在 JobRunr 单轮内用完，轮间不再叠加）**；
  - 按 `jobType` 从注入的 `Map<String, OutboxTaskHandler>` 分派；未知类型记失败（不静默）。
- **生产开关**：`jobrunr.background-job-server.enabled=${JOBRUNR_WORKER_ENABLED:true}`（JR-2 起的默认值；测试档仍 false）。

### 9.2 队列映射（逐条切轨）

| 现队列 | outbox job_type | 触发点 | 必须保留 |
|---|---|---|---|
| `MemoryExtractTaskQueue` | `memory:extract` | `MemoryExtractionService:254`（延迟 `ExtractDelay`） | 延迟、失败释放槽、handler 幂等 |
| `ChunkExtractTaskQueue` | `knowledge:chunk-extract` | `KnowledgeFinalizingStage:248` | 失败释放 finalizing 槽；追踪载体续接 |
| `QuestionGenerationTaskQueue` | `knowledge:question-gen` | `KnowledgeFinalizingStage:278` | 批任务、追踪载体 |
| `WikiIngestTaskQueue` | `wiki:ingest` | `WikiIngestEnqueuer` / `FollowUpScheduler` / `BatchHandler` | 30s 延迟、TaskID 合并（outbox `dedupe_key` + pending 唯一）、60m/30m 超时、死信 |
| `DataSourceSyncTaskQueue` | `datasource:sync` | `DataSourceService:581` / `Scheduler:330` | TaskID 全局去重（dedupe_key）、重试预算、30m 超时、冲突记 canceled |

- `WikiPendingQueue` 与 `QaQueue` 保留（JR-0 已定性）。
- `KnowledgeProcessWorker`（进程内状态机 + 启动恢复）**本批不动**；后续可单独评估。

### 9.3 逐队列落地顺序与验证

1. **memory**（最小）：writer 入 outbox + memory handler；`MemoryExtractTaskQueue` 端口保留但实现改为 outbox 适配；删 `InProcess/RedisMemoryExtractTaskQueue`；跑 `MemoryExtractionService` 相关测试 + 一条“事务回滚 outbox 无行”用例。
2. **knowledge chunk/question**：两端口切 outbox；删两套 Redis/InProcess 实现与 `AbstractRedisKnowledgeTaskQueue`/`KnowledgeRedisWiring`；跑 finalizing/fan-out 测试。
3. **wiki**：`dedupe_key=TaskID`；relay 合并窗口；保留死信表；删 Wiki Redis/InProcess 与 `WikiRedisWiring`。
4. **datasource**：`dedupe_key=dssync:<ds>:<yyyyMMddHHmm>`；outbox 唯一约束/冲突映射为 `Outcome.TASK_ID_CONFLICT`；删 Redis/InProcess 与 wiring。
5. **系统面**：`SystemAdminController.runtime-queues/runtime-tasks` 数据源改 JobRunr `JobStats`（wire 形状零变化，无法等价字段置空登记）；dashboard 默认关闭（见 §10）。

### 9.4 测试与探针

- 业务事务回滚 → outbox 无行（H2 已有；各队列切换后复跑）。
- 同事务提交 → relay 投递 → JobRunr job 行存在 → handler 执行（真 PG IT，app 角色）。
- 租户：handler 内 `TenantContext` == 入队租户（去掉 set 必红）。
- 重试：handler 必抛 → JobRunr 重试计数；outbox attempts/last_error。
- 延迟/去重：wiki 同 TaskID 第二次入队不产生第二 job；datasource 冲突记 canceled。
- 删除 Redis 队列后：`rg 'Redis.*TaskQueue|AbstractRedisKnowledgeTaskQueue' backend` = 0；`InProcess*` 只剩 testFixtures。

### 9.5 停止条件

- JobRunr handler 无法在 worker 内恢复租户上下文（Spring/JobActivator 装配问题）→ 停在 relay 层上报；
- 某队列的合并/超时语义在 JobRunr 无等价且 handler 内无法补齐 → 单列该队列保留旧实现；
- H2/无 PG 测试面因 JobRunr 初始化不可用且端口替身无法覆盖 → 评估 testFixtures 方案的取舍后上报。

## 10. JR-4 运行时视图（已完成）

实现落点：`RuntimeJobViewService`（auth/system/service）投影 JobRunr 存储，
`SystemAdminController` 只编排；存储 Bean 不存在（测试档未启用 JobRunr）时退化为
`available=false` + 空列表。

### 10.1 概览映射（JobStats → queues）

JobRunr 没有 asynq 的多命名队列，概览返回**一个聚合行** `jobrunr`：

| 视图字段 | JobStats 来源 | 说明 |
|---|---|---|
| `pending` | enqueued + awaiting | AWAITING 并入待处理 |
| `active` | processing | |
| `scheduled` | scheduled | 待重试任务也落 SCHEDULED |
| `retry` | — | 无独立 retry 状态 → 0 |
| `archived` | failed | 终态失败（死信） |
| `completed` | succeeded | |
| `processed` / `failed` | allTimeSucceeded / failed | |
| `size` | total | |
| `latency_ms` / `memory_usage_bytes` | — | 无等价指标 → null |
| `timestamp` | stats.timeStamp | fallback now（epoch 秒） |

`pools`/`upstreamConcurrency` 等配置面字段保持原实现；`queues` 形状（`List<Object>`）
与 OpenAPI 快照零漂移。

### 10.2 任务页映射

仅 `queue=jobrunr` 读 JobRunr；其余历史 asynq 队列名保持 `available=false` 空页。

- 状态：ENQUEUED/AWAITING→pending、PROCESSING→active、SCHEDULED→scheduled、
  FAILED→archived、SUCCEEDED→completed；`retry` 无等价状态 → 空页。
- 分页：`OffsetBasedPageRequest(order=createdAt ASC)`；cursor 从请求参数读取但不进
  OpenAPI（`HttpServletRequest` 不参与契约导出），`nextCursor` 为 JobRunr 页串。
- 类型：relay 以 `withName(jobType)` 写入 job 名；旧 job 回退 `jobType:` 标签。
- 租户/去重键：relay 写 `tenant:<id>` 与 `dedupe:<key>` 标签（JobRunr 上限 3 个标签，
  第三槽只在有去重键时使用）。知识库/文档等引用不在 JobRunr 存储中 → null。

### 10.3 未接入

- 删除/取消/立即执行与清空死信仍返回 503：端点响应形状与前端契约未定，避免
  OpenAPI 漂移；JobRunr 的 `deletePermanently`/`deleteJobsPermanently` 可在后续单项接入。
- dashboard：`JOBRUNR_DASHBOARD_ENABLED=false`（admin 鉴权与 frame-ancestors 适配成本高，
  方案允许关闭+文档）。
