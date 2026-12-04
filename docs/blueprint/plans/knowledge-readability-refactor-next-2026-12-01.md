# knowledge 可读性重构实施评估与进一步优化方案

> **历史快照**：本文记录当时的设计/执行计划，其中的路径、数字与状态不保证与当前代码一致；当前事实以 README、`docs/architecture/` 与代码为准。

> 日期：2026-12-01  
> 评估对象：当前工作区中的完整实现（包括已暂存、未暂存和未跟踪文件）  
> 前序方案：`docs/blueprint/plans/knowledge-readability-refactor-2026-12-01.md`  
> 本文用途：先给出代码级实施评估，再提供可交给后续维护者直接执行的 N0～N6 方案  
> 当前文档只提出后续方案，不要求继续机械拆类，也不授权放宽架构守卫

---

## 0. 执行摘要

### 0.1 总体结论

本轮重构方向正确，主要入口的可读性已有实质改善：

- `KnowledgeBaseService`、`KnowledgeService` 两个旧门面已经删除，主代码引用清零；
- KB 创建/查询/绑定和文档创建/查询已经拆成可直接理解的用例服务；
- 复合 `KnowledgeCatalogPort` 已删除，跨域消费方改为依赖窄端口；
- 入库状态转换已经收口到 `IngestStateMachine`；
- `SpanRecorder` 已成为领域端口，技术实现与领域契约分离；
- FAQ 导入已拆出受理、执行、校验、批次和进度更新职责，消除了父服务 `this` 回引；
- 定向测试、架构守卫和全量 `clean verify` 均通过。

但当前状态应判定为“主干重构有效，尚有行为缺口和复杂度转移”，而不是完全收官。后续优先级不是继续按行数拆文件，而是：

1. **先修 FAQ 异常终态与 running 锁释放缺口**；
2. **拆除 `KnowledgeCatalogAdapter` 聚合实现和 `KnowledgeController` 多资源聚合**；
3. **消除 session 消费方因窄端口迁移产生的构造器参数膨胀**；
4. **再继续拆 FAQ 校验/收尾和 Span 技术实现内部职责**；
5. 对 Worker 双读等待确认问题先补复现测试，不凭猜测改并发语义。

### 0.2 最重要的三个判断

#### 判断一：全量测试通过不代表 FAQ 所有异常路径已经收口

`FaqImportExecutionService` 当前仍存在只记日志、直接返回的路径：

- KB 校验抛出 `BizException`；
- 文档不存在、跨租户、跨 KB 或类型不是 FAQ；
- 未预期 `RuntimeException` 逃到最外层。

这些路径没有统一写 `failed`，也没有释放当前任务的 running 锁。现有新增测试只覆盖 dry-run 成功和批次失败，因此全量测试通过并未否定这一结论。

该问题属于原实现遗留的行为缺口，不应误称为本轮新引入的回归；但它意味着 K8 的“执行面统一收口”尚未达到完成标准。

#### 判断二：窄端口方向正确，但部分复杂度只是转移到了构造器

`KnowledgeCatalogAdapter` 仍同时实现 7 个端口、持有 11 个构造器依赖；多个 session 消费方在复合端口删除后出现 9～13 参构造器。参数守卫通过，是因为这些签名已经登记进基线，不等于设计目标已经完全实现。

后续应删除本轮新增的参数基线条目，而不是继续放宽阈值或把参数简单装进无语义的容器。

#### 判断三：大文件治理应聚焦真正的职责聚集

仍需继续处理的核心类是：

- `KnowledgeCatalogAdapter`：358 行、11 个依赖、实现 7 个端口；
- `FaqImportValidator`：551 行，同时负责索引加载、标准问/相似问/反例冲突和 merge 后校验；
- `FaqImportBatchService`：301 行、9 个依赖，同时负责批次写入、CSV 和结果落库；
- `IngestSpanRecorder`：612 行，`beginStage` 约 89 行，仍混合 attempt、stage、subspan、终态和行构造。

`KnowledgeSummaryService`、`ChunkQuestionService` 等虽然更大，但不属于本轮因果链，不应只因行数被机械纳入。

---

## 1. 已验证事实与验收结果

### 1.1 K0～K8 完成度评估

| 前序任务 | 评估 | 已确认结果 | 未完成或需收紧之处 |
|---|---|---|---|
| K0 基线与行为保护 | 基本完成 | 契约测试、状态机测试、Span 测试、FAQ 执行测试和静态守卫已建立并通过 | 新增参数基线需要在后续设计中删除；13 个 JSON 无命中旧锚需按来源清理 |
| K1 KB 内部职责拆分 | 完成 | Command 261 行、Query 302 行、Binding 207 行、Compatibility 63 行 | Query 可在实际变更触发时再优化，不单列本轮任务 |
| K2 KB 调用方迁移与门面删除 | 完成 | `KnowledgeBaseService` 已删除，主代码引用为零 | 无 |
| K3 文档创建/查询拆分 | 完成 | `DocumentImportService` 292 行，`DocumentQueryService` 87 行 | 无 |
| 文档调用方迁移与旧门面删除 | 完成 | `KnowledgeService` 已删除，控制器和装配配置直接使用新服务 | 无 |
| K5 Catalog 与公开 API 清理 | 部分完成 | 复合端口删除；消费方使用 7 个窄端口；SQL 已归入 `KnowledgeRepository`；Adapter 不再直接处理 Wrapper/JDBC/Files | Adapter 仍是 7 端口聚合实现；多个消费方和控制器出现高参数构造器 |
| K6 入库状态机 | 基本完成 | `IngestStateMachine` 97 行，Worker 177 行，`IngestStateRepository` 只由状态机使用 | Worker 二次读取是待复现疑点，不作为已确认 bug |
| K7 Span 拆分 | 部分完成 | 领域端口、树依赖和心跳职责已分离，新增测试有效 | 技术实现仍 612 行，阶段开启和通用 span 生命周期仍聚集 |
| K8 FAQ 导入拆分 | 部分完成 | 受理/执行/校验/批次/进度职责已拆，父服务回引和手工 `new` 已消除 | 三类异常路径未统一落终态；校验与批次职责仍过大 |

