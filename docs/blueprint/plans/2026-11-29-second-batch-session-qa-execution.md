# 第二批重构实施与验收方案

> **历史快照**：本文记录当时的设计/执行计划，其中的路径、数字与状态不保证与当前代码一致；当前事实以 README、`docs/architecture/` 与代码为准。

> 主题：第一批验收加固＋Session QA 主链路拆分
> 日期：2026-11-29
> 用途：交给执行 Agent 直接实施，不是继续只做分析。
> 工作区：`/Users/billy/ragagent`

## 1. 任务目标

本批依次完成两组目标：

1. **把第一批的三个评审缺口变成长期防回退能力**：
   - 真实 PostgreSQL 测试直接覆盖 `KnowledgeTagRepository` 的新引用统计值对象。
   - CI 强制目标 PostgreSQL IT 实际执行且无跳过，不再只打印汇总。
   - 根 POM 模块清单与架构源码扫描清单自动对账。
2. **拆分 Session QA 主链路**：
   - 先为三个主入口补表征测试。
   - 消除 QA 解析协作者对整个 `SessionKnowledgeQaService` 的宿主回引。
   - 分离执行计划装配、Pipeline 执行和无 LLM 知识搜索。
   - 保留 `SessionKnowledgeQaService` 作为兼容门面，不改变现有 API、事件顺序、降级、取消和观测语义。

执行顺序固定为：

```text
WP0 现状保护
→ WP1 Repository 真实 PG 直测
→ WP2 CI 无跳过硬门槛
→ WP3 源码扫描模块对账
→ WP4 QA 表征测试
→ WP5 QA 依赖去宿主回引
→ WP6 QA 主流程拆分
→ WP7 总验收与回报
```

**WP1–WP3 未完成前，不得开始 WP5/WP6 的生产代码移动。**

## 2. 已验证的起始状态

以下结果已由审查方独立复现，执行 Agent 不需要把第一次全量验收重复跑两遍，但本批结束前必须重新运行最终验收：

- 当前分析／实施分支为 `v0.11.8`，第一批改动仍可能全部处于未提交状态；执行时以 `git status` 为准。
- 第一批 `mvn clean verify`：**4449 个测试，0 失败、0 错误、0 跳过，BUILD SUCCESS**。
- 第一批真实 PostgreSQL IT：**19 个测试，0 失败、0 错误、0 跳过**。
- PostgreSQL 使用 `paradedb/paradedb:v0.22.2-pg17`，与 `docker-compose.yml` 一致；实际运行为 PostgreSQL 17.9。
- 完整迁移目录为 `migrations/versioned`；当前是 10 个迁移文件，版本到 V12，V6/V7 不存在。
- Tenant 类型化、协作者容器化、KV Controller 拆分和 KnowledgeTag 值对象改造已在工作区。
- 出厂 `application.yml` 的 tenant-line 是 `auto`；Java 注解兜底才是 `off`。两种配置均有测试，不得再把它误写成“出厂 off”。
- 第一批新增 CI job 尚未有实际 CI 运行证据；真实 E2E／检索对拍也未运行。
- 构建曾提示 8083 开发服务加载旧产物。执行 Agent 不得为本批自行终止或重启用户服务；需要手工验证时先征得发起者同意。

## 3. 执行契约

- 在当前第一批差异之上增量工作，**禁止 reset、清理、覆盖、格式化或提交第一批改动**。
- 不得自行 Git commit／push；如需 CI 实跑，由发起者决定提交和推送方式。
- 所有修改限制在工作区。不得修改用户级 Docker、Testcontainers、Maven 或其他环境配置。
- 不做全仓格式化，不顺手处理无关域，不通过更新快照或放宽断言消除失败。
- 每个 WP 保持独立、可审查的差异；生产行为修复必须与结构重构分开标识。
- 保持现有 URL、HTTP 状态码、错误码、JSON 契约、Pipeline 阶段及顺序、事件顺序、降级、取消和观测行为。
- 保持 tenant-line、Guard、RLS、TenantAwareDataSource 及其默认配置不变。
- 不处理 AgentEngine 的 9 条回引，不清扫剩余 44 个控制器类型条目，不迁移全部注解 SQL。
- 不升级 Spring Boot／Flyway，不引入新框架。Flyway 对 PostgreSQL 17 的支持警告另开依赖任务。
- 不修改前端，不修改 API 前缀，不改变 ID 策略。
- 无 Docker、测试未执行、测试跳过或 E2E 不可用时，必须如实报告；不得写成通过。

