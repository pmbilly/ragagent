# 三引擎包结构最小返工实施方案

> **历史快照**：本文记录当时的设计/执行计划，其中的路径、数字与状态不保证与当前代码一致；当前事实以 README、`docs/architecture/` 与代码为准。

日期：2026-12-01  
性质：实施复查后的最小范围返工，交给执行 Agent 独立完成  
前置方案：`2026-12-01-engine-package-clarity-execution.md`

## 0. 背景与结论

上一轮主体迁移已经完成，且以下命令实测通过：

```bash
mvn -f pom.xml -pl backend/app -am verify
```

结果为五个模块全部 `SUCCESS`，app 共 4575 个测试，0 失败、0 错误、0 跳过。

本轮不重做主体迁移，只处理四个验收问题：

1. `SearchTextUtil` 仍被放入 `retrieval.api.support`；
2. `TenantRetrievalSettings` 仍暴露不透明 `Object`；
3. `SkillCatalog` 仍混入技能管理面类型；
4. SCC 基线扩员需要按明确裁决登记，同时清理残留包说明。

本轮目标是让包职责和 API/SPI 契约真正清晰，不是继续追求文件位置逐字一致。

## 1. 已确认保留的结构，禁止返工

以下结构已经合理，不得为了匹配旧目标表再次移动：

- `agentengine.react` 整组及根包仅保留 `AgentEngineFactoryImpl`；
- `ConversationAssembler`、`ContextDebugEmitter` 留在 `react`；
- `agentengine.api.SteerSink` 留在 API，避免 `api ⇄ spi` 包环；
- `modelruntime.provider.chat|anthropic|asr|vlm` 单一 provider 树；
- `modelruntime.assembly`；
- `modelruntime.api.ModelContext/ModelContextFactory/ModelContextStream` 与内部 `modelruntime.context` 的现有分工；
- `retrieval.hybrid` 命名；
- `VectorStoreService` 留在引擎存储层；
- `SourceToolCodec.Host` 窄口方案；
- `KnowledgeSearchSourceAdapter` 的组合方式；
- 不新增 `ModelCredentialReader`。

不得借本轮返工重写 ReAct、模型流、混合检索、工厂体系或 PGroonga SQL。

## 2. P0：将 SearchTextUtil 迁到 framework 中立文本层

### 2.1 目标位置

```text
backend/framework/src/main/java/com/ragagent/framework/text/SearchTextUtil.java
```

目标包名：

```java
package com.ragagent.framework.text;
```

选择 framework 的原因：该工具同时被 retrieval 和多个 app 业务域使用；留在 retrieval 内却允许 app 依赖内部 `support`，会破坏“app 只依赖引擎 api/spi”的边界。把它放入 `api.support` 又会让 API 变成内部算法收容包。

### 2.2 实施步骤

1. 将 `retrieval/api/support/SearchTextUtil.java` 移至上述 framework 位置。
2. 保留全部算法和公开方法签名，不做分词、哈希、Jaccard、正则或空白处理行为重写。
3. 全仓 import 从：
   ```java
   com.ragagent.retrieval.api.support.SearchTextUtil
   ```
   改为：
   ```java
   com.ragagent.framework.text.SearchTextUtil
   ```
4. 至少核对以下消费方：
   - `QdrantRetrieveRepository`；
   - `MessageSuggestionPipeline`；
   - `QueryTokenizer`、`SearchResultNormalizer`；
   - `PluginMerge`、`PluginRerank`；
   - `FaqSnippet`；
   - `Rec46cSupport`、`SearchRecordingTest`、`SearchUtilTest`。
5. 删除整个空目录 `retrieval/api/support`，包括其 `package-info.java`。
6. 更新 `framework/text/package-info.java`：说明 `SearchTextUtil` 只持有进程级可替换分词器，不持有请求、租户或检索状态；不要继续笼统声称包内所有类都绝对无状态。
7. 更新引用旧包路径的注释和架构测试。