### 1.2 已执行验证

#### 定向测试

执行：

```bash
mvn -pl backend/app -am test \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='KnowledgeContractTest,KnowledgeBaseEnsureDefaultsTest,KnowledgeFileServicePostCommitTest,KnowledgeParseServiceReparseOverridesTest,IngestStateGenerationTest,KnowledgeProcessWorkerTenantScopeTest,KnowledgeProcessWorkerImageWiringTest,KnowledgeFinalizeAdapterTest,FaqContractTest,FaqImportExecutionServiceTest,KnowledgeSpanRepositoryTest,IngestSpanRecorderTest,IngestSpanTreeTest,SpanHeartbeatTest,ArchitectureRulesTest,PackageRestructureBoundaryTest,ContractBoundaryRulesTest'
```

结果：app 实际运行 **97 个测试，0 失败、0 错误、0 跳过**，Reactor 所有相关模块 SUCCESS。

说明：首次定向命令因为 framework 模块没有匹配测试而报 `No tests matching pattern ... were executed`，添加 `-Dsurefire.failIfNoSpecifiedTests=false` 后正常执行。这不是代码测试失败。

#### 全量验收

执行：

```bash
mvn -B clean verify
```

结果：

- **BUILD SUCCESS**；
- app 模块 **4603 个测试，0 失败、0 错误、0 跳过**；
- parent、framework、model-runtime、retrieval-engine、agent-engine、app 全部 SUCCESS；
- Checkstyle 0 violations；
- 总耗时约 7 分 59 秒。

构建日志中的部分 ERROR/WARN 是测试主动构造的降级、重复注册、检索失败等场景，对应测试均通过，不能仅凭日志级别判为失败。

构建同时提示 8083 上的开发服务仍使用旧 jar 快照。若后续需要手工页面或接口验证，应按项目既有方式重启开发服务；本评估未重启任何服务。

#### 静态守卫

以下命令均通过：

```bash
python3 scripts/checks/check-package-cycles.py
python3 scripts/checks/check-package-size.py
python3 scripts/checks/check-json-key-case.py
python3 scripts/checks/check-file-size.py
python3 scripts/checks/check-method-length.py
python3 scripts/checks/check-parameter-count.py
```

关键结果：

- 新增包环 0，包级 SCC 4 组与基线相同；
- L2→L3 新增依赖 0；
- 大文件 37 个，≥800 行文件 0；
- 159 个长方法、80 个高参数签名均在已登记基线内；
- JSON 基线 370 条，报告 13 个无命中旧锚可清理；
- `git diff --check` 通过。

### 1.3 交付变更集风险

评估时的状态统计显示：

- staged entries：151；
- worktree entries：147；
- untracked entries：16。

旧类删除/重命名已进入暂存区，但大量实现修改未暂存，新服务仍未跟踪。**不能只提交当前暂存区，也不能用不会纳入未跟踪文件的 `git commit -a` 代替完整审查。** 否则极易得到“旧门面已删除，新实现未提交”的不完整提交。

本评估没有替实施者暂存、提交、清理或回退任何文件。

---

## 2. 后续实施的总约束

### 2.1 行为不变量

除 N1 明确修复“失败后不落 failed、不释放锁”的缺口外，后续任务均应保持：

- REST 路径、HTTP 方法、状态码、请求/响应字段和 JSON key 不变；
- 权限检查、租户隔离、404/403/409 语义和特殊错误信封不变；
- DB 表、Redis key、running 锁字段和进度结构不变；
- 入库状态机、attempt/generation 判取代规则不变；
- FAQ append/replace、merge、partial failure、dry-run 语义不变；
- Span best-effort、失败级联、重入复用 span_id、名称截断和 duration 语义不变；
- 跨域依赖仍由 `knowledge.api` 窄端口承载，不恢复复合 `KnowledgeCatalogPort`。

### 2.2 明确禁止

- 禁止使用 `@Lazy`、bean-name 依赖、`ApplicationContext.getBean` 或字段注入掩盖依赖问题；
- 禁止恢复 KB/Document 旧门面或新增跨域复合门面；
- 禁止只把构造器参数装进无语义 `Context`/`Params` 对象来规避参数守卫；
- 禁止为通过检查而增加参数、文件行数或方法长度基线；
- 禁止批量刷新与本任务无关的基线；
- 禁止更换 FAQ/ingest 队列、引入 JobRunr 或新的外部队列；
- 禁止在 N2～N5 顺手改变业务规则、存储结构或异步模型；
- 禁止用 `git reset --hard`、整目录覆盖等方式回退混合工作区。

### 2.3 协作者的判定标准

新增协作者必须实际拥有一组内聚方法，而不是只持有依赖。优先顺序：

1. 按业务职责拆实现；
2. 复用已有的内聚协作者；
3. 在确有需要时引入 Spring 装配，消除手工 `new`；
4. 保持公开端口方法签名不变。

