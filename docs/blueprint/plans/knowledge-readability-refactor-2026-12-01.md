# knowledge 包可读性与架构清晰度重构实施方案

> **历史快照**：本文记录当时的设计/执行计划，其中的路径、数字与状态不保证与当前代码一致；当前事实以 README、`docs/architecture/` 与代码为准。

- 日期：2026-12-01
- 执行方式：交由独立实施 Agent 按任务顺序完成
- 参考蓝图：`docs/blueprint/plans/2026-11-10-rebuild-04-knowledge.md`
- 方案性质：以当前代码为基线的有限重构，不是原蓝图的全量落地

## 0. 执行摘要

本轮只解决三个最影响维护的问题：

1. `KnowledgeBaseService`、`KnowledgeService` 依赖过多且包含大量纯转发，调用方无法从依赖关系看出真实用例；
2. `KnowledgeCatalogAdapter` 与复合 `KnowledgeCatalogPort` 混合查询、文件访问、视图转换和跨域供给，公开面大于真实消费面；
3. 入库状态流转、Span 跟踪、FAQ 导入各自把多类职责集中在少数大类中，修改局部行为需要理解整条流程。

推荐实施顺序为：

```text
K0 基线保护
  → K1 拆 KnowledgeBaseService 内部职责
  → K2 迁移 KB 调用方并删除空门面
  → K3 拆 KnowledgeService 创建与查询主路径
  → K4 迁移文档调用方并删除空 KnowledgeService
  → K5 收敛 KnowledgeCatalogAdapter 与公开 API
  → K6 抽进入库状态机，不换队列
  → K7 拆 SpanTracker
  → K8 拆 FAQ 导入
```

K6、K7、K8 在业务上可与前面任务独立，但实施时仍按上述顺序串行提交变更，减少同一批文件上的交叉修改。

本轮不以文件数量、接口数量、单文件行数或包名与蓝图逐字一致作为成功标准。成功标准是：

- 调用方只依赖自己实际使用的用例；
- 两个转发型大门面退出主调用链，并在引用清零后删除；
- 入库、权限、FAQ、响应和存储行为保持不变；
- 现有架构测试继续生效，新规则只阻止新增违例；
- 全量构建与测试通过。

## 1. 当前基线与蓝图取舍

### 1.1 已核实的代码规模

以下统计用于确定优先级，不作为机械拆类指标：

| 范围 | 文件数 | 行数 |
| --- | ---: | ---: |
| `knowledge` 全部 | 580 | 61,699 |
| 排除 wiki 的核心部分 | 393 | 37,264 |
| `knowledge/wiki` | 187 | 24,435 |
| `api` | 78 | 5,338 |
| `service` | 51 | 11,837 |
| `controller`（含 vo） | 36 | 3,185 |
| `domain` | 34 | 2,607 |
| `dto` | 73 | 1,095 |
| `task` | 25 | 2,880 |
| `repository` | 10 | 2,271 |

重点大类包括：

| 类 | 当前规模 | 主要问题 |
| --- | ---: | --- |
| `domain/span/SpanTracker.java` | 694 行 | 记录、树计算、取消、心跳和技术生命周期混杂 |
| `service/management/KnowledgeBaseService.java` | 671 行，10 个构造器依赖 | 命令、查询、绑定和转发集中 |
| `service/enrichment/KnowledgeSummaryService.java` | 656 行 | 大，但不是本轮最高收益点 |
| `service/management/KnowledgeService.java` | 645 行，18 个构造器依赖 | 大量纯转发，依赖关系无法表达用例 |
| `chunker/LegacySplitter.java` | 615 行 | 算法复杂，但结构重写风险高于本轮收益 |
| `service/chunk/ChunkQuestionService.java` | 600 行 | 后续可按实际变更需求处理 |
| `api/ImageInfoEnricher.java` | 579 行 | 位于公开包，但不能仅凭位置盲目搬移 |
| `repository/ChunkRepository.java` | 564 行 | 查询较多，不在本轮强制拆分 |
| `service/faq/FaqImportService.java` | 553 行 | 受理、执行、互斥、进度及协作者回引混杂 |
| `service/faq/FaqImportValidator.java` | 549 行 | append/replace 校验和计划生成集中 |
| `repository/KnowledgeRepository.java` | 491 行 | 本轮只承接必要的查询收回 |
| `adapter/KnowledgeCatalogAdapter.java` | 403 行，11 个依赖 | SQL、文件访问和视图转换越过适配器职责 |

### 1.2 当前已经合理、不得重做的结构

1. 入库已经按四阶段拆分：
   - `KnowledgeTextExtractor`；
   - `KnowledgeChunkWriter`；
   - `KnowledgeIndexStage`；
   - `KnowledgeFinalizingStage`。
2. `KnowledgeProcessWorker` 已使用 `IngestStateRepository`、`parse_attempt` CAS、attempt 和阶段管线，不是待新建的空白流程。
3. `KnowledgeCatalogPort` 已由七个窄端口组合而成：
   - `KnowledgeEntryReadPort`；
   - `ChunkFaqReadPort`；
   - `KnowledgeBaseReadPort`；
   - `KnowledgeBaseWritePort`；
   - `KnowledgeIngestLookupPort`；
   - `KnowledgeContentWritePort`；
   - `KnowledgeDeletePort`。
4. `KnowledgeAccessService` 和 `KnowledgeAccessGuard` 已承载权限、所有权、API Key scope 以及 403/404 语义，不得另造第二套访问控制。
5. wiki 是有意并入 knowledge 的逻辑子域，本轮不恢复顶层 `com.ragagent.wiki`。
6. 已有架构治理设施必须复用：
   - `ArchitectureRulesTest`；
   - `PackageRestructureBoundaryTest`；
   - `ContractBoundaryRulesTest`；
   - `scripts/checks/check-package-cycles.py`；
   - `scripts/checks/check-package-size.py`。
7. 现有架构治理已对跨域直连采用只减不增棘轮；上述两个 config 文件是已识别、待本轮收敛的装配入口，不得据此扩大豁免或重新设计一套边界体系。

### 1.3 跨域现状

此前扫描得到 81 个 knowledge 外部消费文件、194 条 knowledge import。模块外直接触及内部实现的主要入口只有：

- `config/EngineAssemblyConfig.java`：`KnowledgeSearchSourceAdapter`、`ChunkRepository`、`KnowledgeBaseService`、`KnowledgeService`；
- `config/StartupTaskRecovery.java`：`KnowledgeRecycleService`。

因此，本轮问题不是“所有模块都绕过了边界”，而是：

- 公开 API 和复合端口过宽；
- 门面与 Adapter 叠加，真实依赖关系不直观；
- 少数装配类仍直接引用内部服务。

不得把本轮扩大成全仓 knowledge 消费方重写。

### 1.4 原蓝图仅参考、不照搬的原因

原蓝图包含按聚合重组、统一对外 API、JobRunr、入库状态机、领域事件、Modulith、RLS、REST 路径和 ID 迁移等目标，但与当前实现存在时间差，且部分定义内部不完全一致。

本轮采用其中的职责边界、状态所有权和窄端口原则，不采用其全量任务清单。尤其禁止为了匹配旧蓝图：

- 引入 JobRunr；
- 改数据库字段、ID 类型、软删模型或 RLS；
- 改 REST 路径、资源命名、请求或响应形状；
- 重划 wiki 顶层包；
- 一次性搬移全部 580 个文件。