### 2.3 守卫调整

修改 `EnginePackageLayoutTest`：

- 断言 `retrieval/api/SearchTextUtil.java` 不存在；
- 断言 `retrieval/api/support/SearchTextUtil.java` 不存在；
- 断言 `framework/text/SearchTextUtil.java` 存在；
- 不再把 `api.support` 固化为正确位置。

### 2.4 验收

- 全仓不再出现 `com.ragagent.retrieval.api.support`；
- app 非 config 代码仍只 import 三引擎的 `api/spi`；
- `SearchUtilTest`、检索测试和 `Rec46c` 相关测试通过；
- 分词器注入与测试后的 reset 行为不变。

## 3. P1：将 TenantRetrievalSettings 改为强类型 SPI

### 3.1 目标契约

在 `retrieval.spi` 新增两个值类型：

```java
public record RetrievalDriverRef(String retrieverType, String engineType) {
}
```

```java
public record RetrievalTuning(
        int rrfK,
        double rrfVectorWeight,
        double rrfKeywordWeight) {

    public static final RetrievalTuning DEFAULTS =
            new RetrievalTuning(60, 0.7, 0.3);

    public int effectiveRrfK() { ... }
    public double effectiveVectorWeight() { ... }
    public double effectiveKeywordWeight() { ... }
}
```

`RetrievalTuning` 的三个 `effective*` 方法逐字迁移当前 `HybridSearchService.RetrievalConfigView` 的缺省和零值处理逻辑，不得重新设计阈值规则。

接口调整为：

```java
public interface TenantRetrievalSettings {

    List<RetrievalDriverRef> effectiveEngines(long tenantId);

    RetrievalTuning tuning(long tenantId);
}
```

删除 `retrieverEngines()`、`retrievalConfig()` 两个 `Object` 方法，不保留兼容转发。

### 3.2 app adapter 负责解释存储形状

修改 `RetrievalTenantSettingsAdapter`：

- 继续依赖 `TenantConfigLookup`，不要让 retrieval 依赖 app tenant 实现；
- `effectiveEngines` 将 `lookup.retrieverEngines(tenantId)` 转成 `JsonNode` 后读取 `engines` 数组；
- 每项读取现有字段 `retriever_type`、`retriever_engine_type`，映射为 `RetrievalDriverRef`；
- 配置为 null、缺少 `engines`、不是非空数组时返回 `List.of()`；
- 不在 adapter 静默过滤未知引擎，启用类型校验仍由 retrieval 的 `EffectiveEngines` 负责；
- `tuning` 读取 `rrfK`、`rrfVectorWeight`、`rrfKeywordWeight`，字段缺失时保持当前 `path(...).asInt/asDouble(0)` 语义；
- 整体配置为 null 时返回 `RetrievalTuning.DEFAULTS`；
- 查询或转换异常继续向调用方抛出，由 Hybrid 按原逻辑兜底。

`TenantConfigLookup` 及其其他 app 消费方不变。

### 3.3 retrieval 内部适配

1. 为 `EffectiveEngines` 增加接收 `List<RetrievalDriverRef>` 的入口：
   - 非空列表逐项执行现有启用类型校验；
   - 映射为现有 `RetrieverEngineParams`；
   - 空列表继续走 `defaults(retrieveDriver)`。
2. 保留现有 JSON 入口，其他调用方不机械改写。
3. `HybridStoreGroupRouter` 的租户引擎供应者改为提供 `List<RetrievalDriverRef>`，不再提供 `JsonNode`。
4. `HybridSearchService.currentRetrieverEngines()`：
   - 无租户上下文或读取异常返回空列表；
   - 有租户时调用 `tenantSettings.effectiveEngines(tid)`。
5. 用 `RetrievalTuning` 替换嵌套 `RetrievalConfigView`：
   - `currentRetrievalConfig()` 改名或保留私有方法名均可，但读取异常和 null 都返回 `RetrievalTuning.DEFAULTS`；
   - `HybridFusionService` 及相关测试改用新类型；
   - 删除不再使用的嵌套 record。