“每个类只有一个方法”不是目标；“每个构造器小于等于 7 参”也不能单独证明设计合理。

---

## 3. 任务顺序与依赖

| 顺序 | 任务 | 优先级 | 类型 | 前置 |
|---|---|---:|---|---|
| N0 | 交付完整性与验收收口 | P0 | 交付保护 | 无 |
| N1 | FAQ 全异常路径终态收口 | P0 | 行为修复 | N0 |
| N2 | Catalog 与 KB 控制器去聚合 | P1 | 架构清晰度 | N1 |
| N3 | session 消费方去参数膨胀 | P1 | 依赖与装配清晰度 | N2 |
| N4 | FAQ 校验与批次职责继续拆分 | P1/P2 | 可读性 | N1，建议在 N3 后 |
| N5 | SpanRecorder 内部拆分 | P2 | 可读性 | N0，可独立于 N2～N4 |
| N6 | 触发型优化与待确认疑点 | 按需 | 小步治理 | 有测试或实际变更触发 |

N1 和 N2～N5 应形成独立、可审查的变更单元。不要把所有后续任务一次性混入同一个提交。

---

## N0：交付完整性与验收收口

### 目标

保证前序重构以完整变更集交付，避免测试运行在工作区完整代码上、提交却只包含部分文件的情况。

### 实施步骤

1. 分别列出三类文件，不只看 `git status` 的汇总颜色：

   ```bash
   git diff --cached --name-status
   git diff --name-status
   git ls-files --others --exclude-standard
   ```

2. 将三份清单与本重构预期文件逐一核对，尤其确认：
   - 两个旧门面删除与所有调用方修改同时交付；
   - 所有新服务、端口、状态机、Span 和 FAQ 新类同时交付；
   - 新测试与对应实现同时交付；
   - 基线文件只包含经人工确认的变更。
3. 检查暂存区和工作区空白错误：

   ```bash
   git diff --cached --check
   git diff --check
   ```

4. 修正 `ArchitectureRulesTest` 的 A19 注释：注释仍写“6 个类”，当前实际基线只剩 `FaqGuard`、`ConnectorHttpWiring` 两个。只改注释，不放宽规则。
5. 处理 `check-json-key-case.py` 报告的 13 个无命中旧锚：
   - 只删除能够明确对应本次重命名/迁移的旧锚；
   - 仍有运行时代码或兼容报文使用的 key 不得删除；
   - 清理后重跑脚本。
6. 单独复核 `file-size.baseline.json` 中 `AgentStreamBridge` 671→680 的来源。它与本重构无直接关系，不得夹带刷新，也不得擅自回退用户修改。
7. 记录本评估已经完成的全量验收。N0 之后若发生任何代码变化，最终仍需重新执行 `mvn -B clean verify`。

### 完成标准

- 完整文件清单经过人工核对，不存在只提交暂存区的风险；
- 新增源码和测试均纳入交付集合；
- 两个 diff check 通过；
- 注释与实际基线一致；
- 无无关基线变更。

### 回退点

N0 只整理交付和注释/失效锚点。若无法确认某个基线条目的来源，保留该条目并在实施报告中标记，不要猜测删除。

---

## N1：FAQ 全异常路径终态收口

### 目标

任何已经进入异步执行的 FAQ 导入任务，只要未成功完成，就必须形成可查询的 `failed` 终态，并只释放属于当前任务的 running 锁。

### 已确认问题位置

`backend/app/src/main/java/com/ragagent/knowledge/service/faq/FaqImportExecutionService.java`：

- 66～73 行：最外层 `RuntimeException` 只记录日志；
- 81～84 行：KB 校验失败后直接 return；
- 86～92 行：文档缺失或归属校验失败后直接 return；
- 229～235 行：现有 `markImportFailed` 已展示正确方向：写 failed、更新时间、条件清 running。

现有 `FaqImportExecutionServiceTest` 只覆盖：

- dry-run 成功；
- `FaqImportBatchFailure` 批次失败。

### 实施原则

1. **统一终态出口**：成功只走 completed 收口，失败只走 failed 收口；禁止新增第三个只记日志的出口。
2. **使用最新进度**：外层异常收口先读取 `taskStore.getProgress(job.taskId())`，不得用早先局部变量覆盖校验阶段已经写入的失败条目、merge 信息和计数。
3. **提供安全 fallback**：进度存储返回 null 时，根据 `FaqImportJob` 构造最小进度，至少保留 taskId、kbId、knowledgeId、total、dryRun、createdAt 等身份信息，再写 failed，不能因 progress 为 null 再次崩溃。
4. **保留租户上下文到失败收口结束**：建议让最外层 `processImport` 统一拥有 `TenantContext.set`/`clear`，内层不提前清理，确保外层异常处理仍能在正确上下文执行。
5. **条件释放锁**：只能调用 `clearRunningInfoIfMatches(kbId, taskId, instanceId, enqueuedAt)`，不得增加无条件 clear。
6. **避免终态互相覆盖**：
   - 失败后不得继续执行 `finalizeImport` 再写 completed；
   - 已成功发布 completed 后，清锁异常不得把业务成功任务改写为 failed；
   - 同一执行路径只执行一次终态发布和一次条件清锁。
7. **保留原异常上下文**：日志记录原始异常；返回给进度查询的 error 使用稳定、非空的业务文案，不把堆栈写入进度。
8. **不改变重试模型**：仍是失败直落终态，不增加 retry/backoff。