## 2. 范围与非目标

### 2.1 本轮范围

1. 拆分 `KnowledgeBaseService` 内部职责，再迁移调用方并删除空门面。
2. 拆分 `KnowledgeService` 的创建与查询主路径，再迁移调用方并删除空门面。
3. 清理 `KnowledgeCatalogAdapter` 中的 SQL、文件访问和视图转换。
4. 按真实消费场景使用窄端口，最终删除无人使用的复合 `KnowledgeCatalogPort`。
5. 从 `KnowledgeProcessWorker` 抽进入库状态流转与 CAS 条件，不更换任务执行机制。
6. 拆分 `SpanTracker`，将技术实现移出纯 `domain`。
7. 拆分 FAQ 导入受理、执行、校验、替换计划和批次写入，消除手工 `new` 与 `this` 回引。
8. 为上述改动补充或调整定向测试、架构测试和只减不增基线。

### 2.2 明确排除

本轮不得实施：

- JobRunr 或其他队列框架迁移；
- Modulith 领域事件登记表或事件模型重做；
- RLS、bigint ID、软删模型、DDL、索引或数据库形状变化；
- REST 路径复数化、资源改名、HTTP 状态码或错误文案调整；
- OpenAPI 契约重录或响应字段调整；
- 前端页面、请求路径或 TypeScript 类型调整；
- wiki 顶层物理搬包；
- `LegacySplitter` 等纯算法的大规模重写；
- `KnowledgeSummaryService`、`ChunkQuestionService`、大 Repository 的强制拆分；
- 与本次调用链无关的统一改名、格式化或 import 全仓整理。

JobRunr 如需评估，只能在最终报告中列为“后续独立专项”，不得出现在本轮代码改动中。

## 3. 全局实施约束

### 3.1 行为不变量

任何任务都不得改变以下语义：

1. 所有现有路由、请求字段、响应字段、错误码、错误文案和 HTTP 状态。
2. KB 的隐藏规则、计数口径、`creator=mine/others`、存储默认值、pin 和 provision 行为。
3. 文档 file、URL、manual、passage 的创建顺序及异常顺序。
4. Parse、File、Folder、Move、Clone、Recycle、BatchOps 的现有业务语义。
5. `KnowledgeAccessService` / `KnowledgeAccessGuard` 的所有权判定、403/404 顺序和 API Key scope。
6. 入库状态：`pending`、`processing`、`finalizing`、`completed`、`failed`、`cancelled`。
7. `parse_attempt` CAS、旧 attempt 失效、阶段顺序、失败清理、富化计数和 wiki 收口。
8. Span 的 best-effort、阶段依赖闭包、级联取消、root/stage 心跳和 duration 缓存。
9. FAQ 的 dry-run、append/replace、running 互斥、taskId、CSV、replace 删除/保留/索引顺序和错误文案。
10. 事务边界与 post-commit 行为。移动 public 方法时必须检查 Spring 代理和自调用，不得仅复制注解而假定语义不变。

### 3.2 依赖与实现规则

1. 所有新增 Spring 协作者使用构造器注入。
2. 禁止在新代码中手工 `new` 需要 Spring 依赖的 Service、Validator 或 BatchService。
3. 禁止通过传递 `this` 形成父服务与子服务双向回引。
4. 优先移动现有逻辑，不顺手优化 SQL、算法、并发和缓存。
5. 抽离 Repository 查询时保持 Wrapper 条件、排序、分页、字段选择和空值语义不变。
6. 文件操作优先复用现有 storage 能力，不在 Adapter 中另写一套文件实现。
7. 实体到视图或跨域 record 的转换集中到 assembler/projection，不在 Controller、Adapter、Repository 多头复制。
8. 新接口必须由至少一个真实消费场景驱动，不为“接口纯度”创建只有单一转发的空抽象。
9. 门面只作迁移期兼容层；调用方清零后必须删除，不保留永久双入口。
10. 若目标结构与现有 ArchUnit 规则冲突，先判断规则是否仍表达正确边界；只能精确调整规则或存量基线，不得关闭整组检查。

### 3.3 变更控制

- 按 K0～K8 分成独立、可审查、可回退的变更集。
- 每个任务完成定向测试后再进入下一任务。
- 不执行 `git commit`、`git push`、`git reset` 或分支操作，除非所有者另行明确要求。
- 不修改无关文件，不做全仓自动格式化。
- 不使用 `-Dcontract.refresh`，不重录任何契约金片。
- 若必须偏离本方案，记录“原因、影响、替代方案、测试结果”，不得静默扩大范围。

## 4. 目标结构与依赖方向

### 4.1 逻辑目标结构

以下是被触及代码的目标，不要求把现有全部文件一次性搬入新包：

```text
knowledge/
  api/                    # 真实跨域消费的窄端口与数据类型
  controller/             # HTTP 入口，只编排具体用例和视图转换
  service/
    base/                 # KB 命令、查询、绑定
    document/             # 文档创建与查询主路径
    ingest/               # 需要独立供业务调用时的入库用例
    chunk/                # 现有 chunk 用例
    faq/                  # FAQ 受理、执行、校验和批次写入
    access/               # 现有访问判定
  repository/             # 持久化查询与写入
  domain/                 # 纯领域值对象和规则，不放技术跟踪实现
  adapter/                # 跨域端口实现，不承载 SQL 或文件细节
  client/                 # 现有外部客户端
  task/                   # Worker、Pipeline、状态流转和 Span 技术实现
  wiki/                   # 保留现有逻辑子域
```

包移动只覆盖本轮触及且有明确收益的类。现有 `service/management` 中的其他类不机械随迁。

### 4.2 依赖方向

推荐保持：

```text
Controller / 其他域
        ↓
具体用例 Service 或 knowledge.api 窄端口
        ↓
Repository / Access / Storage / 其他明确协作者

Adapter
  = knowledge.api 端口实现
  + 调用具体用例或 Repository
  + assembler/projection
  不包含 SQL、Wrapper 组装或本地文件细节

KnowledgeProcessWorker
  = 任务入口、执行器提交、上下文传播和终态编排

IngestStateMachine
  = 状态合法性、attempt 校验和 CAS 条件

KnowledgeIngestPipeline
  = 四阶段业务顺序
```

禁止形成：

```text
Controller → 大门面 → 多层纯转发 → 真正 Service
Adapter → SQL / 文件 / 实体视图转换 / 多个无关端口
FAQ Service ↔ 手工 new 的子服务并回传 this
domain → Spring、Repository、Executor 或 JDBC 技术实现
```

## 5. 任务依赖与完成判定

| 任务 | 前置任务 | 核心产物 | 删除点 |
| --- | --- | --- | --- |
| K0 | 无 | 基线、消费矩阵、行为保护 | 无 |
| K1 | K0 | KB 三个内部职责服务，薄兼容门面 | 暂不删门面 |
| K2 | K1 | KB 调用方直连具体用例 | 删除 `KnowledgeBaseService` |
| K3 | K0，建议 K2 后执行 | 文档创建与查询服务，薄兼容门面 | 暂不删门面 |
| K4 | K3 | 文档调用方直连具体用例 | 删除 `KnowledgeService` |
| K5 | K2、K4 | 薄 Adapter、窄端口消费、查询与转换归位 | 删除复合 `KnowledgeCatalogPort` |
| K6 | K0 | 独立入库状态机，Worker 保留任务入口 | 删除 Worker 中重复流转细节 |
| K7 | K6 | Span 记录、树计算、心跳三类职责 | 引用清零后删除 `SpanTracker` |
| K8 | K0，建议最后执行 | FAQ 分层导入流程，构造器注入 | 删除手工 new 与 `this` 回引 |