### 3.4 必测语义

- 租户显式引擎优先于部署驱动；
- 未配置租户引擎时仍按 `RETRIEVE_DRIVER` 回落；
- 部署驱动未配置仍返回空集，不擅自开启检索；
- 停用或未知引擎仍抛 `ENGINE_TYPE_UNSUPPORTED`；
- `rrfK <= 0` 时有效值为 60；
- 两个权重都为 0 时有效值为 0.7/0.3；
- 读取异常仍走原缺省值，不阻断问答；
- 不改变 RRF 排名结果。

## 4. P2：移除 SkillCatalog 中的管理面类型

### 4.1 引擎 SPI 只保留真实运行期消费面

新增：

```java
package com.ragagent.agentengine.spi;

public record SkillRecord(String slug, String content) {
}
```

当前引擎真实使用的只有 `slug` 和 `content`：名称、描述由 `Skill.parseSkillFile(content)` 解析。本轮不机械加入 id、tenantId、创建人、时间戳或版本字段。

`SkillCatalog` 收窄为：

```java
public interface SkillCatalog {

    String SKILL_FILE_NAME = "SKILL.md";

    List<SkillRecord> listVisible(Long tenantId);
}
```

保留 `Long` 和现有 null 语义，不在纯结构返工中改为 primitive `long`。

从 `SkillCatalog` 删除：

- `SkillRow`；
- `SkillReference`；
- `DuplicateSlugException`；
- `SkillNameConflictException`；
- `PlatformSkillReadOnlyException`；
- `RenameWhileReferencedException`。

同时重写类注释，删除“六个方法＋两个形状＋五个异常”等过期描述。

`DbSkillSource` 改为消费 `List<SkillRecord>`，解析、跳过坏行、`db:` 路径和文件读取行为不变。

### 4.2 管理类型归 app 管理服务

将上述管理 record 和异常迁入 `SkillCatalogService` 作为其管理面嵌套类型，字段、异常文案和方法签名不变。

这是最小改动方案：这些类型本来就只服务 `SkillCatalogService` 与 `SkillController`，不需要为它们再制造一个公共 API 包。

同步修改：

- `SkillCatalogService` 不再 `implements SkillCatalog`；
- `SkillController` 统一引用 `SkillCatalogService.SkillRow/SkillReference/...`；
- 管理服务测试同步更新类型引用；
- 控制器异常到 HTTP 状态的映射保持不变。

### 4.3 新增运行期适配器

新增：

```text
backend/app/src/main/java/com/ragagent/agentmanagement/adapter/SkillCatalogAdapter.java
```

职责仅为：

```java
public final class SkillCatalogAdapter implements SkillCatalog {

    private final SkillCatalogService service;

    @Override
    public List<SkillRecord> listVisible(Long tenantId) {
        return service.listVisible(tenantId).stream()
                .map(row -> new SkillRecord(row.slug(), row.content()))
                .toList();
    }
}
```

在 `EngineAssemblyConfig` 增加 `SkillCatalog` Bean，由 `SkillCatalogService` 构造 adapter。不要让控制器改依赖 SPI，也不要让 `SkillCatalogService` 同时提供两个仅返回类型不同的 `listVisible` 方法。

### 4.4 验收

- `agentengine.spi` 不再包含管理异常、引用清单和审计字段；
- 技能管理 CRUD、冲突异常、平台只读和引用保护行为不变；
- Agent 技能披露、`SKILL.md` 读取、坏行跳过行为不变；
- Spring 中仅有一个供 AgentEngineFactory 注入的 `SkillCatalog` Bean；
- 不增加旧接口转发或兼容别名。

## 5. P3：SCC 裁决与文档清理

### 5.1 本轮采用“等价迁移例外”，不强制减环

保留当前 `scripts/baselines/package-cycles.baseline.json` 中的：