## 4. 重点文件地图

| 关注点 | 文件 |
|---|---|
| PostgreSQL 主测试 | `backend/app/src/test/java/com/ragagent/persistence/PostgresTenantIsolationIT.java` |
| tenant-line auto 测试 | `backend/app/src/test/java/com/ragagent/persistence/PostgresTenantLineAutoIT.java` |
| PostgreSQL 测试基座 | `backend/app/src/test/java/com/ragagent/persistence/PostgresTenantIsolationInfra.java` |
| KnowledgeTag 仓储 | `backend/app/src/main/java/com/ragagent/knowledge/repository/KnowledgeTagRepository.java` |
| 引用统计值对象 | `backend/app/src/main/java/com/ragagent/knowledge/domain/KnowledgeTagReferenceCount.java` |
| KnowledgeTag Mapper | `backend/app/src/main/java/com/ragagent/knowledge/mapper/KnowledgeTagMapper.java` |
| CI | `.github/workflows/ci.yml` |
| 源码根夹具 | `backend/app/src/testFixtures/java/com/ragagent/arch/SourceRoots.java` |
| 根模块清单 | `pom.xml` |
| 域与源码规则 | `backend/app/src/test/java/com/ragagent/arch/PackageRestructureBoundaryTest.java` |
| 代码级架构规则 | `backend/app/src/test/java/com/ragagent/arch/ArchitectureRulesTest.java` |
| QA 主门面 | `backend/app/src/main/java/com/ragagent/session/service/SessionKnowledgeQaService.java` |
| QA 解析门面 | `backend/app/src/main/java/com/ragagent/session/service/SessionQaResolution.java` |
| QA 降级 | `backend/app/src/main/java/com/ragagent/session/service/SessionQaFallback.java` |
| KB 范围 | `backend/app/src/main/java/com/ragagent/session/service/QaKbScope.java` |
| 模型选择 | `backend/app/src/main/java/com/ragagent/session/service/QaModelSelection.java` |
| mention／tag 收敛 | `backend/app/src/main/java/com/ragagent/session/service/QaMentionTagScope.java` |
| 检索目标构建 | `backend/app/src/main/java/com/ragagent/session/service/QaSearchTargets.java` |
| Agent 覆盖 | `backend/app/src/main/java/com/ragagent/session/service/QaChatManageOverrides.java` |
| Web 参数 | `backend/app/src/main/java/com/ragagent/session/service/QaWebSearchParams.java` |
| ChatManage 装配 | `backend/app/src/main/java/com/ragagent/session/service/ChatManageFactory.java` |
| 请求装配 | `backend/app/src/main/java/com/ragagent/session/service/QaRequestAssembler.java` |

现有相关测试包括但不限于：

- `SessionKnowledgeQaKbScopeTest`
- `SessionKnowledgeQaServiceAgentModeTest`
- `SessionQaResolutionSearchTargetsTest`
- `SessionQaResolutionOverridesTest`
- `QaTurnExecutorNormalFailureTest`
- `PipelineLifecycleRecordingTest`
- `PipelineCoreRecordingTest`
- `SearchRecordingTest`

审查时未找到直接调用 `knowledgeQA`、`knowledgeQAByEvent`、`searchKnowledge` 的测试。执行 Agent 应先重新搜索确认，不得把间接覆盖当成主入口覆盖。