每个任务只有同时满足以下条件才算完成：

1. 代码改动和调用方迁移完成；
2. 本任务定向测试通过；
3. 行为不变量未变；
4. 无新增架构违例；
5. 本任务回退点仍清晰；
6. 实施记录写明实际修改文件和测试命令。

---

## K0：建立基线与行为保护

### 目标

在移动代码前固定真实调用链和敏感行为，避免“编译通过但语义改变”，也避免新架构规则被存量问题淹没。

### 前置条件

- 从仓库根目录 `/Users/billy/ragagent` 操作。
- 记录工作区已有改动，不覆盖所有者未提交内容。
- 确认根 `pom.xml` 为构建入口；不要使用不存在的 `backend/pom.xml`。

### 必读取文件

- `KnowledgeBaseService`、`KnowledgeService` 及其全部直接调用方；
- `KnowledgeCatalogAdapter`、`KnowledgeCatalogPort` 和七个窄端口；
- `KnowledgeProcessWorker`、`KnowledgeIngestPipeline`、`IngestStateRepository`；
- `KnowledgeAccessService`、`KnowledgeAccessGuard`；
- `SpanTracker` 及其消费方；
- `FaqImportService`、`FaqImportValidator`、`FaqImportBatchService`；
- `EngineAssemblyConfig`、`StartupTaskRecovery`；
- 现有架构测试和契约测试。

### 实施步骤

1. 执行 `git status --short`，记录已有修改；不得清理或覆盖。
2. 建立“消费方 → 端口/服务方法 → 使用字段/返回类型”矩阵：
   - 按 KB、文档、chunk、FAQ、入库、检索事实分组；
   - 标出真实跨域消费与 knowledge 内部消费；
   - 标明每个方法属于命令、查询、状态流转还是纯转换；
   - 不根据类名猜用途，以调用点为准。
3. 固定两个门面的完整调用链：
   - 每个 public 方法的真实实现位置；
   - 哪些方法只是纯转发；
   - 哪些方法包含事务、权限、校验或副作用；
   - 哪些 Bean 由装配类暴露给其他模块。
4. 固定入库行为基线：
   - 状态字段和允许流转；
   - attempt 获取、比较和失效条件；
   - 各 CAS 的 where 条件；
   - 失败清理与终态处理顺序；
   - 租户和 trace 上下文捕获位置。
5. 固定 FAQ 行为基线：
   - running 互斥获取与释放；
   - dry-run 不写入；
   - append/replace 校验差异；
   - replace 删除、保留、写入、索引顺序；
   - taskId、进度和 CSV 输出。
6. 固定权限基线：
   - 所有权判断；
   - 403 与 404 的判定顺序；
   - API Key scope；
   - 隐藏 KB 和 creator 过滤。
7. 检查现有测试覆盖。只有缺少保护时，才添加“先描述当前行为”的 characterization test；不要先写目标行为再改实现迎合测试。
8. 记录当前架构测试与包检查结果。新增规则若会命中存量违例，先登记精确基线，采用只减不增方式，不得一次性让全仓变红。

### 基线命令

```bash
mvn -B process-test-classes
```

```bash
mvn -pl backend/app -am test -Dtest='KnowledgeContractTest'
```

```bash
python3 scripts/checks/check-package-cycles.py
python3 scripts/checks/check-package-size.py
```

如基线已有失败，记录完整失败项并先区分既有失败与本轮回归；不得通过刷新契约或删除测试消除失败。

### 行为不变量

K0 不改生产行为，不调整 API，不改架构阈值来掩盖新增问题。

### 完成标准

- 消费矩阵覆盖七个窄端口、两个门面和外部装配入口；
- 关键状态与权限顺序有测试或明确的现有测试映射；
- 基线命令结果已记录；
- 后续每个任务能据此判断调用方是否迁移完整。

### 回退点

K0 原则上只新增测试或记录。如果新增保护测试本身不稳定，只回退该测试并修复测试，不改生产实现。

---

## K1：拆分 KnowledgeBaseService 内部职责，暂留薄兼容门面

### 目标

把 KB 创建修改、查询和模型/存储绑定从大类中分离，同时不让本轮第一步就引发全仓调用方编译错误。

### 前置条件

- K0 完成；
- 已列清 `KnowledgeBaseService` 每个 public 方法的调用方、事务和权限语义；
- 已确认 `KnowledgeBaseGateway`、`KnowledgeBaseProvisioner` 及检索事实相关 Bean 的提供方式。

### 建议新增

在 `knowledge/service/base/` 下新增：

- `KnowledgeBaseCommandService`：创建、更新、删除、provision、pin 等写操作；
- `KnowledgeBaseQueryService`：详情、列表、计数和读模型；
- `KnowledgeBaseBindingService`：模型、向量、存储绑定及其校验。

名称用于表达职责；若当前代码已有等价类，应复用或合并，禁止再增加平行实现。

### 修改

- `service/management/KnowledgeBaseService.java` 暂保留为薄兼容门面；
- 相关 Controller、Adapter、Repository 只在承接职责所需时修改；
- `EngineAssemblyConfig` 本阶段可继续使用门面，K2 再迁移。

### 实施步骤

1. 按方法真实职责分组，不按代码行数平均切分。
2. 先移动写操作：
   - 创建、更新、删除；
   - provision；
   - pin 等状态写入；
   - 保留原有校验、权限和异常顺序。
3. 再移动读操作：
   - 详情、列表、计数；
   - 隐藏 KB、`creator=mine/others`、分页和排序条件原样保留。
4. 移动模型、向量和存储绑定：
   - 默认值、兼容性校验、绑定更新顺序不变；
   - 不让 QueryService 为少量写方法反向依赖 CommandService。
5. 每个新方法直接使用所需 Repository、Access 和基础设施依赖，避免把原 10 个依赖全部复制到三个新类。
6. `KnowledgeBaseService` 改为构造器注入三个新 Service，并只做一对一转发：
   - 不再保留业务 if、事务编排或权限副本；
   - 不在门面与新 Service 同时实现同一逻辑。
7. 检查 `@Transactional`：
   - 事务应位于实际 public 用例入口；
   - 检查原有自调用是否本来绕代理；
   - 不因拆类意外扩大或缩小事务。
8. 保持 `KnowledgeBaseGateway`、`KnowledgeBaseProvisioner` 和检索事实接口的 Bean 名称、类型与装配语义。
9. 为新 Service 添加必要的定向单测，优先复用原 `KnowledgeBaseService` 测试中的场景，不复制一套无意义 mock 验证。

### 行为不变量

- 隐藏 KB、计数、creator 过滤、pin、provision 和存储默认值不变；
- 权限与异常顺序不变；
- 对外端口与 Bean 类型不变；
- 本阶段旧调用方无需改变行为。

### 定向测试

```bash
mvn -pl backend/app -am test -Dtest='KnowledgeBaseEnsureDefaultsTest,KnowledgeContractTest'
```

如存在 KB 管理服务原测试，必须一并加入 `-Dtest` 列表。

### 完成标准