### 推荐实施步骤

1. 先为下列路径补失败测试，确认当前实现无法全部通过。
2. 提取一个执行服务内部使用的“读取最新进度或构造 fallback”方法。
3. 将 KB 校验和文档归属两个提前 return 改为 failed 收口后 return。
4. 将最外层未预期异常接入同一个 failed 收口。
5. 检查 `finalizeImport` 的 completed 发布时机，避免在结果落库、replace 清理等收尾步骤之前提前暴露成功终态。
6. 保留现有 `FaqImportBatchFailure` 中携带最新进度的语义；外层兜底不能覆盖它提供的更准确错误。
7. 运行定向测试并检查每一条路径的清锁次数与参数。

### 必补测试

在 `FaqImportExecutionServiceTest` 或同包新测试中覆盖：

1. `validateFAQKnowledgeBase` 抛 `BizException`：最终 failed、error 非空、条件清锁一次、不进入 validator/batch。
2. 文档为 null：最终 failed 并清锁。
3. 文档租户不匹配、KB 不匹配、类型不匹配：分别验证 failed 并清锁。
4. validator 抛未预期异常：最终 failed 并清锁，且不调用 completed 收尾。
5. validator 已写入部分失败进度后抛异常：最终 failed 仍保留最新 failedEntries/计数，证明没有使用旧快照覆盖。
6. `taskStore.getProgress` 返回 null 的异常兜底：仍能生成 identity 正确的 failed 进度，不发生 NPE。
7. CSV 生成、结果落库或其他 finalize 协作者抛异常：最终 failed 并清锁，不出现最后一条进度为 completed。
8. 已发布 completed 后的清锁异常：若实现允许该异常向上传播，不得把 completed 改成 failed。
9. 所有异常路径结束后 `TenantContext` 均清理。
10. 保留并通过现有 dry-run 和批次失败测试。

### 定向验证

```bash
mvn -pl backend/app -am test \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='FaqContractTest,FaqImportExecutionServiceTest'
```

### 完成标准

- 上述失败路径全部可查询到 failed，error 非空；
- 所有路径只按任务持有信息条件清锁；
- 没有 failed 后 completed 或 completed 后 failed 的覆盖；
- dry-run、append/replace 和批次失败原行为不变；
- 定向测试及全量测试通过。

### 回退点

N1 单独提交。若出现问题，优先小步前修；必须回退时只回退 N1，不夹带 N2 以后的结构变更。

---

## N2：Catalog 与 KB 控制器去聚合

### 目标

保留 7 个窄端口及其方法签名，将域侧实现从“一个类实现所有端口”改成按能力对齐的适配器；同时把 KB 文档主控制器按路由职责拆开，删除 11 参构造器基线。

### N2-A：拆分 KnowledgeCatalogAdapter

#### 当前问题

`KnowledgeCatalogAdapter` 同时实现：

- `KnowledgeEntryReadPort`；
- `ChunkFaqReadPort`；
- `KnowledgeBaseReadPort`；
- `KnowledgeBaseWritePort`；
- `KnowledgeIngestLookupPort`；
- `KnowledgeContentWritePort`；
- `KnowledgeDeletePort`。

这使消费方虽然已经面向窄接口编程，域侧仍然必须构造一个 11 依赖的聚合对象，测试也无法只装配目标能力。

#### 推荐结构

在 `knowledge.adapter` 中按现有端口一一拆为 7 个适配器：

| 新适配器 | 实现端口 | 主要协作者 |
|---|---|---|
| `KnowledgeEntryReadAdapter` | `KnowledgeEntryReadPort` | `DocumentQueryService`、`KnowledgeTagRepository` |
| `ChunkFaqReadAdapter` | `ChunkFaqReadPort` | `ChunkRepository`、`FaqEntryQueryService` |
| `KnowledgeBaseReadAdapter` | `KnowledgeBaseReadPort` | `KnowledgeBaseQueryService` |
| `KnowledgeBaseWriteAdapter` | `KnowledgeBaseWritePort` | `KnowledgeBaseCommandService` 及该端口实际需要的仓储 |
| `KnowledgeIngestLookupAdapter` | `KnowledgeIngestLookupPort` | KB 查询与 `KnowledgeRepository` |
| `KnowledgeContentWriteAdapter` | `KnowledgeContentWritePort` | 文档创建、文件存储及该端口实际需要的标签/仓储协作者 |
| `KnowledgeDeleteAdapter` | `KnowledgeDeletePort` | `KnowledgeRecycleService`、`KnowledgeRepository` |

具体依赖以 7 个接口的方法清单为准，不为了完全复刻上表而增加无用依赖。

#### 实施步骤

1. 读取 7 个端口接口，列“接口方法→当前 Adapter 方法→实际使用字段”的映射。
2. 先迁纯读端口，再迁 KB 写、ingest、content 和 delete；每次迁移保持方法体逐字等价。
3. 将 `toFaqEntryView`、`metadataNode`、`tagView` 等转换逻辑放到唯一实际使用它的适配器或明确的视图转换类中，不复制多份。
4. 删除旧 `KnowledgeCatalogAdapter`，不保留转发壳。
5. 搜索并清除主代码引用，更新受影响的 Spring 装配测试。
6. 参数基线处理：
   - 删除 `KnowledgeCatalogAdapter#KnowledgeCatalogAdapter` 11 参条目；
   - `listKnowledge`、`listFaqEntries`、`listPagedChunksByKnowledgeId` 等存量高参数方法若只是换类，允许做**同参数数换锚**，不得借换锚增加参数数或总数。