---

## WP0：保护第一批差异并建立本批基线

### 执行清单

- [ ] 记录分支、`git status --short`、未提交差异和暂存区状态。
- [ ] 明确哪些文件属于第一批；本批报告单独列出新增修改，不能把两批混成一个不可审查差异。
- [ ] 确认 `TenantManagementService` 中 `loadFailedCode` 删除仍保留。
- [ ] 确认第一批 4449 单测和 19 PG IT 是已知基线，不将后续失败预先归因于环境。
- [ ] 重新搜索三个 QA 主入口的测试调用点，列出已有覆盖和空白。
- [ ] 记录当前 QA 公开方法、嵌套类型及外部调用方，形成兼容清单。

### 验收条件

- 第一批差异完整保留。
- QA 主流程的公开签名和调用方有清单。
- 本批目标测试名称、现有覆盖和需新增测试明确。
- WP0 不修改生产代码。

---

## WP1：让真实 PostgreSQL 测试直接覆盖 KnowledgeTagRepository

### 目标

验证的不只是 Mapper／SQL／RLS，还包括 `KnowledgeTagReferenceCount` 的创建、批量合并和零值补齐。

### 执行清单

- [ ] 将 `KnowledgeTagRepository` 加入 `PostgresTenantIsolationIT` 的测试上下文并注入。
- [ ] 优先复用现有 `seedTag`、`seedKnowledge`、`seedChunkWithTag` 和租户上下文辅助方法。
- [ ] 对 `countReferences` 直接覆盖：零引用、仅知识引用、仅 Chunk 引用、两类同时存在。
- [ ] 对 `batchCountReferences` 直接覆盖：知识／Chunk 两行合并为同一个值对象。
- [ ] 验证批量入参中的无引用、缺失和跨租户 ID 返回约定的零值，而不是 `null`。
- [ ] 验证重复 ID 的 Map 键行为；只固定当前约定，不新增未定义的 null 入参语义。
- [ ] 验证软删知识和软删 Chunk 不计入，保留现有 Mapper 层断言或明确迁移为 Repository 层断言。
- [ ] 跨租户数据应尽量使用相同 `kbId`，或增加无租户谓词的 JDBC 对照，避免因为 A／B 使用不同 `kbId` 而天然查不到、造成隔离假阳性。
- [ ] 如果 Repository 测试暴露实现缺陷，先单独建立失败测试和最小修复，再继续其他结构工作。

### 验收条件

- 新增测试实际调用 `countReferences`／`batchCountReferences`，不只是调用 Mapper。
- 所有数据组合有明确断言，测试报告无跳过。
- 生产代码若无需变更，则不为了测试而变更。
- 最终 PG 用例数允许大于 19；不得为了维持旧数字删除测试。

---

## WP2：CI 强制 PostgreSQL IT 实际执行且无跳过

### 目标

防止未来因环境变量、测试命名、JUnit 条件或报告缺失而形成“构建绿但隔离没跑”。

### 执行清单

- [ ] 保留现有 CI 的 IT 源码发现检查，但不能只依赖 `class ...IT` 文本数量。
- [ ] 新增一个使用 Python 标准库的校验脚本，建议位置：`scripts/dev/verify-pg-tenant-isolation-reports.py`；也可使用等价的现有测试基础设施。
- [ ] 校验以下两个报告必须存在：
  - `TEST-com.ragagent.persistence.PostgresTenantIsolationIT.xml`
  - `TEST-com.ragagent.persistence.PostgresTenantLineAutoIT.xml`
- [ ] 每份报告必须满足 `tests>0`、`failures=0`、`errors=0`、`skipped=0`。
- [ ] 两份报告缺失、XML 不可解析、测试数为 0 或存在 skipped，脚本均非零退出。
- [ ] 不把 19 写成永久固定值；新增合理测试不应要求修改硬编码总数。可通过报告存在、每类 tests>0 和 skipped=0 防漏跑。
- [ ] CI 在 Maven 命令后执行该脚本；汇总日志可保留，但不能替代断言。
- [ ] 本地实际执行一次脚本的成功路径；用一个临时、隔离的报告目录验证缺文件／skipped 时失败，不修改真实测试报告来制造假绿。