```json
"com.ragagent.retrieval.engine.pgvector"
```

裁决理由：PG 类迁移前已经位于 `retrieval.engine` 父包，本轮子包化只是把既有依赖关系显式化；SCC 组数没有增加，也没有证据表明产生了新的业务代码依赖环。原方案同时明确“不为本轮包导航目标强行重写所有工厂”。

因此本轮不为了删掉这个基线成员而重写 `EngineFactory`、`EngineTypes`、`IndexEngineGateway` 或 `VectorStoreService`。

约束：

- 这是本次 PG 子包化的一次明确例外，不是允许后续继续扩员；
- 不得再新增 SCC 组或向现有组加入其他成员；
- 后续实际减环时才按脚本流程缩减基线；
- 不修改检查脚本绕过 SCC；
- 执行记录必须保留上述理由，不能再把“组数未增加”写成“成员未扩大”。

### 5.2 清理残留和说明

1. 删除空包说明：
   ```text
   backend/model-runtime/src/main/java/com/ragagent/modelruntime/adapter/package-info.java
   ```
2. 确认 `modelruntime.adapter` 下不再有任何 Java 文件。
3. 更新 `retrieval/engine/package-info.java`，补充：
   - `VectorStoreEngineCatalog` 是控制面规则与连通性探测；
   - `VectorStoreService` 是 PG 索引写面；
   - 三者与驱动工厂、三种启用驱动之间的职责差异。
4. 更新本轮涉及的 package-info、类注释和执行记录，不修改旧方案的原始约束来制造“通过”。

## 6. 架构守卫最终要求

`EnginePackageLayoutTest` 至少覆盖：

- 两个 `domain` 不存在；
- `modelruntime.adapter` 不存在；
- Agent 根包仅保留 `AgentEngineFactoryImpl.java`；
- `SearchTextUtil` 只存在于约定的 framework 位置；
- `retrieval.api` 下不存在 `SearchTextUtil`；
- 三种启用检索驱动包保持对称；
- `SkillRecord` 存在于 `agentengine.spi`；
- 不再以 `api.support` 作为合法布局。

`EngineAssemblyBoundaryTest` 不增加 `retrieval.support` 或其他内部包白名单。

`EnginePackageDocumentationTest` 若登记了受影响路径，应同步更新；不得删除文档准确性断言来规避失败。

## 7. 推荐执行顺序

1. P0：迁移 `SearchTextUtil`，先跑相关文本与检索测试。
2. P1：强类型化租户检索 SPI，跑 Hybrid、RRF 与有效引擎测试。
3. P2：拆分技能运行期 record 与 app 管理类型，跑技能和 Agent 装配测试。
4. P3：登记 SCC 例外，清理包说明并更新布局守卫。
5. 运行全量验证，再填写执行结果。

每个阶段通过后再进入下一阶段，不要一次性修改完后统一修编译。

## 8. 最终验证命令

```bash
python3 scripts/checks/check-package-cycles.py

mvn -f pom.xml -pl backend/app -am verify

git diff --check
```

必要时可使用根 `pom.xml` 运行聚焦测试；不要再使用旧文档中不存在的 `backend/pom.xml`。

全量验证之外，执行 Agent 必须在记录中列出实际运行的聚焦测试及数量，尤其是：

- `SearchUtilTest`；
- `SkillCatalogServiceTest`；
- `DbSkillSourceTest`、`SkillDisclosureLevelsTest`；
- `HybridSearchServiceStoreGroupTest`；
- RRF 与 `EffectiveEngines` 相关测试；
- `EngineAssemblyBoundaryTest`、`AgentEngineBoundaryTest`；
- `EnginePackageLayoutTest`、`EnginePackageDocumentationTest`。

## 9. 完成定义