### N2-B：拆分 KnowledgeController

#### 推荐职责

保留 `KnowledgeController` 作为创建/查询主面，新增三个路由控制器；全部继续使用 `@RequestMapping("/api/admin/v1")`，路由字符串不改：

| 控制器 | 路由职责 | 预期依赖规模 |
|---|---|---|
| `KnowledgeController` | 文件/URL/手工创建、列表、详情、批量取、文件夹及文档内容更新 | ≤7 |
| `KnowledgeFileController` | 下载、预览、图片信息 | ≤7 |
| `KnowledgeProcessController` | stages/spans、摘要重建、reparse、cancel-parse | ≤7 |
| `KnowledgeMaintenanceController` | 单文档删除、清空 KB 内容及相关维护动作 | ≤7 |

#### 实施步骤

1. 先为所有现有路由建立方法级清单，防止迁移遗漏或重复映射。
2. 连方法、注解、守卫顺序和特殊异常处理一起移动，不重写业务逻辑。
3. 每个新控制器只声明实际使用字段；不得为了少建类重新注入所有服务。
4. 保留 `@ApiResult`、Swagger 信息和 `KnowledgeRouteGuards` 的原有使用位置。
5. 删除 `KnowledgeController#KnowledgeController` 11 参基线，不新增其他高参数基线。
6. 运行 MockMvc/契约测试，确认没有重复路由和状态码变化。

### 测试

```bash
mvn -pl backend/app -am test \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='KnowledgeContractTest,KnowledgeBaseEnsureDefaultsTest,KnowledgeFileServicePostCommitTest,KnowledgeParseServiceReparseOverridesTest,KnowledgeFinalizeAdapterTest,ArchitectureRulesTest,PackageRestructureBoundaryTest,ContractBoundaryRulesTest'
```

同时运行：

```bash
python3 scripts/checks/check-parameter-count.py
python3 scripts/checks/check-package-cycles.py
python3 scripts/checks/check-package-size.py
```

### 完成标准

- 旧聚合 Adapter 删除，7 个端口签名和返回视图不变；
- 每个适配器只实现内聚端口，不再存在 11 依赖 Catalog 实现；
- 所有 KB 路由不变且无重复映射；
- `KnowledgeController` 和 Catalog 构造器的新增/扩容基线删除；
- 没有恢复复合端口或服务门面。

### 回退点

N2-A、N2-B 分别提交。适配器迁移与控制器迁移互不相干，不应因其中一个失败而整体回退另一个。

---

## N3：session 消费方去参数膨胀

### 目标

删除 K5 窄端口迁移带来的 4 个 session 高参数构造器基线，同时保留窄端口和现有工具/问答行为。

目标条目：

- `AgentToolBackends`：13 参；
- `AgentEngineAssembler`：10 参；
- `SessionKnowledgeQaService`：9 参；
- `session.conversation.MessageService`：9 参。

### N3-A：AgentToolBackends 按工具族装配

#### 推荐拆法

1. 将已有 `AgentToolKbBackends`、`AgentToolWikiBackends` 改为可注入的内聚协作者，消除 `AgentToolBackends` 中手工 `new`。
2. 新增数据工具协作者，承接：
   - `data_schema` 的 knowledge/chunk 查询；
   - `data_analysis` 的文档与文件内容读取；
   - 受控 SQL 的默认 `JdbcTemplate` 与可选 `ragagentToolJdbc` 选择。
3. 如 Web 工具仍使宿主超过 7 参，再抽 Web 工具协作者，承接 `WebSearchExecutor`、`TenantConfigLookup`、`ToolPageFetcher` 的配置和工具构造。
4. `AgentToolBackends` 只保留工具分发和工具族组合，构造器控制在 7 参以内。

#### 必须保持

- `allowedTools` 命中与 Unknown tool 返回语义；
- `SearchTarget` 授权检查；
- 默认 JDBC 与受控 tool JDBC 的回落规则；
- 文件路径为空校验和文件内容读取；
- wiki/knowledge/web 工具构造参数与顺序。

移动可选 `toolJdbc` 注入时，要把 `@Qualifier("ragagentToolJdbc")` 和 required=false 语义一起迁移，并分别测试存在/不存在 tool 账号的情况。

### N3-B：MessageService 抽聊天历史知识协作者

新增内聚协作者，例如 `ChatHistoryKnowledgeService`，承接：

- 单消息/全会话知识的尽力而为删除；
- 消息写入聊天历史 KB；
- KB 名称和索引消息数统计。

它将持有 `KnowledgeDeletePort`、`KnowledgeBaseReadPort`、`KnowledgeContentWritePort`。`MessageService` 保留消息读、删、搜、统计入口并委托，不直接持有 3 个知识端口。

必须保持：

- 清理失败只记日志，不影响消息删除响应；
- 索引失败时的既有降级；
- stats 查询和空值/异常处理；
- `MessageSearch` 的 vector/hybrid 行为不变。

目标：`MessageService` 构造器降至 7 参或以下，而不是把 3 个端口换成一个只转发、不承担方法的空壳。

### N3-C：AgentEngineAssembler 抽提示词知识与网页装配

1. 新增提示词知识元数据协作者，承接：
   - KB 信息与最近文档；
   - FAQ 最近条目及通用文档回落；
   - selected document 信息；
   - KB 检索能力探测。