### 验收条件

- 当前真实报告通过脚本。
- 缺文件、0 测试和 skipped 的负向探针均能失败。
- CI 步骤顺序和环境变量清晰，无隐藏跳过。
- 未提交／推送前，不得声称新 CI job 已在 GitHub 通过。

---

## WP3：根 POM 模块与 SourceRoots 自动对账

### 目标

防止未来新增或重命名 Maven 模块后，源码规则再次静默少扫。

### 执行清单

- [ ] 新增 `SourceRootsTest`，或把等价测试放入现有架构测试类。
- [ ] 从仓库根 `pom.xml` 的 `<modules>` 读取实际模块集合。
- [ ] 与 `SourceRoots` 的五个扫描模块做集合对账，而不是只比较数量。
- [ ] 对根 POM 中存在但未扫描的模块，默认失败；确属不需要扫描的非后端模块，必须进入单独、带理由的显式清单。
- [ ] 对 SourceRoots 中已不存在或没有对应主源码目录的模块，测试必须失败并给出模块名。
- [ ] 同时断言返回的主源码根均真实存在且位于预期模块内。
- [ ] 不引入 Maven Model、XML 第三方库等新依赖；使用现有 JDK／测试能力即可。
- [ ] 若使用 XML 解析，禁用外部实体和外部 DTD；若使用轻量文本解析，必须只读取 `<modules>` 区块，避免误读插件配置里的其他 `<module>`。

### 验收条件

- 当前五个模块对账通过。
- 新增根模块未登记、扫描模块失效两类探针均可被测试发现。
- A5、A9 等依赖 SourceRoots 的现有规则继续通过。
- 不借本 WP 调整任何业务包。

---

## WP4：Session QA 主入口表征测试

### 目标

在搬动代码之前，把现有行为变成可重复、可定位的测试证据。

### 必须保护的公开入口

```java
knowledgeQA(QaRequestAssembler.QaRequest req, EventBusInterface eventBus)
knowledgeQAByEvent(ChatManage chatManage, List<PipelineEventType> eventList)
searchKnowledge(...)
```

`SessionKnowledgeQaService` 上现有的 Resolution 委托方法、公开静态方法和公开嵌套类型也要先登记调用方，不得因为本批目标而直接删除。

### 表征矩阵

#### A. 请求装配与 Pipeline 选择

- [ ] 纯聊天：无 KB／知识／tag 检索范围且未启用 WebSearch。
- [ ] 有／无历史时，`LOAD_HISTORY` 条件一致。
- [ ] RAG：固定 `QUERY_UNDERSTAND → CHUNK_SEARCH_PARALLEL → CHUNK_RERANK → ... → INTO_CHAT_MESSAGE → CHAT_COMPLETION_STREAM` 的现有相对顺序。
- [ ] WebSearch 开启时才加入 `WEB_FETCH`。
- [ ] DataAnalysis 仅按现有条件加入。
- [ ] Agent 解析仍由 `agentResolver.resolveInto(req)` 执行且次数不变。
- [ ] 模型视觉能力、VLM ID、fallback 缺省 `fixed` 和 ChatManage freeze 时机保持不变。
- [ ] 无视觉能力时图片描述、引用上下文和附件提示词的拼接保持原顺序与内容。

#### B. 事件执行、降级与取消