- 三个新 Service 各自只持有实际所需依赖；
- `KnowledgeBaseService` 只剩兼容转发；
- 无第二套权限、默认值或绑定逻辑；
- 定向测试通过，无新增包环。

### 回退点

若拆类引发事务或 Bean 装配回归，可恢复门面原实现并仅保留有问题的职责在原类；不得通过循环注入或字段注入强行消除编译错误。

---

## K2：迁移 KB 调用方并删除空门面

### 目标

让 KB 的真实依赖在 Controller、Adapter 和装配点可见，删除永久转发层。

### 前置条件

- K1 测试通过；
- K0 的 KB 消费矩阵完整；
- 三个新 Service 的 public 用例已稳定。

### 修改范围

- 所有注入或调用 `KnowledgeBaseService` 的 Controller；
- `KnowledgeCatalogAdapter` 中 KB 相关调用；
- `EngineAssemblyConfig`；
- 其他由消费矩阵发现的真实调用方；
- 对应测试和架构基线。

### 实施步骤

1. 按调用方逐个迁移：
   - 只创建/更新/删除的，注入 `KnowledgeBaseCommandService`；
   - 只查询的，注入 `KnowledgeBaseQueryService`；
   - 只处理绑定的，注入 `KnowledgeBaseBindingService`；
   - 同一调用方确有两类用例时才注入两个，禁止图省事同时注入三个。
2. Controller 保持原请求/响应转换，不把新 Service 的返回类型顺手改成本轮新 DTO。
3. 更新 `KnowledgeCatalogAdapter` 的 KB 调用，但 SQL、文件和端口清理由 K5 统一完成。
4. 更新 `EngineAssemblyConfig`：
   - 使用新 Service 或已有 Adapter 构造原有 `KnowledgeBaseGateway`、`KnowledgeBaseProvisioner` 和检索事实 Bean；
   - 保持 Bean 类型、限定名、条件装配和生命周期不变；
   - 不让引擎模块反向依赖新的 app 内部类。
5. 全仓搜索 `KnowledgeBaseService`：
   - 主代码引用应为零；
   - 测试中的被测类型引用应改为具体 Service；
   - 仅允许历史文档中出现，不保留兼容 import。
6. 引用清零后删除 `service/management/KnowledgeBaseService.java`。
7. 删除只为门面存在、现已无意义的纯转发测试；保留并迁移有行为价值的测试。
8. 运行架构测试，确认外部模块没有新增对 knowledge 内部包的直接依赖。

### 行为不变量

- HTTP 和跨域 Bean 契约不变；
- 权限、计数、隐藏规则、默认值和异常顺序不变；
- 不改变引擎装配和启动顺序。

### 定向测试

```bash
mvn -pl backend/app -am test -Dtest='KnowledgeBaseEnsureDefaultsTest,KnowledgeContractTest,ArchitectureRulesTest,PackageRestructureBoundaryTest'
```

### 完成标准

- `KnowledgeBaseService` 主代码引用为零且文件已删除；
- 调用方依赖与实际用例一致；
- `EngineAssemblyConfig` 不再引用该门面；
- 无新增跨域内部实现引用；
- 定向测试通过。

### 回退点

回退本任务时恢复薄门面和调用方 import 即可，K1 的职责拆分仍可保留。若某调用方存在未识别的动态注入，先补齐测试和装配证据，不得以保留空门面作为长期方案。

---

## K3：拆分 KnowledgeService 创建与查询主路径

### 目标

先拆掉 `KnowledgeService` 中最清晰的创建与查询职责，降低 18 个构造器依赖带来的认知负担，同时保留已有专门 Service。

### 前置条件

- K0 完成；
- 建议 K2 完成后再开始，避免两个门面的调用方迁移交叉；
- 已列清 file、URL、manual、passage、查询和批量读取的真实实现及事务边界。

### 建议新增

在 `knowledge/service/document/` 下新增：

- `DocumentImportService`：file、URL、manual、passage 创建主路径；
- `DocumentQueryService`：详情、列表、查询和批量读取主路径。

若现有类已经承担同名职责，应优先把转发目标直接暴露给调用方，而不是再套一层新 Service。

### 明确保留

以下现有专门 Service 继续使用，本轮不统一改名或合并：

- Parse；
- File；
- Folder；
- Move；
- Clone；
- Recycle；
- BatchOps。

只有 `KnowledgeService` 中属于创建和查询的主路径进入 K3；其他纯转发在 K4 由调用方直接迁移到现有专门 Service。

### 实施步骤

1. 将四类创建入口及其实际编排移入 `DocumentImportService`：
   - file；
   - URL；
   - manual；
   - passage。
2. 保持每个入口的权限、参数校验、文件处理、持久化、解析触发和 post-commit 顺序。
3. 将查询与批量读取移入 `DocumentQueryService`：
   - 保留分页、排序、空结果、权限和返回形状；
   - 不把批量读取改成逐条查询，避免 N+1。
4. 新 Service 只注入真实使用的协作者；Parse、File、Folder、Move、Clone、Recycle、BatchOps 不得全部复制进两个新类。
5. `KnowledgeService` 暂留为薄兼容门面：
   - 创建与查询方法转发到新 Service；
   - 其他方法暂时仍转发到现有专门 Service；
   - 不新增业务分支。
6. 检查事务、异步和 post-commit：
   - 原方法在哪一层开启事务，新实现就在等价 public 入口保持；
   - 文件提交后动作不得提前到事务内；
   - 解析触发次数不得变化。
7. 保留 `KnowledgeReadPort` 等现有端口可用，本阶段不做 API 清理。
8. 将原有行为测试迁移或补充到具体 Service，重点覆盖创建与查询，而不是验证转发调用次数。

### 行为不变量

- 四类创建的输入、输出、异常、持久化和解析触发顺序不变；
- File post-commit 和 Parse reparse override 行为不变；
- 查询结果、分页、权限和批量读取语义不变；
- 现有 Parse/File/Folder/Move/Clone/Recycle/BatchOps 对外行为不变。

### 定向测试

```bash
mvn -pl backend/app -am test -Dtest='KnowledgeFileServicePostCommitTest,KnowledgeParseServiceReparseOverridesTest,KnowledgeContractTest'
```

并加入现有文档创建、查询和 `KnowledgeService` 行为测试。

### 完成标准

- 创建与查询主路径已从 `KnowledgeService` 移出；
- 两个新 Service 不包含无关专门用例依赖；
- 门面只剩迁移期转发；
- 文件提交后动作和解析行为测试通过。

### 回退点

如果创建流程拆类改变事务或 post-commit 顺序，先恢复该入口在门面中的原实现；不要通过同时修改数据库、异步执行器或文件服务来“修复”结构回归。

---

## K4：迁移文档调用方并删除空 KnowledgeService

### 目标

让 Controller 和 Adapter 直接依赖具体文档用例，彻底移除 18 依赖门面的主调用链。

### 前置条件

- K3 完成；
- 文档消费矩阵覆盖所有 `KnowledgeService` public 方法；
- 各现有专门 Service 可独立注入。

### 修改范围

- 所有 `KnowledgeService` Controller 调用方；
- `KnowledgeCatalogAdapter`；
- `EngineAssemblyConfig`；
- 其他内部或测试调用方；
- 相关架构测试和包说明。

### 实施步骤