2. 该协作者使用现有 `SessionKnowledgeQaService`、两个窄读端口，保持单库失败回落 ID-only 的行为。
3. 将 `AgentWebPages` 的请求级构造抽成工厂/协作者，集中持有 `DataSource` 与 `ResourceCatalogPort`；请求级 tenant/session/message 参数仍显式传入，不放入共享单例字段。
4. `AgentEngineAssembler` 只负责引擎、工具和请求装配，目标构造器 ≤7 参。
5. 同步减少 `SessionAgentQaService` 为手工装配而持有的端口依赖；若保留手工 `new AgentEngineAssembler`，确保依赖来自明确组合根而非服务定位。

### N3-D：SessionKnowledgeQaService 注入现有内聚协作者

当前门面已经只有少量公开入口，但在构造器中手工创建 Resolution、PlanAssembler、Runner、SearchExecutor。推荐将这些既有协作者纳入 Spring 构造器注入：

- `SessionQaResolution`；
- `QaExecutionPlanAssembler`；
- `QaPipelineRunner`；
- `QaKnowledgeSearchExecutor`。

门面构造器保留上述 4 个协作者即可，继续拥有公开兼容入口、`SessionLookupScope`、取消探针和清理时机。

注意事项：

- `QaPipelineRunner` 所需 `SessionQaFallback` 也一并装配；
- 当前可选 `ModelContextFactory` 通过 setter 和 `() -> modelContextFactory` 传入，迁移时用 `ObjectProvider<ModelContextFactory>` 等等价方式保持“可缺省”，禁止改成 `@Lazy`；
- 协作者对 `SessionKnowledgeQaService` 嵌套 DTO 的编译期引用不等于需要回引门面 bean；不得为解决假想循环重新引入宿主回引；
- 若出现真实 bean 循环，先修正依赖方向或采用明确 `@Configuration` 组合根，不使用 `@Lazy` 掩盖；
- 公开静态方法和对外入口签名不变。

### 测试重点

- Agent 工具：知识检索、grep、chunk 列表、图谱、文档信息、data schema/analysis、受控 SQL、wiki、web；
- Message：尽力删除、聊天历史写入、统计、vector/hybrid 降级；
- Assembler：FAQ/普通 KB 最近文档、单库失败回落、selected docs、网页快照绑定；
- QA：KnowledgeQA、事件流、无 LLM SearchKnowledge、取消和 ThreadLocal 清理、可选 ModelContextFactory 存在/缺失；
- Spring 启动与装配：无循环、无重复 bean、无空可选依赖 NPE。

可执行：

```bash
mvn -pl backend/app -am test \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='SessionKnowledgeQa*Test,SessionAgentQa*Test,AgentTool*Test,MessageService*Test,KnowledgeContractTest,ArchitectureRulesTest,ContractBoundaryRulesTest'
```

### 完成标准

- 4 个目标构造器均 ≤7 参；
- 对应 4 个 K5 参数基线条目全部删除；
- 没有新增其他 >7 参签名；
- 没有 `@Lazy`、复合端口、服务定位或宿主回引；
- 工具、消息和 QA 行为测试通过。

### 回退点

N3-A～N3-D 各自独立提交。优先按消费方逐个迁移，避免一次修改整个 session 装配图后难以定位循环或行为差异。

---

## N4：FAQ 校验与批次职责继续拆分

### 目标

在 N1 行为修复稳定后，降低 FAQ 校验和收尾代码的局部复杂度，删除 `FaqImportBatchService` 9 参构造器基线，同时保持 N1 的全异常终态保证。

### N4-A：校验职责拆分

#### 推荐边界

- `FaqImportExistingIndex`：读取现有 FAQ chunks，构建标准问、全问题、chunk 问题集合等索引；
- 共同冲突校验协作者：标准问、相似问、反例和批内冲突；
- merge 后校验协作者：只处理 append 特有 merge 候选与后校验；
- `FaqImportValidator`：只编排 append/replace 流程和进度更新。

#### 实施要求

1. 先列出 append 四阶段和 replace 三阶段的差异，复用真正相同的冲突检测，不强行统一 merge 特有语义。
2. 保持失败条目中的原始 index、removed similar、removed negative 和 partial failure 计数。
3. 进度 record 仍不可变更新；每个保存点以任务存储最新进度为基底。
4. 新协作者优先 package-private，避免扩大公开 API。
5. 目标不仅是文件变短：主 Validator 应能直接从方法名读出 append/replace 流程。

### N4-B：批次、CSV、结果落库与 completed 收尾分离

#### 推荐边界

- `FaqImportBatchService`：只负责分批 sanitize、tag resolve、chunk 构建、索引、成功条目和进度回报；
- `FaqImportFailureCsvExporter`：失败条目 CSV 与 URL；
- `FaqImportResultWriter`：导入结果统计与落库；
- `FaqImportFinalizeService`：编排 CSV、结果落库、replace 未引用标签清理、completed 终态与条件清锁。

#### 构造器控制

`FaqImportExecutionService` 当前已有 7 个依赖。拆分后不应直接把 CSV exporter 和 result writer 都再塞给执行服务：

- 批次服务保留批次执行依赖；
- 执行服务用一个 `FaqImportFinalizeService` 替代原 `KnowledgeTagRepository` 及批次服务上的收尾调用；
- 执行服务构造器仍保持 ≤7 参；
- `FaqImportBatchService` 移除 storage、fileStorage、knowledgeRepository、tagRepository 等只服务收尾的依赖，目标约 5 个核心协作者。

### 必补或保留的回归测试