- [ ] 各事件按输入列表顺序触发，不重排、不去重。
- [ ] 引用事件仍在 `CHAT_COMPLETION_STREAM` 前发出。
- [ ] `SEARCH_NOTHING` 走现有 fallback 并返回，不被当成普通错误。
- [ ] 其他 `PluginError` 的异常类型、cause 和描述保持。
- [ ] 用户停止探针和线程 interrupt 的优先级、错误文案及触发位置保持。
- [ ] `CANCEL_PROBE` 在正常返回和异常路径都清理。
- [ ] `SessionLookupScope` 的标记和清理由原有属主负责；不得在 Runner 中新增一份不一致的清理逻辑。

#### C. 观测

- [ ] `qa.setup` 的创建、输出字段和 finish 时机不变。
- [ ] 阶段 Span 的跳过规则、名称、event_type、session_id 和错误描述不变。
- [ ] `CHAT_COMPLETION_STREAM` 不额外套阶段 Span。
- [ ] 检索和 QueryUnderstand 进度开始／结束条件不变。
- [ ] 如果当前异常分支本身没有 finish，不得借“重构”偷偷改变；如认定是缺陷，单独记录并修复。

#### D. searchKnowledge

- [ ] 缺少租户上下文的现有异常保持。
- [ ] 无检索目标返回空列表。
- [ ] RetrievalConfig 缺省值、无效值回退和 Rerank 模型选择不变。
- [ ] ChatManage 的 tenant、query、user、KB／知识／tag 目标和 freeze 行为不变。
- [ ] 搜索事件顺序固定为 `CHUNK_SEARCH → CHUNK_RERANK → CHUNK_MERGE → FILTER_TOP_K`。
- [ ] `SEARCH_NOTHING` 返回空列表；其他错误保持 `SessionCode.QA_PIPELINE_FAILED`／500。
- [ ] merged results 为 null 时返回空列表，非 null 时保持原结果顺序和内容。

### 测试实现要求

- 使用现有 Mockito／Recording 测试模式，优先构造可控的 EventManager 和端口替身。
- 记录事件、ChatManage 关键字段、fallback 调用、取消和异常，不只断言“没报错”。
- 不为测试方便把私有／包私有实现随意改成 public。
- 不引入真实模型或外部检索服务作为单元测试前置条件。
- 新测试必须在生产代码移动前通过，并保留其前置／后置执行证据。

### 验收条件

- 三个主入口均有直接测试。
- 上述行为矩阵有测试或有明确“不适用”的理由。
- 新增测试对当前实现全绿，无快照重写。
- WP4 不改变生产行为。

---

## WP5：消除 QA 解析协作者的宿主回引

### 目标

让协作者只看到自己需要的端口和协作者，不再持有整个 `SessionKnowledgeQaService`。

### 已确认的宿主字段

以下四类均持有 `private final SessionKnowledgeQaService service`：

- `QaModelSelection`
- `QaKbScope`
- `QaMentionTagScope`
- `QaSearchTargets`

`SessionQaResolution` 也通过构造函数接收整个宿主；`QaChatManageOverrides` 还调用宿主静态方法。应一并检查直接依赖，而不是只删字段后留下隐蔽静态回引。

### 执行清单

- [ ] 按类列出实际使用的宿主字段和方法，不凭类名猜依赖。
- [ ] 将每个协作者改为接收实际需要的窄端口／值对象／其他协作者。
- [ ] `SessionQaResolution` 改为接收窄依赖或已装配协作者，不再接收 `SessionKnowledgeQaService`。
- [ ] 可继续使用包私有协作者和显式构造，不要求全部变成 Spring Bean；无生命周期／AOP 需求时不要增加容器魔法。
- [ ] 将四类共用的纯集合／scope 辅助函数迁到内聚的包私有支持类；不要新建泛化 `Utils`。
- [ ] `isAgentMode` 等静态回调迁到合适的 QA 支持面；如外部调用方仍需宿主静态方法，可保留纯委托。
- [ ] `substringByCodePoints` 有其他模块消费，本批不因 QA 拆分擅自迁移或修改其公开签名。
- [ ] `KnowledgeResolution`、`SearchTargetView` 等公开数据形状本批可暂留原位置，避免把去宿主回引扩大成全仓签名迁移。
- [ ] 保持 `SessionKnowledgeQaService` 对现有调用方的公开方法签名和返回类型不变。