1. 创建入口改注入 `DocumentImportService`。
2. 查询入口改注入 `DocumentQueryService`。
3. Parse、File、Folder、Move、Clone、Recycle、BatchOps 调用分别改注入现有对应 Service。
4. 一个 Controller 确实覆盖多个资源用例时可以保留多个依赖，但不得再注入“包含一切”的门面来减少构造器参数。
5. 更新 `KnowledgeCatalogAdapter` 的文档相关调用，保持现有 `KnowledgeReadPort` 等端口签名。
6. 更新 `EngineAssemblyConfig`：
   - 检索所需事实和来源 Bean 继续按原类型提供；
   - 不让 retrieval 或 agent 引擎依赖 `DocumentImportService` 等 app 内部类；
   - `KnowledgeSearchSourceAdapter` 的对外组合方式保持不变。
7. 全仓搜索并清除主代码 `KnowledgeService` 引用。
8. 引用清零后删除 `service/management/KnowledgeService.java`。
9. 更新测试中的类型引用，删除纯门面转发测试，保留真实用例测试。
10. 检查 `StartupTaskRecovery` 仍只使用 `KnowledgeRecycleService`，不得借本任务改变恢复流程。

### 行为不变量

- 文档、文件、目录、解析、移动、克隆、回收和批操作行为不变；
- 检索装配和启动恢复不变；
- 路由、响应、错误和事务不变。

### 定向测试

```bash
mvn -pl backend/app -am test -Dtest='KnowledgeFileServicePostCommitTest,KnowledgeParseServiceReparseOverridesTest,KnowledgeContractTest,ArchitectureRulesTest,PackageRestructureBoundaryTest'
```

### 完成标准

- `KnowledgeService` 主代码引用为零且文件已删除；
- Controller 和 Adapter 直接表达具体用例依赖；
- `EngineAssemblyConfig` 不再引用该门面；
- `StartupTaskRecovery` 行为不变；
- 定向测试通过。

### 回退点

恢复薄门面和本任务调用方改动即可，K3 的创建/查询拆分可独立保留。若动态 Bean 名称依赖旧类，先保持原 Bean 名并增加启动测试，不得重新引入业务门面。

---

## K5：清理 KnowledgeCatalogAdapter 与公开 API

### 目标

让 Adapter 只做跨域适配，让公开 API 由真实消费场景决定，并删除复合端口带来的“注入即拥有全部能力”。

### 前置条件

- K2、K4 完成，两个大门面已退出；
- K0 消费矩阵已覆盖七个窄端口的每个方法；
- 已识别 `SearchAuth`、`ImageInfoEnricher` 等公开包类型的真实消费方。

### 修改范围

- `adapter/KnowledgeCatalogAdapter.java`；
- `api/KnowledgeCatalogPort.java` 和七个窄端口；
- 各窄端口消费方；
- 相关 Repository、现有 storage 能力、assembler/projection；
- `ContractBoundaryRulesTest` 和其他架构测试。

### 实施步骤：先收 Adapter 内部越界职责

1. SQL/Wrapper 收回 Repository：
   - 按现有数据归属放入 `KnowledgeRepository`、`ChunkRepository` 或对应 KB Repository；
   - 不新建包罗万象的 `KnowledgeCatalogRepository`；
   - 方法名表达查询意图，不暴露 Adapter 专用术语；
   - 保留 Wrapper 条件、字段选择、排序、分页和空值处理。
2. 文件操作收回现有 storage 能力：
   - 复用文档文件流程当前使用的存储抽象；
   - Adapter 不再直接处理本地路径、流或文件删除细节；
   - 不为一次简单调用再增加无意义的多层接口。
3. 实体/视图转换归 assembler/projection：
   - 只被 Adapter 使用时保持包私有或限定的适配层类型；
   - 多个用例复用时放在明确共享位置；
   - 不把实体转换重新塞回 Controller。
4. 清理后，`KnowledgeCatalogAdapter` 只保留：
   - 端口方法实现；
   - 调用具体 Service、Repository 或 storage；
   - 调用 assembler/projection；
   - 必要的跨域类型转换。

### 实施步骤：按消费方迁移到窄端口

1. 依据 K0 矩阵逐批迁移，不先删复合接口再修全仓编译错误。
2. 每个消费方只注入实际使用的窄端口：
   - 只读知识条目的使用 `KnowledgeEntryReadPort`；
   - 只读 chunk/FAQ 的使用 `ChunkFaqReadPort`；
   - KB 读写分别使用对应 Read/WritePort；
   - 入库查询、内容写入、删除分别使用对应窄端口。
3. 同一消费方确实需要多个能力时才注入多个端口，不为其新建“中号复合端口”。
4. 每迁移一批运行对应测试和编译，确认没有依赖复合端口偶然获得的额外方法。
5. 对 `SearchAuth`、`ImageInfoEnricher` 等公开类型先分类：
   - 真实跨域契约留在 API；
   - 仅内部使用的实现可随调用方迁移到内部包；
   - 跨域纯函数若位置已被架构规则允许，不为“API 纯度”盲目搬包；
   - 禁止复制实现后保留两份。
6. 全部消费方脱离后，全仓搜索 `KnowledgeCatalogPort`。
7. 主代码引用为零后删除复合接口；若七个窄端口中也有完全无消费方的方法或类型，按证据删除，但不预设必须剩“五个大接口”或任何固定数量。
8. 更新 `ContractBoundaryRulesTest`、包说明和只减不增基线，使规则表达真实边界。

### 行为不变量

- 查询结果、排序、分页、文件处理和视图字段不变；
- 各窄端口签名在消费方迁移期间保持稳定；
- 不改变检索来源、入库查询和删除行为；
- 不增加新的跨域内部实现依赖。

### 定向测试

```bash
mvn -pl backend/app -am test -Dtest='KnowledgeContractTest,ContractBoundaryRulesTest,ArchitectureRulesTest,PackageRestructureBoundaryTest'
```

并运行各消费方已有的检索、入库和删除定向测试。

### 完成标准

- `KnowledgeCatalogAdapter` 中无 SQL/Wrapper 组装和直接文件细节；
- 视图转换有单一归属；
- 消费方按真实能力依赖窄端口；
- 复合 `KnowledgeCatalogPort` 引用为零并删除；
- 未为追求接口数量制造新空抽象；
- 契约与架构测试通过。

### 回退点

窄端口迁移可按消费方分批回退。若某批迁移暴露隐式依赖，恢复该批对复合端口的临时使用并补齐矩阵；只有最终删除步骤要求全部消费方清零，不得通过复制 Adapter 方法绕过端口整理。

---

## K6：抽进入库状态机，不更换队列

### 目标

让状态流转、attempt 和 CAS 条件有唯一所有者，同时保留当前虚拟线程 Worker、四阶段 Pipeline 和失败清理语义。

### 前置条件

- K0 入库行为基线完成；
- 已阅读 `KnowledgeProcessWorker`、`KnowledgeIngestPipeline`、`IngestStateRepository` 及状态相关测试；
- 明确 Worker、Pipeline、FinalizeAdapter 的职责边界。

### 建议新增

- `knowledge/task/IngestStateMachine.java`。

该类是当前入库流程的专用状态机，不设计通用工作流框架，不引入新依赖。

### 保留职责

`KnowledgeProcessWorker` 继续负责：

- 任务入口；
- 虚拟线程执行器提交；
- 租户与 trace 上下文捕获/恢复；
- 调用状态机与 Pipeline；
- 失败清理和终态编排。