- 标准问重复、相似问冲突、反例冲突；
- 批内冲突与已有库冲突；
- append merge 候选、merge 后失败和 merge 计数；
- replace 全流程；
- partial failure 的条目、计数和 CSV；
- dry-run 不写导入结果；
- 批次中途失败的最新进度；
- CSV 生成失败、结果落库失败、replace 标签清理失败的 N1 终态语义；
- completed 只发布一次，running 条件释放一次；
- `buildImportResultMessage` 文案和计数不变。

### 验证

```bash
mvn -pl backend/app -am test \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='FaqContractTest,FaqImport*Test,ArchitectureRulesTest'
python3 scripts/checks/check-parameter-count.py
python3 scripts/checks/check-method-length.py
```

### 完成标准

- Validator 不再同时承载索引加载和全部冲突细节；
- BatchService 不再负责 CSV 和结果落库；
- BatchService 9 参基线删除，ExecutionService 仍 ≤7 参；
- N1 新增异常测试全部继续通过；
- 无行为文案、计数或进度字段回归。

### 回退点

N4-A、N4-B 分开提交。若 N4-B 影响终态，先回退 N4-B，不回退已经验证的 N1 行为修复。

---

## N5：SpanRecorder 技术实现内部拆分

### 目标

保持 `domain.span.SpanRecorder` 端口和全部追踪语义不变，降低 `IngestSpanRecorder` 的 612 行实现和 `beginStage` 约 89 行的认知负担，并删除对应文件/方法基线。

### 推荐边界

1. **attempt 生命周期**：openAttempt、latestAttempt、isAttemptSuperseded、finalizeAttempt、abortAttempt；
2. **stage 生命周期**：beginStage、stage lookup、同名重入、依赖阶段级联；
3. **subspan/row 构造**：beginSubSpan、KnowledgeProcessingSpan↔SpanRef 转换、metadata 和名称处理；
4. **通用终态**：end/fail/skip、duration 与 starts 缓存；
5. `IngestSpanRecorder` 只做端口委托和必要的跨阶段编排。

`IngestSpanTree`、`SpanHeartbeat` 已实现良好职责分离，保持复用，不重新合并。

### 实施步骤

1. 先补缺失的行为表征测试，再移动代码。
2. 先抽纯转换和 starts/duration 缓存，确保终态方法只移除一次 start。
3. 再迁 stage 开启/重入和级联，最后迁 attempt/root 生命周期。
4. 共享 starts 缓存时明确唯一属主，避免不同协作者各自持有 map 导致 duration 丢失或内存泄漏。
5. 所有 DB 操作继续保持 best-effort；只有 `openAttempt` 等当前明确允许抛出的路径保留异常语义。
6. 删除 `IngestSpanRecorder` 和 `beginStage` 的旧基线条目；若新方法仍超阈值，应继续收敛，不得换锚登记同样复杂度。
7. `SpanRef` 改为不可变 record 不是硬性目标；只有改动局部且全部测试充分时才考虑，不能为此扩大变更面。

### 必须固定的行为测试

- openAttempt 建 root、attempt 编号和 open 失败抛出；
- latestAttempt 失败返回 0；
- 同 stage 重入复用原 span_id，重置 running 并清终态字段；
- rootless stage；
- MAIN 失败收口 root，依赖阶段传递取消，子 span CancelDescendants；
- end/fail/skip 的 best-effort；
- duration 计算与 starts 清理；
- 超长名称按码点截断并带 hash 后缀；
- heartbeat 只推进 root/stage 对应 knowledge.updated_at；
- finalize/abort 与 generation/superseded 语义。

### 验证

```bash
mvn -pl backend/app -am test \
  -Dsurefire.failIfNoSpecifiedTests=false \
  -Dtest='KnowledgeSpanRepositoryTest,IngestSpanRecorderTest,IngestSpanTreeTest,SpanHeartbeatTest,KnowledgeProcessWorkerTenantScopeTest,KnowledgeProcessWorkerImageWiringTest,KnowledgeFinalizeAdapterTest'
python3 scripts/checks/check-file-size.py
python3 scripts/checks/check-method-length.py
python3 scripts/checks/check-parameter-count.py
```

### 完成标准

- `SpanRecorder` 端口签名不变；
- 技术实现主类不再承担全部 612 行职责，`beginStage` 旧长方法基线删除；
- 无新增长方法/高参数基线；
- 追踪失败不影响处理管道；
- 无 starts 缓存泄漏或跨协作者丢失。

### 回退点

纯转换、stage、attempt 分三个独立提交。任一步出现追踪差异，只回退该步，不影响领域端口和其他 knowledge 重构。

---

## N6：触发型优化与待确认疑点

### N6-A：KnowledgeProcessWorker 双读

当前 Worker 在约 131～135 行先 `findByIdAny`，再由 `stateMachine.isAborted` 触发第二次读取。极端删除/重建竞争下，它可能与旧版单次判空语义不同，但当前没有足够证据认定为 bug。

处理规则：

1. 先写一个可控 repository/state repository 测试，让第一次与第二次读取返回不同代际或“存在→不存在”；
2. 明确旧语义和期望语义，证明是否会影响取消、代际判取代或终态；
3. 只有测试证明实际问题后，才做最小修复，例如在同一代际快照上完成 abort 判定；
4. 若无法证明影响，记录结论并关闭，不为“看起来更优雅”改变并发读取顺序。

### N6-B：KnowledgeBaseQueryService