### 架构防回退

- [ ] 新增 ArchUnit 规则：上述解析协作者及 `SessionQaResolution` 不得通过字段或构造器持有 `SessionKnowledgeQaService`。
- [ ] 对 `QaChatManageOverrides` 等无字段协作者，增加直接依赖检查或等价的精准规则，防止通过静态调用重新耦回宿主。
- [ ] 规则应有实际扫描面和明确目标列表；目标类改名或消失时必须使规则失败，不能空扫变绿。
- [ ] 不使用宽泛基线掩盖新增回引。

### 验收条件

- 四个宿主字段全部删除。
- `new SessionQaResolution(this)` 不再存在。
- QA 协作者可以脱离整个门面进行窄装配测试。
- WP4 表征测试全部通过，公开 API 未变。

---

## WP6：拆分 QA 执行计划、Pipeline Runner 与知识搜索

### 总体原则

保留 `SessionKnowledgeQaService` 作为兼容门面，但把不同职责移到内聚协作者。不得只把大方法原样搬到另一个同样臃肿的类。

### A. 执行计划装配

- [ ] 从 `knowledgeQA` 分离 KB／模型／租户解析、ChatManage 装配和 Pipeline 选择。
- [ ] 建立明确的执行计划对象，承载已确定的 ChatManage 引用、事件列表和必要观测元数据。
- [ ] 如果计划对象持有可变的 ChatManage，只能在文档中称其字段／结构不可变，不得虚假宣称整个计划深度不可变。
- [ ] `SessionLookupScope`、请求级取消 ThreadLocal 和 setup Span 的属主必须唯一、清晰。
- [ ] 保持 `agentResolver`、resolution、ChatManageFactory、freeze 和事件列表的调用顺序。

### B. Pipeline Runner

- [ ] 将 `knowledgeQAByEvent` 的事件循环迁到独立 Runner，门面保留同名委托。
- [ ] Runner 负责事件顺序、PluginError、fallback、进度和阶段观测。
- [ ] 取消判据以明确参数或窄接口传入；ThreadLocal 的设置／移除留在请求入口，不在多个类复制。
- [ ] 保留引用事件先于回答流、SEARCH_NOTHING 提前返回、取消先于检索无结果判定等既有顺序。
- [ ] Runner 不拥有 HTTP 请求／响应，不新增 Servlet 依赖。

### C. searchKnowledge

- [ ] 在 A／B 完成且测试通过后，将无 LLM 的搜索装配和四阶段事件循环迁入内聚协作者。
- [ ] 门面保留原 `searchKnowledge` 方法并委托，调用方不变。
- [ ] 可复用 Runner 的窄能力时才复用；不得为了复用而把两条流的错误和进度语义强行统一。
- [ ] RetrievalConfig 读取、Rerank 选择和结果形状保持不变。

### D. 门面收尾

- [ ] 门面只保留兼容入口、必要请求级上下文管理和协作者委托。
- [ ] 不以剩余行数作为唯一目标，不为了降行数引入深继承、通用上下文 Map 或 god context。
- [ ] 不因方法搬迁新增 method-length／parameter-count 例外；确需调整基线键时，必须证明是同一逻辑搬迁且未增长。
- [ ] 不批量改动无关 Session 类。

### 验收条件

- 三个主入口的公开签名、异常和返回类型不变。
- 执行计划、Runner 和搜索协作者职责明确，可以分别测试。
- 事件、降级、取消、观测、ThreadLocal 行为与 WP4 表征一致。
- 没有新增宿主回引或架构基线放宽。

---

## WP7：总验收、CI／E2E 边界与回报

### 目标测试

先运行第一批架构／合同回归和本批新增测试。类名以实际新增文件为准，例如：