`KnowledgeIngestPipeline` 继续负责四阶段业务顺序：

```text
KnowledgeTextExtractor
  → KnowledgeChunkWriter
  → KnowledgeIndexStage
  → KnowledgeFinalizingStage
```

### 实施步骤

1. 从 Worker 提取状态合法性判断：
   - pending 到 processing；
   - processing 到 finalizing；
   - finalizing 到 completed/failed/cancelled；
   - 其他当前允许的失败或取消路径。
2. 提取 `parse_attempt` 相关逻辑：
   - attempt 获取和比较；
   - CAS 更新条件；
   - 旧 attempt 失效后的处理；
   - 重复终态或取消后的短路与返回。
3. 提取状态更新所需的 Repository 调用，使 Worker 不再散落相同 where 条件和状态判断。
4. 状态机方法按当前用例命名，例如开始处理、进入收口、完成、失败、取消；不要预先支持蓝图中当前不存在的通用状态或事件。
5. 保留 Pipeline 阶段顺序，不在本任务中并行化、重排或合并阶段。
6. 保留 Worker 的租户/trace 捕获位置和执行器语义，不引入 JobRunr、新线程池或新任务表。
7. 保留失败清理：
   - 已写 chunk、索引、临时文件等清理由现有协作者完成；
   - 状态机只决定状态，不吞掉清理异常或改变覆盖关系；
   - 原异常如何映射到最终状态保持不变。
8. 保留富化计数和 wiki 收口：
   - `KnowledgeFinalizingStage` 与 `KnowledgeFinalizeAdapter` 的计数、wiki 更新和终态协作不变；
   - 不因状态机抽离产生二次 finalize。
9. 将现有状态测试迁移到状态机，同时保留 Worker 集成测试，验证上下文和装配没有回归。

### 行为不变量

- 所有状态名称和外部可见状态一致；
- CAS、旧 attempt 失效和重复消息语义一致；
- 四阶段顺序、失败清理和终态次数一致；
- 富化计数、wiki 收口、租户和 trace 上下文一致；
- 队列、线程、数据库和配置不变。

### 定向测试

```bash
mvn -pl backend/app -am test -Dtest='IngestStateGenerationTest,KnowledgeProcessWorkerTenantScopeTest,KnowledgeProcessWorkerImageWiringTest,KnowledgeFinalizeAdapterTest,KnowledgeContractTest'
```

### 完成标准

- 状态流转和 CAS 条件由 `IngestStateMachine` 独占；
- Worker 不再包含重复的状态细节，但仍保留任务入口和上下文职责；
- Pipeline 未被重写；
- 无 JobRunr 依赖或引用；
- 定向测试通过。

### 回退点

状态机抽离是单任务变更集。若 CAS 或终态语义出现差异，恢复 Worker 原状态代码并保留失败测试；不得通过修改 Repository 的 SQL 语义或放宽断言使测试通过。

---

## K7：拆分 SpanTracker

### 目标

将 Span 持久化记录、依赖树计算和心跳生命周期分开，并把技术实现移出纯 `domain`，同时保留所有可观察行为。

### 前置条件

- K6 完成，入库状态归属已清晰；
- 已列出 `SpanTracker` 全部消费方、线程使用、Repository 调用和缓存；
- 已理解 `ArchitectureRulesTest` 中 A19 的存量基线。

### 建议新增

优先放入 `knowledge/task/span/`：

- `IngestSpanRecorder`：best-effort 记录、Repository 写入和 duration 缓存；
- `IngestSpanTree`：阶段依赖闭包、树结构和级联取消所需的纯计算；
- `SpanHeartbeat`：root/stage 心跳及其生命周期。

纯值对象若确实无技术依赖，可继续留在 `domain/span`；不得把 Repository、Spring、Executor 或调度实现留在纯 domain。

### 实施步骤

1. 先给 `SpanTracker` 的敏感行为补测试或映射现有测试：
   - best-effort 写入失败不阻断主流程；
   - 阶段依赖闭包；
   - 级联取消范围；
   - root 与 stage 心跳差异；
   - duration 缓存命中和清理。
2. 提取 `IngestSpanTree`：
   - 尽量保持纯计算；
   - 不访问 Repository、线程池或 Spring；
   - 原样迁移依赖闭包和取消集合计算。
3. 提取 `IngestSpanRecorder`：
   - 保留原写入顺序、异常兜底和 duration 缓存；
   - 不顺手改缓存类型、过期策略或持久化批量策略。
4. 提取 `SpanHeartbeat`：
   - 明确谁创建、启动、停止心跳；
   - 保持 root/stage 条件和频率；
   - 任务结束、失败、取消时都按原路径停止；
   - 不新增独立未受控后台线程。
5. `SpanTracker` 可在迁移期做薄适配，但不得长期把原 694 行实现全部保留再叠加三个新类。
6. 逐个迁移消费方到新协作者，引用清零后删除 `SpanTracker`。
7. 更新 `ArchitectureRulesTest` A19：
   - 只调整因物理移动而变化的精确存量项；
   - 违例总数只能下降，不能借包移动增加豁免；
   - 不删除 A19 或放宽成无意义规则。
8. 更新相关包说明，说明 domain 中保留的纯类型与 task 中技术实现的分工。

### 行为不变量

- Span 记录仍为 best-effort，不因跟踪失败使入库失败；
- 依赖闭包、级联取消、心跳和 duration 一致；
- 任务结束后的资源清理一致；
- 状态机与 Pipeline 行为不因 Span 拆分改变。

### 定向测试

```bash
mvn -pl backend/app -am test -Dtest='KnowledgeSpanRepositoryTest,IngestStateGenerationTest,KnowledgeProcessWorkerTenantScopeTest,ArchitectureRulesTest'
```

如存在 SpanTracker 原测试，必须迁移并运行，而不是仅测 Repository。

### 完成标准

- 记录、树计算、心跳职责分离；
- 技术实现不再位于纯 domain；
- `SpanTracker` 引用清零并删除；
- A19 基线只减不增；
- 无新增后台线程或包环；
- 定向测试通过。

### 回退点

按记录、树、心跳三个提取步骤分别保留小变更集。若心跳生命周期有回归，优先只回退心跳提取，不要连状态机和队列一起改动。

---

## K8：拆分 FAQ 导入并消除协作者回引

### 目标

把 FAQ 导入的受理、执行、校验、替换计划和批次写入分开，使依赖单向、可注入、可测试。

### 前置条件

- K0 FAQ 行为基线完成；
- 已读取 `FaqImportService`、`FaqImportValidator`、`FaqImportBatchService` 及 FAQ 契约测试；
- 已确认 dry-run、replace、running 锁、taskId 和 CSV 的当前语义。

### 当前必须消除的结构

```java
this.validator = new FaqImportValidator(...);
this.batchService = new FaqImportBatchService(this, knowledgeRepository, tagRepository);
```

不得仅把上述两行移到另一个类继续手工构造，也不得保留 `FaqImportBatchService` 对父 Service 的 `this` 回引。

### 建议职责划分

- `FaqImportService`：受理、running 互斥、taskId、状态查询和入口编排；
- `FaqImportExecutionService`：异步/后台执行、进度、成功失败收口；
- `FaqAppendValidator` 或现有 Validator 的 append 部分：追加模式校验；
- `FaqReplaceValidator` 或现有 Validator 的 replace 部分：替换模式校验和计划生成；
- `FaqReplacePlan`：替换所需删除、保留、写入等纯计划数据；
- `FaqImportBatchService`：批次写入及与 Repository 的协作。