- [x] `SearchTextUtil` 不在 retrieval API，app 未新增引擎内部包依赖。
- [x] `TenantRetrievalSettings` 不再暴露 `Object`，两个 SPI 值类型已落地。
- [x] 租户引擎回落、RRF 缺省值与异常兜底行为有测试证明。
- [x] `SkillCatalog` 只含运行期只读端口和运行期 record。
- [x] 技能管理类型归 app，管理 CRUD 与运行期披露行为均不变。
- [x] SCC 仅保留本次已登记的 PG 等价迁移例外，无其他扩员。
- [x] 空 `modelruntime.adapter` 与过期包说明已清理。
- [x] 未重新移动已确认保留的结构。
- [x] 无旧接口转发、兼容别名或为绕过边界新增的 public 内部状态。
- [x] `check-package-cycles`、全量 Maven verify、`git diff --check` 全部通过。

## 10. 非目标

- 不处理与本轮四项问题无关的历史技术债；
- 不重写三引擎运行集合或六种停用检索引擎；
- 不改变 REST 字段、事件线格式、技能异常文案或检索排名；
- 不为了 SCC 形式好看而大规模重写工厂；
- 不提交、回退或清理用户已有未提交改动；
- 不在未经实际运行的情况下预先勾选测试通过项。

## 11. 执行记录（执行 Agent 填写）

| 阶段 | 实际修改 | 聚焦测试及数量 | 全量验证结果 | 遗留问题 |
|---|---|---|---|---|
| P0 SearchTextUtil | `retrieval/api/support/SearchTextUtil` → `framework/text`；删除空 api.support；全仓 import/注释/守卫更新 | SearchUtilTest 33、SearchRecordingTest 8；retrieval 全量 154 | 继续 P1~P3 后全量如下 | 无 |
| P1 Tenant SPI | `RetrievalDriverRef`/`RetrievalTuning` 落地；`TenantRetrievalSettings` 强类型；adapter 解析 jsonb；EffectiveEngines 强类型入口；Hybrid 去除嵌套 View | EffectiveEnginesTest 8、RetrievalTenantSettingsAdapterTest 3、RetrievalTuningTest 1、HybridSearchServiceStoreGroupTest 11、HybridFusionOpsStoreRankTest 4；retrieval 155 | 见下 | 无 |
| P2 Skill SPI | `SkillRecord`；`SkillCatalog` 仅 `SKILL_FILE_NAME + listVisible`；管理类型/SkillRow/SkillReference/异常归 `SkillCatalogService`；新增 `SkillCatalogAdapter` Bean；controller/service 引用更新 | SkillCatalogServiceTest 11、DbSkillSourceTest 3、ManagerTest（SkillDisclosureLevels）5、SkillPinnedInstructionsTest 3、SkillReadFileToolTest 8、AgentEngineBoundaryTest 4、EngineAssemblyBoundaryTest 4 | 见下 | 无 |
| P3 SCC 与文档 | 删除空 `modelruntime.adapter` 包说明；更新 engine package-info；布局/文档守卫更新 | EnginePackageLayoutTest 5、EnginePackageDocumentationTest 2 | `check-package-cycles` 通过：SCC 4 组，retrieval.engine 组含 pgvector（明确例外）；无新组 | 无 |

最终回复必须列出：修改文件范围、实际测试命令与结果、SCC 脚本结果、任何未完成事项。不得只写“全部通过”而不给命令和结果。

### 执行结果（2026-12-01）

- 全量：`mvn -pl backend/app -am verify` BUILD SUCCESS — framework 235 / model-runtime 298(1 skip) / retrieval 155 / agent 168 / app 4580，0 失败；61 守卫全绿。
- SCC：`python3 scripts/checks/check-package-cycles.py` 通过；包级 SCC 4 组，retrieval 组为 `{engine, engine.elasticsearch, engine.milvus, engine.pgvector}`——仅保留已声明的 PG 等价迁移例外，无新增组/其他扩员。
- `git diff --check` 通过。
- 未提交（方案 §10）。工作树保留 P0~P3 全部改动。