```bash
mvn -pl backend/app -am test \
  -Dtest=SourceRootsTest,ArchitectureRulesTest,PackageRestructureBoundaryTest,TenantCatalogContractTest,KnowledgeTagRelationTenantTest,DomainCodeMessagesTest,OpenApiExportTest,SessionKnowledgeQaKbScopeTest,SessionKnowledgeQaServiceAgentModeTest,SessionQaResolutionSearchTargetsTest,SessionQaResolutionOverridesTest,QaTurnExecutorNormalFailureTest \
  -Dsurefire.failIfNoSpecifiedTests=false
```

本批新增的 QA 表征、Runner、Repository 和报告校验测试必须显式加入上述目标套件或另一个可复现命令，不能因为未写进示例而被漏跑。

### 真实 PostgreSQL

```bash
RAGAGENT_PG_IT=true mvn -pl backend/app \
  -Dit.test='PostgresTenantIsolationIT,PostgresTenantLineAutoIT' \
  failsafe:integration-test failsafe:verify

python3 scripts/dev/verify-pg-tenant-isolation-reports.py
```

要求：

- 完整迁移实际执行。
- 两类 IT 均有报告，0 失败、0 错误、0 跳过。
- 新增 Repository 直测实际计入执行数。
- 无 Docker 时标记阻塞，不跳过验收。

### 全量验收

```bash
mvn clean verify
git diff --check
```

- 全量测试必须 0 失败、0 错误；任何 skipped 都要解释并判断是否合法。
- 第一批 4449 是历史基线，不要求本批保持同一数字，但不得通过删除测试降低数字。
- 运行现有相关 Golden Contract 和 OpenAPI；本批预期无 API 快照变化。
- 检查最终差异没有覆盖第一批，也没有无关格式化。

### CI 与真实 QA／检索

- 若执行 Agent 未获提交／推送授权，明确写“CI 未运行”；由发起者后续推送并确认 `pg-tenant-isolation-it` job。
- 盘点现有可运行的 QA／检索 E2E，优先执行一条覆盖纯聊天和一条 RAG 的链路。
- 外部 Milvus／Weaviate 或真实模型不可用时，记录缺失环境和未验证范围。
- Recording／MockMvc 集成测试可以证明编排行为，但不能冒充真实检索引擎对拍。
- 若真实 QA／检索完全未运行，本批最多报告“结构与本地自动化验收完成”，不得报告“所有运行时验收完成”。

## 5. 风险停止条件

出现以下任一情况时，暂停受影响的结构工作并先回报：

1. 第一批既有测试在本批修改前已经无法复现通过。
2. PostgreSQL 测试出现跨租户泄漏、迁移差异或被跳过。
3. 为移动 QA 代码必须改变公开签名、Pipeline 顺序、事件顺序或错误语义。
4. 某条分支没有表征测试且无法可靠构造；先补测试，不直接搬。
5. 发现当前实现的独立正确性缺陷；单独建失败测试和最小修复，不混入“纯重构”。
6. 需要修改用户级环境、重启用户服务或提交／推送才能继续；先取得发起者许可。

## 6. 执行 Agent 最终回报格式

```text
1. 总体状态
   - 完成 / 部分完成 / 阻塞
   - 分支、工作区和第一批差异保护情况

2. 验收加固
   - Repository PG 直测场景与实际用例数
   - CI 报告硬门槛及负向探针结果
   - SourceRoots 与根 POM 对账结果

3. QA 表征
   - 三个主入口的测试文件和覆盖矩阵
   - 未覆盖分支及理由

4. 结构改造
   - 删除的四个宿主字段及 SessionQaResolution 构造回引
   - 新增执行计划、Runner、搜索协作者及职责
   - 公开签名／嵌套类型的兼容处理

5. 行为或正确性变化
   - 默认应为无
   - 如有，单独列出缺陷、最小修复和回归测试

6. 测试证据
   - 目标测试命令与结果
   - PostgreSQL 迁移、用例、失败／错误／跳过数
   - mvn clean verify 结果
   - git diff --check 结果

7. 未运行与剩余风险
   - CI 是否实际运行
   - 真实 QA／检索 E2E 是否实际运行
   - 环境限制和后续事项

8. 文件变更
   - 区分第一批已有文件、本批生产代码、测试、CI／脚本、文档
```