类名可根据当前代码适度调整，但职责不得重新混回一个 500 行以上的执行类。

### 实施步骤

1. 先拆纯数据与校验：
   - append 和 replace 的校验规则原样迁移；
   - replace 计划生成与执行分开；
   - 错误文案、行列号、CSV 编码和限制不变。
2. 提取执行服务：
   - 负责运行、进度和终态；
   - 受理服务只负责入口和互斥；
   - 明确谁释放 running 锁，成功、失败、异常均只释放一次。
3. 改造 `FaqImportBatchService`：
   - 所有 Repository、Tag 等依赖构造器注入；
   - 删除父 `FaqImportService` 参数；
   - 所需进度或上下文通过明确的方法参数、值对象或单向回调接口传递；
   - 优先使用明确参数，不新建通用事件总线。
4. 改造 `FaqImportService` 与 `FaqImportExecutionService`：
   - 所有 Validator、BatchService 和 ExecutionService 由 Spring 构造器注入；
   - 依赖方向保持“受理 → 执行 → 校验/批次”，不允许批次反向依赖受理。
5. 保持 dry-run：
   - 执行全部应有校验；
   - 不执行删除、写入或索引变更；
   - 返回计数和错误形状不变。
6. 保持 replace 顺序：
   - 计划中的删除、保留、写入和索引行为逐项对照原实现；
   - 不因拆类把删除提前到校验完成前；
   - 不改变事务覆盖范围。
7. 保持 taskId、进度、CSV 和错误文案。
8. 删除旧手工构造与循环依赖，检查没有字段注入、`@Lazy` 或 `ObjectProvider` 被用来掩盖可避免的循环。
9. 为 append、replace、dry-run、running 冲突和失败收口保留或补充定向测试。

### 行为不变量

- append/replace/dry-run 结果一致；
- running 互斥和 taskId 一致；
- replace 删除/保留/索引顺序一致；
- CSV、错误文案、行列号和进度一致；
- 事务和异步执行边界一致。

### 定向测试

```bash
mvn -pl backend/app -am test -Dtest='FaqContractTest,KnowledgeContractTest'
```

并加入 FAQ Validator、BatchService、导入互斥和 replace 的现有测试。

### 完成标准

- 受理、执行、校验、计划和批次写入职责清晰；
- 所有 Spring 协作者构造器注入；
- 无手工 `new FaqImportValidator(...)`；
- 无 `new FaqImportBatchService(this, ...)` 或其他 `this` 回引；
- 无循环依赖和新增异步行为；
- 定向测试通过。

### 回退点

先回退执行服务提取或校验提取中的单个步骤即可。若 replace 顺序回归，恢复原执行顺序并保留失败测试；不得通过刷新 FAQ 契约响应或改变错误文案来通过测试。

---

## 6. 测试与验证矩阵

### 6.1 任务级最小测试

| 任务 | 必须覆盖的行为 | 关键测试/检查 |
| --- | --- | --- |
| K0 | 当前契约、包结构基线 | `KnowledgeContractTest`、包检查脚本 |
| K1 | KB 默认值、绑定、查询、事务 | `KnowledgeBaseEnsureDefaultsTest`、KB 原测试 |
| K2 | KB 调用方与装配、门面删除 | KB 测试、`KnowledgeContractTest`、架构测试 |
| K3 | 文档创建、查询、post-commit、reparse | `KnowledgeFileServicePostCommitTest`、`KnowledgeParseServiceReparseOverridesTest` |
| K4 | 文档调用方、检索装配、启动恢复 | 文档测试、契约与架构测试 |
| K5 | 查询归位、窄端口、跨域边界 | `ContractBoundaryRulesTest`、`ArchitectureRulesTest` |
| K6 | attempt/CAS、上下文、图像装配、finalize | 四个入库定向测试及契约测试 |
| K7 | Span 持久化、闭包、取消、心跳、A19 | `KnowledgeSpanRepositoryTest`、Span 原测试、架构测试 |
| K8 | FAQ append/replace/dry-run/互斥 | `FaqContractTest` 及 FAQ 原测试 |

`-Dtest` 中的测试若在当前模块被重命名，应使用真实名称替换并记录；不得因为找不到测试就跳过该行为验证。

### 6.2 推荐分阶段命令

编译与测试准备：

```bash
mvn -B process-test-classes
```

契约：

```bash
mvn -pl backend/app -am test -Dtest='KnowledgeContractTest'
```

KB：

```bash
mvn -pl backend/app -am test -Dtest='KnowledgeBaseEnsureDefaultsTest'
```

文档：

```bash
mvn -pl backend/app -am test -Dtest='KnowledgeFileServicePostCommitTest,KnowledgeParseServiceReparseOverridesTest'
```

入库：

```bash
mvn -pl backend/app -am test -Dtest='IngestStateGenerationTest,KnowledgeProcessWorkerTenantScopeTest,KnowledgeProcessWorkerImageWiringTest,KnowledgeFinalizeAdapterTest'
```

FAQ 与 Span：

```bash
mvn -pl backend/app -am test -Dtest='FaqContractTest,KnowledgeSpanRepositoryTest'
```

架构：

```bash
mvn -pl backend/app -am test -Dtest='ArchitectureRulesTest,PackageRestructureBoundaryTest,ContractBoundaryRulesTest'
```

### 6.3 最终全量验收

所有任务完成后，从仓库根目录执行：

```bash
python3 scripts/checks/check-package-cycles.py
python3 scripts/checks/check-package-size.py
mvn -B clean verify
git diff --check
```

最终报告必须给出真实结果，不得只写“应通过”。若存在基线失败，必须提供本轮前后对照，并证明没有新增失败；不能把未运行写成通过。

### 6.4 契约保护

- 不运行 `-Dcontract.refresh`；
- 不更新响应金片来适配本轮改动；
- 不改路由、状态码、字段、错误码或错误文案；
- 不改 OpenAPI 文件、前端类型或数据库迁移脚本；
- 若契约测试失败，默认视为本轮结构改动造成回归，先修实现。

## 7. 架构验收与静态检查

### 7.1 引用清零检查

实施过程中使用全仓搜索确认：

```bash
git grep -n 'KnowledgeBaseService' -- backend/app/src/main backend/app/src/test
```

```bash
git grep -n 'KnowledgeService' -- backend/app/src/main backend/app/src/test
```

```bash
git grep -n 'KnowledgeCatalogPort' -- backend/app/src/main backend/app/src/test
```

```bash
git grep -n 'SpanTracker' -- backend/app/src/main backend/app/src/test
```

预期是主代码无旧类型引用；历史文档是否保留旧名称不影响代码验收，但当前包说明和架构测试不得引用已不存在的类。

### 7.2 禁止项检查

确认本轮 diff 不包含：

- `pom.xml` 中新增 JobRunr、Modulith 或队列依赖；
- `src/main/resources` 下 DDL、迁移或索引变化；
- Controller 路由和请求/响应 VO 的无意变化；
- 前端文件变化；
- wiki 顶层包迁移；
- `LegacySplitter` 算法重写；
- `-Dcontract.refresh` 产生的金片变化。

### 7.3 架构规则