302 行暂不构成必须继续拆分的理由。只有在后续修改 KB 查询、默认库或访问闸门时，才按实际变化点拆出对应内聚查询协作者，并先补现有权限/默认库测试。

### 明确不因行数纳入本轮

- `KnowledgeSummaryService`；
- `ChunkQuestionService`；
- 其他与 K0～K8 无直接因果关系的存量大类。

它们可以另立专项，不应扩大本方案交付面。

---

## 4. 基线收紧规则

### 4.1 参数基线

目标删除或收敛：

| 任务 | 条目 | 目标 |
|---|---|---|
| N2 | `KnowledgeCatalogAdapter#KnowledgeCatalogAdapter` 11 参 | 随聚合类删除 |
| N2 | `KnowledgeController#KnowledgeController` 11 参 | 各控制器 ≤7 后删除 |
| N3 | `AgentToolBackends#AgentToolBackends` 13 参 | ≤7 后删除 |
| N3 | `AgentEngineAssembler#AgentEngineAssembler` 10 参 | ≤7 后删除 |
| N3 | `SessionKnowledgeQaService#SessionKnowledgeQaService` 9 参 | 4 个内聚协作者后删除 |
| N3 | `session.conversation.MessageService#MessageService` 9 参 | ≤7 后删除 |
| N4 | `FaqImportBatchService#FaqImportBatchService` 9 参 | 收尾依赖移出后删除 |

纯迁移的存量公开方法允许同参数数换锚；构造器和内部方法不得以换锚方式保留同样的高参数复杂度。

### 4.2 文件与方法基线

- N5 删除 `IngestSpanRecorder`/`beginStage` 旧条目；
- N4 若 Validator 拆分使旧条目失效，删除对应旧锚；
- 新方法超过阈值时先改设计，不写“K8 后续拆分”之类理由继续登记；
- 不顺手更新 `AgentStreamBridge` 等无关条目。

### 4.3 JSON 与架构基线

- JSON key 只清理确认失效的旧锚；
- 架构规则只能随真实依赖改善而收紧；
- A19 等注释数量必须与实际规则一致；
- 不通过删除测试、缩小扫描包或修改匹配表达式让检查变绿。

---

## 5. 分阶段验收矩阵

| 阶段 | 必跑测试/检查 | 关键人工检查 |
|---|---|---|
| N0 | diff check、JSON/架构守卫；已有 clean verify 记录 | 三类变更文件清单完整，无夹带基线 |
| N1 | FaqContractTest、FaqImportExecutionServiceTest | 每个异常路径 failed + 最新进度 + 条件清锁一次 |
| N2 | Knowledge 契约、文件/解析/收尾、架构与包检查 | 7 端口不变、路由不丢不重、旧聚合类删除 |
| N3 | session QA、工具、消息、装配与架构测试 | 4 个构造器 ≤7，无 @Lazy/复合端口/服务定位 |
| N4 | 全部 FaqImport 测试、参数和方法长度检查 | merge/partial/dry-run 不变，Batch 不再做收尾 |
| N5 | Span、Worker、Finalize 测试和三类复杂度守卫 | best-effort/级联/重入/duration 不变 |
| 最终 | `mvn -B clean verify` + 全部 Python 守卫 | 基线只减不增，完整交付集合，无无关文件 |

最终全量验收：

```bash
mvn -B clean verify

python3 scripts/checks/check-package-cycles.py
python3 scripts/checks/check-package-size.py
python3 scripts/checks/check-json-key-case.py
python3 scripts/checks/check-file-size.py
python3 scripts/checks/check-method-length.py
python3 scripts/checks/check-parameter-count.py
```

若需要手工验证运行中的系统，先处理构建提示的旧 dev server，再执行接口验证；不要把旧进程中的行为误判为新代码结果。

---

## 6. 实施报告要求

每个 N 任务完成后记录：

```markdown
## 任务编号与标题

### 实际变更
- 修改类：
- 新增类：
- 删除类：
- 是否改变公开签名：应为否；N1 行为修复单独说明

### 行为保护
- 保持的契约：
- 新增回归测试：
- 异常与并发语义：

### 验证
- 实际执行命令：
- 测试数量与结果：
- 静态守卫结果：

### 基线
- 删除的条目：
- 同参数数换锚的条目：
- 新增条目：应为 0；若非 0，停止交付并重新评估

### 偏离与遗留
- 与本文方案的差异：
- 未确认问题：不得写成已确认 bug
```

---

## 7. 最终完成判定

只有同时满足以下条件，才建议把 knowledge 可读性重构标记为完全收官：

- [ ] 交付集合完整，不存在暂存/未暂存/未跟踪文件遗漏；
- [ ] FAQ 所有异步失败路径都落 failed，最新进度不丢失，running 条件释放；
- [ ] 旧 KB/Document 门面和复合 Catalog 端口保持零引用；
- [ ] Catalog 域侧不再有 7 端口、11 依赖聚合实现；
- [ ] KnowledgeController 与 4 个 session 消费方不再依赖本轮新增的高参数基线；
- [ ] FAQ Validator/Batch 与 SpanRecorder 的剩余职责按方案收敛；
- [ ] 不通过 @Lazy、服务定位、恢复门面或放宽测试获得表面通过；
- [ ] 定向测试、全部静态守卫和最终 `mvn -B clean verify` 通过；
- [ ] Worker 双读等未确认疑点有测试结论，未被误报为已确认回归。

在 N1 完成前，建议整体状态保持“重构已实施，行为收口进行中”；不要仅以当前全量构建通过就标记全部目标达成。