## 7. 本批完成定义

只有同时满足以下条件，才能标记本批代码实施完成：

1. 第一批差异完整保留，没有范围外修改。
2. Repository 新值对象已被真实 PostgreSQL 测试直接覆盖。
3. CI 对目标 PG 报告有存在、非零执行和零跳过硬断言，负向探针有效。
4. SourceRoots 与根 POM 模块集合自动对账，扫描失效会失败。
5. 三个 QA 主入口在重构前后均有直接表征测试。
6. 四个 QA 协作者宿主字段和 `SessionQaResolution` 构造回引全部移除。
7. 执行计划、Pipeline Runner 和搜索职责完成拆分，兼容门面公开签名不变。
8. 目标测试、真实 PG、全量 Maven 和差异检查实际通过，无隐藏跳过。
9. CI 与真实 QA／检索的执行状态如实披露；未运行不等于通过。

---

## 8. 实施结果与审查结论（2026-11-29 收尾批回写）

### 8.1 已完成项

- WP0～WP7 全部完成；第二批主体改动以 6 个提交落库（`fad8bccf4` PG 直测 / `99cf1e1f1` CI 门槛 / `92ccabf1e` SourceRoots 对账 / `31e937e83` QA 表征 34 条 / `17b0172d3` QA 主链路拆分 / `02d5dfa5d` 方案回写），执行时未 push。
- 四个 QA 协作者宿主字段、`new SessionQaResolution(this)` 与静态宿主回引全部移除；A22 显式清单规则落位（负向探针实证红→还原绿）。
- 门面 680→227 行；执行计划装配（拥有 qa.setup span 生命周期）、Pipeline Runner（取消探针显式传参）、无 LLM 搜索执行器三协作者职责拆开。

### 8.2 执行时的测试证据

- 目标测试套件：118 条，0 失败、0 错误、0 跳过（含新增 QA 表征 34 条）。
- 真实 PostgreSQL：`PostgresTenantIsolationIT` 20 条 + `PostgresTenantLineAutoIT` 3 条 = 23 条，全部执行、0 失败 0 跳过；报告硬门槛脚本 exit=0（负向探针五类实证 exit=1）。
- `mvn clean verify`：BUILD SUCCESS；app 模块 **4487** 条（第一批是 4449，勿混用）；五模块合计 **5504** 条，0 失败 0 错误。
- 守卫 57 条全绿；`git diff --check` 干净。

### 8.3 有意偏差与后续修正（收尾批处理）

- **setup Span 顺序偏差（保留）**：`qa.setup` 在 `QaExecutionPlanAssembler` 内先行 finish，`SessionLookupScope.mark()` 在其后由门面执行——qa.setup 只描述请求装配段，会话查询作用域从事件处理入口开始生效；标记/清理属主保持门面唯一。生产注释已按"现在时"口径登记。
- **stageDuration 收尾顺序修正**：Runner 初拆时把耗时取值放到了进度窗口收尾之前，收尾批已恢复为"先收尾进度窗口、后取耗时"，属观测正确性修正。

### 8.4 未运行边界（如实披露）

- **CI 未运行**：提交保留在本地，未 push，GitHub 上的 `pg-tenant-isolation-it` job 与报告门槛步骤无实跑证据。
- **真实模型／检索 E2E 未运行**：外部引擎与真实模型不可用；本批结论为"结构与本地自动化验收完成"。
- 收尾批（同日）又补 3 条表征（freeze×2、取消优先级×1）与 PG"已存在但零引用"场景，执行后 app 数字以收尾批方案文档的最终验收为准。