- 跨域直连内部实现基线保持只减不增；
- `api` 只保留真实跨域契约，不追求固定接口数；
- `adapter` 不含 SQL/Wrapper 或文件细节；
- `domain` 不新增 Spring、Repository、Executor、JDBC 依赖；
- 包环检查通过；
- 包大小检查不通过时，先区分存量与新增，不得直接提高阈值掩盖本轮新增问题。

## 8. 风险与处理策略

| 风险 | 典型表现 | 处理策略 |
| --- | --- | --- |
| 拆类改变事务代理 | 原本提交后执行的动作提前、异常不回滚 | 对照 public 入口和自调用；恢复等价事务边界；运行 post-commit 测试 |
| 权限语义复制 | 不同 Service 出现不同 403/404 或 scope | 统一复用 `KnowledgeAccessService` / `KnowledgeAccessGuard`，删除副本 |
| 门面删早了 | 大量编译错误促使实施者扩大 diff | 严格先薄门面、再迁调用方、最后删除 |
| Bean 装配变化 | 引擎启动失败、条件 Bean 不创建 | 保持原 Bean 类型/名称/条件；为 `EngineAssemblyConfig` 加启动或装配测试 |
| 查询收回改变结果 | 排序、分页、隐藏 KB 或空值变化 | 逐行对照 Wrapper/SQL；保留原查询形状；使用契约测试 |
| 批量读取变 N+1 | 查询次数增加、性能下降 | 保留原批量查询，不用逐条 Service 调用替代 |
| 状态 CAS 回归 | 旧 attempt 又写入、重复 finalize | 状态机独占条件；运行 generation、Worker、Finalize 测试 |
| Span 拆分阻断主流程 | best-effort 异常向上抛出 | 保持原异常兜底；增加失败不阻断测试 |
| 心跳泄漏 | 任务结束后线程仍运行 | 明确生命周期所有者；所有终态停止；不新增线程池 |
| FAQ 循环依赖 | 使用 `@Lazy` 或手工 new 绕过 | 改为单向“受理→执行→校验/批次”；参数显式传递 |
| 架构基线扩员 | 搬包后新增豁免 | 只删除或替换已消失项，总数只减不增 |
| 范围蔓延 | 同 diff 出现 DDL、前端、算法或队列改动 | 停止并拆出本轮范围；未经所有者批准不得继续 |

## 9. 回退策略

1. K1/K3 的兼容门面是迁移期安全点；调用方迁移出问题时可恢复旧入口，不必回退全部职责拆分。
2. K2/K4/K5 的删除步骤必须独立放在对应任务末尾，便于只回退删除和引用迁移。
3. K6 状态机、K7 Span、K8 FAQ 分别形成独立变更集，不与前后任务混成不可拆分的大 diff。
4. 回退时只恢复本任务修改，不执行会覆盖所有者其他工作的广泛 `git reset`。
5. 出现行为回归时，优先恢复原实现顺序并保留失败测试，再重新做更小的结构提取。
6. 不以修改契约、放宽断言、增加架构豁免或刷新金片作为回退手段。

## 10. 最终验收清单

### 结构验收

- [ ] `KnowledgeBaseService` 已被具体职责 Service 替代，主代码引用清零，文件删除；
- [ ] `KnowledgeService` 已被具体文档用例替代，主代码引用清零，文件删除；
- [ ] Controller/Adapter 不再通过两个大门面进行多层纯转发；
- [ ] `EngineAssemblyConfig` 不再引用上述两个门面，原 Bean 装配语义不变；
- [ ] `KnowledgeCatalogAdapter` 不含 SQL/Wrapper 和直接文件细节；
- [ ] 复合 `KnowledgeCatalogPort` 在消费方清零后删除；
- [ ] 窄端口数量由真实消费场景决定，没有新增无意义接口；
- [ ] `IngestStateMachine` 独占状态流转与 CAS 条件，Worker 和 Pipeline 职责保留；
- [ ] `SpanTracker` 拆成记录、树计算、心跳职责，技术实现移出纯 domain；
- [ ] FAQ 无手工 new Spring 协作者、无 `this` 回引、无循环依赖；
- [ ] wiki 未做顶层物理搬包；
- [ ] 未强制拆 `KnowledgeSummaryService`、`ChunkQuestionService`、大 Repository 或 `LegacySplitter`。

### 行为验收

- [ ] REST 路径、请求、响应、错误码和错误文案未变；
- [ ] KB 隐藏、计数、creator、pin、provision、存储默认值未变；
- [ ] 文档创建、查询、Parse、File、Folder、Move、Clone、Recycle、BatchOps 未变；
- [ ] 权限、403/404、所有权和 API Key scope 未变；
- [ ] 入库状态、attempt/CAS、阶段、失败清理、富化计数和 wiki 收口未变；
- [ ] Span best-effort、闭包、取消、心跳和 duration 未变；
- [ ] FAQ dry-run、append/replace、互斥、taskId、CSV 和 replace 顺序未变；
- [ ] 无数据库、前端、OpenAPI、队列或依赖迁移混入。

### 构建验收

- [ ] 所有任务级定向测试实际运行并通过；
- [ ] `python3 scripts/checks/check-package-cycles.py` 通过；
- [ ] `python3 scripts/checks/check-package-size.py` 通过或有明确的既有基线说明；
- [ ] `mvn -B clean verify` 通过；
- [ ] `git diff --check` 通过；
- [ ] 未使用 `-Dcontract.refresh`；
- [ ] 架构基线只减不增。

## 11. 实施报告模板

实施 Agent 完成后，在最终回复中按以下格式报告，不另写空泛总结：

```text
## 实施结果

- 完成任务：K0 ... K8（逐项标明完成/未完成）
- 实际修改的生产文件：...
- 实际修改的测试与架构规则：...
- 删除的类型：KnowledgeBaseService / KnowledgeService / KnowledgeCatalogPort / SpanTracker / ...
- 尚存旧引用：应为 0；若不为 0，列出原因和位置

## 关键结构变化

1. KB 命令、查询、绑定分别位于：...
2. 文档创建、查询分别位于：...
3. Catalog SQL、文件、转换分别归位到：...
4. 入库状态机位于：...
5. Span 三个职责位于：...
6. FAQ 依赖方向为：...

## 行为保护

- 权限：测试与结果
- 文档 post-commit/reparse：测试与结果
- 入库 attempt/CAS/finalize：测试与结果
- Span best-effort/心跳/取消：测试与结果
- FAQ dry-run/replace/互斥：测试与结果
- 契约：未刷新金片，测试与结果

## 实际执行的验证命令

- 命令：结果
- 命令：结果
- mvn -B clean verify：模块、测试数、失败/错误/跳过数
- 包检查与 git diff --check：结果

## 偏离与遗留

- 对方案的任何偏离及原因：...
- 未完成任务和阻塞：...
- 后续按需项：仅列建议，不混入本轮改动
```

## 12. 后续独立专项，不属于本轮验收

以下事项只有在本轮完成并由所有者另行发起后才评估：

1. JobRunr 或任务调度机制迁移；
2. `KnowledgeSummaryService`、`ChunkQuestionService` 的进一步职责拆分；
3. 大 Repository 按查询族拆分；
4. `LegacySplitter` 算法重构；
5. Modulith、领域事件、RLS、ID 和软删模型；
6. REST 资源命名或前端契约演进；
7. wiki 是否需要独立顶层模块。

这些专项不得作为本轮“顺手完成”的内容，也不得阻塞本轮可读性重构的交付。
