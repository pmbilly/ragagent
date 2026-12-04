# Spring Boot 3.5.16 + Spring Modulith 1.4.14 完整实施方案

> 文档状态：待执行  
> 编制日期：2026-12-04  
> 执行对象：接收本方案的独立实施 Agent  
> 工作目录：`/Users/billy/ragagent`  
> 实施顺序：**BM-0 → BM-1 → BM-2 → BM-3 → BM-4 → BM-5 → BM-6 → BM-7**  
> 版本锁定：JDK 21、Spring Boot 3.5.16、Spring Modulith 1.4.14  
> 提交纪律：逐任务提交；**推送必须等待用户明确确认**。

---

## 0. 执行说明：先读约束，再动代码

本方案同时覆盖两个目标，但它们必须是两个可独立验收、独立回退的阶段：

1. **BM-1 只完成 Spring Boot 3.3.13 → 3.5.16 升级**，形成全绿提交和回退锚点。
2. **BM-2～BM-7 才接入 Spring Modulith**，从真实模块模型、违例清单、favorite 纵向样板，逐步推进到 17 个业务域的零违例验证。

实施者不得把两个阶段合成一个“大升级提交”，不得以“最终一起调”为由长期保留红灯。

### 0.1 全程硬约束

- 所有命令默认从仓库根 `/Users/billy/ragagent` 执行，使用 JDK 21。
- 不修改 `docs/blueprint/architecture-blueprint.md` 来迁就代码；现实与蓝图不一致时，登记偏差。
- 不重命名现有 17 个业务域，不顺手按旧蓝图重新划域。
- 不引入 Sa-Token、JobRunr、Redisson、MapStruct、MCP SDK，不升级无关第三方库。
- 不新增数据库迁移，不改表、索引、RLS 策略或数据属主。
- 不做业务功能重构；只允许为模块边界所需的声明、测试、等价包级调整和经过逐项审查的兼容修复。
- 默认零 HTTP、JSON、SSE、OpenAPI、错误码和数据库契约变化。任何差异先停止、分类、审查，不得直接刷新金片或 OpenAPI 快照。
- 不使用 `@ApplicationModule(type = ApplicationModule.Type.OPEN)` 作为最终形态。
- 不使用 `detectViolations().filter(...)`、忽略规则、空导入面或刷新基线制造“零违例”。
- 不删除现有 SQL 表属主、JDBC、租户、RLS、包环等守卫。Modulith 只覆盖 Java 应用模块结构，覆盖不了这些规则。
- 不通过 `git reset --hard`、`git clean -fd` 或覆盖用户未提交改动来回退。回退优先使用 `git revert <提交>`。
- 每个任务完成后更新 §14 台账。提交信息中的测试数、守卫数必须来自该次实际执行，不抄历史数字。

### 0.2 红灯处理原则

遇到失败时按以下顺序处理：

1. 判断是 BM-0 既有问题、本任务新增问题，还是环境未满足。
2. 本任务新增问题在本任务内修复；不得带入下一任务。
3. 既有问题不得混入本批“顺手修”，记录并停止，等待用户决定。
4. 环境缺失不得记作“测试通过”。真 PostgreSQL、Redis、Docker 不可用时，明确标记“未执行”，不得静默跳过。
5. 测试数量减少、跳过数增加、架构测试未发现类、模块数为 0，均按失败处理。

### 0.3 实施前评估修正（2026-12-04，v0.12.3）

实测与方案原文的差异，按“以证据为准”处理：

1. **ArchUnit 线**：`spring-modulith-core:1.4.14` 的 POM 依赖 `archunit:1.4.2`，根 POM 现钉 1.3.0。BM-2 先按现状验证；若运行期不兼容，按依赖树证据升到 1.4.2 并在 §14.3 登记，不能保留“1.3.0 不预升”的假设。
2. **第三个特殊公开面**：`session → knowledge.wiki.api` 现有引用（7 个类），既不在 `knowledge.api` 下，也不是 `wiki` 顶层域。BM-3 需为 `knowledge.wiki.api` 登记 `@NamedInterface("wiki")`，session 声明 `knowledge :: wiki`；不得把 `knowledge.wiki` 整包开放。
3. **package-info 注解与 FQN 守卫**：`@org.springframework.modulith.*` 必须写在 `package` 声明前，不能靠 import 缩短。`check-fully-qualified-names.py` 需跳过 package-info 的注解行，否则会把合法包注解当成内联 FQN。
4. **独立守卫与冒烟的前置**：`mvn clean verify` 末尾 javadoc 分叉会重跑 `initialize`，删掉 `build/generated-migrations`（既有问题）。独立 `run-guards.sh` 与 `ci-smoke.sh` 前需先恢复该目录；本批不修改构建生命周期。
5. **`check-domain-contracts.py` 缺 customer**：与方案 §9.2 一致；BM-3 以 ArchUnit/R-3 补 customer 边，不直接 `--write`。
6. **基线数字**：本次全量为 app 4723、framework 241、model-runtime 299（跳 1）、retrieval 158、agent-engine 168；前端 861；守卫 62。方案 §1.2 的 269 类/36 边是 2026-12-04 评估快照，BM-3 以当时扫描为准。

---

## 1. 当前基线与证据边界

### 1.1 当前代码事实

| 项目 | 当前值 | 本批目标 |
|---|---|---|
| JDK | 21 | 21，不变 |
| Spring Boot | 3.3.13 | **3.5.16** |
| Spring Modulith | 未引入 | **1.4.14** |
| springdoc | 2.8.17 | 2.8.17，不预升 |
| MyBatis-Plus | 3.5.17 | 3.5.17，不预升 |
| ArchUnit | 1.3.0 | 1.3.0，不预升 |
| Maven 模块 | framework、model-runtime、retrieval-engine、agent-engine、app | 保持五模块 |
| app 业务域 | 17 个 | 保持 17 个，建立 Modulith 模块模型 |
| Jackson | 由 Boot BOM 管理 | 继续由 Boot 3.5.16 BOM 管理，不单独覆盖 |

Boot 3.5.16 对应蓝图中的 Jackson 2.21.4。实施时以实际依赖树为证据，不在根 POM 增加 Jackson 版本属性。

### 1.2 2026-12-04 评估时已实际执行的结果

- `bash scripts/run-guards.sh`：**62/62 通过**。
- `frontend/npm run check:api`：通过；生成的 `packages/api-client/src/schema.d.ts` 与入库 OpenAPI 派生快照一致。
- `python3 scripts/checks/check-domain-contracts.py --list`：通过；当时识别到 **36 条域间边、269 个引用类**，其中 35 条为 level-ok，1 条为 `session → agenttools` 族内例外；clearable=0、owner=0、跨域实体 import=0。
- 包级 SCC 基线仍有 4 组，不能宣称“全仓包环已经清零”。
- 当前仍有 54 个 `check-*.py`；本批不承担“全部删除 Python 守卫”的目标。

**本次评估没有重新执行完整 `mvn clean verify`、真 PostgreSQL IT 和前端全量测试。**因此 BM-0 必须重新冻结完整基线，不能把上面的局部结果写成“当前全量全绿”。

### 1.3 历史升级证据只作风险提示

`docs/internal/plans/version-upgrade-assessment-2026-10-17.md` 记录过旧代码在临时 worktree 升级 Boot 3.5.16 的试验：4867 条测试中仅 4 条失败，均为非法 JSON 错误列号变化。

该记录只能证明“升级路径曾可行”，不能替代当前验证：

- 当前代码、测试和构建已从旧基线演进；
- 不得预设当前只会出现同样的 4 个差异；
- 不得直接复制旧评估中的版本数、测试数或文件修改清单；
- 不得因历史记录而自动刷新任何金片。

### 1.4 真实 17 域与层级

唯一初始清单如下。实施中若实际目录发生变化，先停止并同步现有域守卫，不得自行改成蓝图里的其他名字。

| level | 含义 | 业务域 |
|---|---|---|
| 1 | 基础域 | audit、auth、model、storage、vectorstore、websearch |
| 2 | 业务域 | agentmanagement、channel、customer、datasource、favorite、knowledge、mcp、memory |
| 3 | 编排域 | agenttools、initialization、session |

必须登记的结构性现实：

- `knowledge.wiki` 是 knowledge 内嵌子域，本批不拆成顶层模块。
- `initialization` 仍是独立顶层域。
- tenant/system 能力合并在 auth 内，本批不新造 tenant 或 system 模块。
- `config` 是 app 组合根装配层，不是业务模块。
- framework、modelruntime、retrieval、agentengine 是其他 Maven 模块的顶层包，不是 app 业务域。

---

## 2. 目标与非目标

### 2.1 BM-1 完成标准

- 根 POM 的 Boot 版本为 3.5.16，其余版本变化都有实证依据和单独记录。
- 当前后端编译、测试、真 PG IT、真实 jar 启动冒烟通过。
- 62 项现有守卫及此后新增守卫通过。
- 前端 type-check、test、build、check:api 通过。
- 对外契约没有未经批准的变化。
- 形成独立提交，可单独回退。

### 2.2 Modulith 最终形态

- `ApplicationModules` 只建模 app 的 17 个业务域，不把 config、framework 和三个引擎误列为业务模块。
- 每个域根 `package-info.java` 有 `@ApplicationModule`，并显式声明 `allowedDependencies`；无依赖的域显式写空数组。
- 跨域公开面以 `api` Named Interface 为主；现有合法 `dto` 暴露面登记为 `dto` Named Interface。
- knowledge 的 `api/**` 子包按同一逻辑名 `api` 归并，不为每个子包制造隐式、无登记的公开面。
- storage 已有的 `fileserve`、`support`、`config` 技术契约面逐项登记；不得因此开放 storage 整个模块。
- `session → agenttools` 的既有运行面依赖单独收口，不能遗漏，也不能借它开放 agenttools 全部内部包。
- `ApplicationModules.of(...).verify()` 最终零违例，包含模块级循环依赖检查、内部包访问检查和显式依赖检查。
- 新规则具备红态探针，且导入面、模块清单、Named Interface 清单都有非空/精确断言，防止空转。
- 现有 Maven 依赖方向、ArchUnit、SQL/RLS/租户等守卫继续有效。

### 2.3 明确非目标

本批不做：

- Sa-Token 认证授权替换；
- 事件发布登记、事件表、事件重试、事件外化；
- `spring-modulith-events-*`、JDBC/JPA/MongoDB 事件模块；
- Actuator 模块端点、可观测性、运行时 initializer；
- 按模块拆独立 Maven/Gradle 子工程；
- 把现有同步调用批量改成领域事件；
- 全量推广 `@ApplicationModuleTest` 或 change-aware test；
- 业务域改名、表属主调整、数据库迁移；
- 为减少守卫数量而删除仍有独立价值的规则。

---

## 3. 版本与依赖实施基线

### 3.1 BM-1 只允许直接切换的版本

根 `pom.xml`：

```xml
<spring-boot.version>3.5.16</spring-boot.version>
```

以下版本不因“可能更新”而顺手修改：

- `springdoc.version=2.8.17`；
- `mybatis-plus.version=3.5.17`；
- `archunit.version=1.3.0`；
- protobuf、gRPC、AWS SDK、各对象存储 SDK、DuckDB 等。

`jakarta-servlet.version` 当前为 6.0.0。Boot 升级后必须通过 effective POM、依赖树和编译结果核对其与 Boot 3.5.16 管理线的关系；如需同步，单独记录“旧值 → 新值 → 证据”，不得凭记忆修改。

### 3.2 BM-2 的 Modulith 依赖

根 `pom.xml` 增加：

```xml
<spring-modulith.version>1.4.14</spring-modulith.version>
```

在根 `dependencyManagement` 中增加，版本只在此定义：

```xml
<dependency>
  <groupId>org.springframework.modulith</groupId>
  <artifactId>spring-modulith-bom</artifactId>
  <version>${spring-modulith.version}</version>
  <type>pom</type>
  <scope>import</scope>
</dependency>
```

`backend/app/pom.xml` 只增加：

```xml
<!-- 主码 package-info 中的 @ApplicationModule / @NamedInterface -->
<dependency>
  <groupId>org.springframework.modulith</groupId>
  <artifactId>spring-modulith-api</artifactId>
</dependency>

<!-- ApplicationModules 模型与结构验证，仅测试使用 -->
<dependency>
  <groupId>org.springframework.modulith</groupId>
  <artifactId>spring-modulith-core</artifactId>
  <scope>test</scope>
</dependency>
```

依赖纪律：

- 不引入 `spring-modulith-starter-core`，避免把本批不需要的运行时支持带入应用。
- 不引入 `spring-modulith-starter-test`，除非后续另行批准 `@ApplicationModuleTest` 工作；当前结构验证不需要它。
- 不引入任何 `spring-modulith-events-*`、actuator、observability、runtime 工件。
- 不在子模块重复写版本，不单独覆盖 Modulith 传递的 ArchUnit 版本。
- 用 `mvn dependency:tree` 确认 `spring-modulith-core` 只以 test scope 使用，生产 fat jar 不因此获得事件或运行时自动装配能力。

---

## 4. 模块检测与公开面设计

### 4.1 为什么不能直接使用默认扫描

主类是：

```text
backend/app/src/main/java/com/ragagent/RagAgentApplication.java
```

`ApplicationModules.of(RagAgentApplication.class)` 默认把 `com.ragagent` 的直接子包当成模块。本仓真实顶层包除 17 个业务域外，还有：

```text
config、framework、modelruntime、retrieval、agentengine
```

因此默认结果不是目标业务模块图。本方案使用**测试侧显式排除五个已批准的非业务顶层包 + 精确 17 域清单断言**：

- 不排除未知新包；出现新顶层包时模块清单测试必须红，等待人工归类。
- 不用“所有非 17 域都 ignore”的反向 predicate 同时充当期望值，否则从清单误删一个域会同时改变扫描和期望，造成假绿。
- 不在生产 `application.yml` 增加 Modulith 检测配置，不在主类添加 `@Modulithic`。
- config 被排除只表示它是组合根，不表示业务域可以向其他业务域开放内部实现。

建议新增测试辅助类：

```text
backend/app/src/test/java/com/ragagent/arch/BusinessApplicationModules.java
```

参考实现：

```java
package com.ragagent.arch;

import com.ragagent.RagAgentApplication;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import java.util.Set;
import org.springframework.modulith.core.ApplicationModules;

final class BusinessApplicationModules {

    static final Set<String> EXPECTED_DOMAINS = Set.of(
            "agentmanagement", "agenttools", "audit", "auth", "channel", "customer", "datasource",
            "favorite", "initialization", "knowledge", "mcp", "memory", "model", "session", "storage",
            "vectorstore", "websearch");

    private static final String ROOT = "com.ragagent";
    private static final Set<String> NON_DOMAIN_PACKAGES = Set.of(
            "config", "framework", "modelruntime", "retrieval", "agentengine");

    private static final DescribedPredicate<JavaClass> IGNORE_NON_DOMAIN_PACKAGES =
            new DescribedPredicate<>("已批准的非业务顶层包") {
                @Override
                public boolean test(JavaClass type) {
                    String pkg = type.getPackageName();
                    if (ROOT.equals(pkg)) {
                        return false;
                    }
                    if (!pkg.startsWith(ROOT + ".")) {
                        return true;
                    }
                    String rest = pkg.substring((ROOT + ".").length());
                    String top = rest.split("\\.", 2)[0];
                    return NON_DOMAIN_PACKAGES.contains(top);
                }
            };

    static ApplicationModules of() {
        return ApplicationModules.of(RagAgentApplication.class, IGNORE_NON_DOMAIN_PACKAGES);
    }

    private BusinessApplicationModules() {
    }
}
```

实施者可以按现有代码风格调整格式，但不得改变“已知非域排除、未知包不忽略、17 域独立期望”的语义。

### 4.2 域根声明

BM-2 先为 17 个域根 `package-info.java` 添加空配置的 `@ApplicationModule`，用于确立模块身份；此阶段还不是最终依赖约束。

最终每个域必须显式写 `allowedDependencies`。无跨业务域依赖的示例：

```java
@org.springframework.modulith.ApplicationModule(allowedDependencies = {})
package com.ragagent.favorite;
```

有依赖的示例：

```java
@org.springframework.modulith.ApplicationModule(
        allowedDependencies = {"model :: api", "storage :: api", "storage :: support"}
)
package com.ragagent.knowledge;
```

上面只展示语法，**不是允许照抄的 knowledge 依赖矩阵**。实际值必须由 BM-3 台账生成并与真实消费者逐项对账。

### 4.3 Named Interface 规则

常规公开面包：

```java
@org.springframework.modulith.NamedInterface("api")
package com.ragagent.favorite.api;
```

```java
@org.springframework.modulith.NamedInterface("dto")
package com.ragagent.favorite.dto;
```

规则：

1. 17 域现有 `api` 根包都登记为 `api`；knowledge 的 `api/wiki`、`api/chunk` 等现有子包也使用同一逻辑名 `api`，由 Modulith 合并。
2. `dto` 只在目录真实存在且确属跨域数据形状时登记；agenttools、customer 当前没有根 `dto` 包，不得为凑齐模板新建空包。
3. 域根包的 public 类型属于 Modulith unnamed interface，不会因为标了 `api` 自动消失。BM-3 必须盘点根包 public 类型；原则上移至 `api` 或保留为明确登记项，不得漏审。
4. 不把 controller、service、repository、mapper、domain、adapter 整包设为 Named Interface。
5. 不使用 `target :: *` 作为最终依赖声明；逐接口写 `target :: api`、`target :: dto` 等。
6. 每个新增 Named Interface 都必须有真实消费者和测试断言；没有消费者的公开面不借本批扩张。

### 4.4 两个已知特殊面

#### storage

现有守卫明确允许 `storage.fileserve/support/config` 作为技术契约面。优先方案是分别声明：

```text
storage :: api
storage :: dto
storage :: fileserve
storage :: support
storage :: config
```

然后只给真实消费者声明所需接口。不得写成所有模块都能访问，也不得把 storage 标成 OPEN。

若实施者准备改为“先搬类再只暴露 api”，必须证明只是等价结构移动、不改变装配和外部契约；否则停止并保留显式 Named Interface 路线。

#### session → agenttools

该边不只是 `agenttools.api`，现有 session 还直接消费 agenttools 的 `datasource/knowledge/sql/web/wiki` 运行面。处理顺序：

1. 列出实际源类、目标类和目标包，不能只按 import 边数判断。
2. 优先复用 `agenttools :: api`；已有 api 能承接的，不新增公开面。
3. 对确属同一 Agent 运行面、且本批不做业务解耦的既有包，可将上述五个包按同一逻辑名 `runtime` 登记为 Named Interface，并只给 session 声明 `agenttools :: runtime`。
4. 该例外只承认现状，不允许新增消费域或新增无关实现类进入公开面；在 HANDOFF 登记为后续解耦项。
5. 如果台账发现其他非 api 跨域引用，不得自动套用此例外；逐项回到用户批准或等价结构调整。

---

## 5. 统一命令与证据目录

### 5.1 证据目录

每个阶段使用独立目录，避免后一次日志覆盖前一次：

```bash
mkdir -p build/assessment/boot-modulith/{baseline,boot-3.5.16,modulith}
```

这些是执行证据，不作为交付文档提交。最终把结果摘要写回 §14 和 HANDOFF。

### 5.2 基线与最终全量命令

```bash
java -version
mvn -version
git status --short --branch
git rev-parse HEAD

mvn -B clean verify
python3 scripts/dev/test-summary.py
bash scripts/run-guards.sh
mvn -B spotless:check

cd frontend
npm run check:api
npm run type-check
npm test
npm run build
cd ..
```

说明：

- `mvn clean verify` 已触发 app 的 `process-test-classes` 守卫，但仍单独运行 `bash scripts/run-guards.sh`，保留与 CI guards job 完全一致的证据。
- `python3 scripts/dev/test-summary.py` 必须输出失败和跳过清单；与 BM-0 分模块对账，不写死永久测试总数。
- 前端测试数与 BM-0 对账；减少必须解释。

### 5.3 真 PostgreSQL IT

先按 `.github/workflows/ci.yml` 的 `pg-tenant-isolation-it` job 准备 PostgreSQL 17 + pgvector + PGroonga、Redis、migration 和环境，不得用 H2 替代真 PG 结论。

推荐按 CI 顺序：

```bash
mvn -B -q -DskipTests install
RAGAGENT_PG_IT=true mvn -B -Pit -pl backend/app verify
python3 scripts/dev/verify-pg-tenant-isolation-reports.py backend/app/target/failsafe-reports
```

若实施者改为在其他定向 Maven 命令中使用 `-pl backend/app`，必须加 `-am`，确保上游模块同 reactor 构建。例如：

```bash
mvn -B -pl backend/app -am \
  -Dtest='BusinessApplicationModulesTest,PackageRestructureBoundaryTest,ArchitectureRulesTest' \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

`-Dsurefire.failIfNoSpecifiedTests=false` 只用于避免上游模块没有同名定向测试而失败；目标 app 中必须实际发现指定测试，用 Surefire 报告核实，不能借此接受“0 测试通过”。

### 5.4 启动冒烟

在真 PG 已灌迁移、jar 已构建后：

```bash
bash scripts/dev/ci-smoke.sh
```

通过标准至少包括：

- `/health` 为 200；
- 默认 `/v3/api-docs` 为 404；
- 默认 `/scalar` 为 404；
- 进程正常停止；
- 日志无新的 Bean 装配、Flyway、MyBatis、Jackson 或过滤器链异常。

### 5.5 依赖树

BM-0、BM-1、BM-2 各保存一次：

```bash
mvn -B dependency:tree -Dverbose \
  '-Dincludes=org.springframework.boot:*,org.springframework:*,org.springframework.modulith:*,com.fasterxml.jackson.core:*,com.fasterxml.jackson.datatype:*,org.junit.platform:*,org.junit.jupiter:*,org.springdoc:*,com.baomidou:*,org.flywaydb:*'
```

重点对账：Boot、Spring Framework、Jackson、JUnit launcher、springdoc、MyBatis-Plus、Flyway、Modulith、ArchUnit；检查重复版本、意外降级和 scope 变化。

---

## 6. BM-0：冻结可复现基线

### 前置

- 用户已确认当前工作区可用于本批实施。
- 当前没有其他 Agent 正在改同一工作区。
- Docker、PostgreSQL、Redis 等环境可用性被明确记录。

### 步骤

1. 记录分支、HEAD、工作区状态、JDK、Maven、Node、Docker 版本。
2. 若工作区有未提交改动，逐文件确认归属；不得覆盖。不能安全隔离时停止。
3. 创建本批分支；分支名可为 `chore/boot35-modulith`，若已有用户指定分支则以用户为准。
4. 执行 §5.2 全量基线，保存日志和测试报告。
5. 按 CI 环境执行真 PG IT 与报告硬门槛。
6. 执行真实 jar 启动冒烟。
7. 按 CI docker job 构建服务端镜像，并检查 `/app/app.jar` 与 `/app/build/generated-migrations/V1__baseline.sql` 均存在。
8. 保存依赖树和 `python3 scripts/checks/check-domain-contracts.py --list` 输出。
9. 记录每个 Maven 模块的 run/failure/error/skipped、前端测试数、守卫数、IT 数、跳过项和原因。
10. 把结果写入 §14，不在此任务修改业务代码。

### 通过标准

- 所有基线门禁绿，或用户明确接受一份既有红灯清单并决定先修基线。
- 真 PG IT 是实际执行，不是 skipped。
- 测试发现数非零，各模块数量有记录。
- 基线日志足够复现后续差异。

### 停止条件

- 基线已红且原因不明；
- 测试数异常减少；
- 真 PG/Redis 被静默跳过；
- 工作区存在无法安全保留的用户改动。

### 提交点

若只产生 `build/` 日志则无代码提交；在本方案 §14 记录基线后可提交：

```text
docs: 冻结 Boot 与 Modulith 实施基线
```

---

## 7. BM-1：独立升级 Spring Boot 3.5.16

### 7.1 修改范围

必查文件：

- `pom.xml`：Boot 属性、相关注释、必要的实证兼容调整；
- `README.md`：badge 的 3.3 与技术栈正文；
- `docs/03-整体架构.md`；
- `docs/02-技术栈原理与优缺点.md`；
- `docs/详细技术文档.md`；
- `scripts/checks/check-version-consistency.py`；
- 被编译或测试失败证明必须调整的源码/测试。

历史计划、归档和历史交接文档中的旧版本不批量改写。

### 7.2 实施步骤

1. 只把根 `spring-boot.version` 改为 3.5.16。
2. 更新 README 和当前技术文档中的 3.3 表述；保留历史文档原样。
3. 更新 `check-version-consistency.py` 的 V2：Boot 3.3 与 3.5 均要求 springdoc 2.8.x，避免升级后该分支失效。
4. 核对 POM 中“Boot 3.3”注释；仅更新事实性描述，不借机修改 protobuf/gRPC 版本。
5. 先跑编译和定向测试，再跑全量，不预先修改历史记录里出现过的 API。
6. 对每一个编译/测试差异分类：
   - 编译 API 弃用/移除；
   - 依赖收敛或测试 launcher；
   - Bean Validation / 方法校验；
   - Jackson 解析、序列化或错误文本；
   - MVC Filter/Interceptor、异常处理；
   - SSE 流式行为；
   - MyBatis 插件、Mapper XML、Flyway；
   - Actuator、springdoc、OpenAPI；
   - 与本批无关的既有问题。
7. 只有前六类中能由升级证据直接归因的项才在本任务修复；修复保持行为等价。
8. 检查 Surefire 3.5.2、Failsafe、JUnit Platform launcher 的实际对齐。若出现 launcher 相关错误，按模块补 Boot BOM 管理的 `junit-platform-launcher` test runtime 依赖；不得全局盲目添加。
9. 检查 Jackson API 变化。历史中的 `fields()`、校验结果 API 等仅作检索提示，当前若已适配不得重复改。
10. 检查 OpenAPI 与前端派生类型。出现漂移先停止审查，不直接运行任何 refresh/write 命令。
11. 完成 §5 全量测试、真 PG IT、冒烟和前端验收。
12. 更新 §14，记录实际依赖变化、兼容修复和契约差异审查结果。

### 7.3 契约差异处理

- 合法请求/响应、错误码、SSE 事件、字段、键序、HTTP 状态发生变化：默认视为回归，必须修复。
- 非法 JSON 的 parser 行列号等底层诊断变化：单独列出测试、输入、旧文本、新文本和调用链；未经用户确认不得刷新金片。
- 不允许用 `-Dcontract.refresh=true|all` 作为“让测试变绿”的默认动作。
- `check-contract-sync`、`check:api` 等写回模式只有在用户批准具体差异后才能使用。

### 7.4 红态探针

临时把 README 的 Boot badge 改成与 POM 不一致的次版本，运行：

```bash
python3 scripts/checks/check-version-consistency.py
```

必须非零退出；恢复后必须重新通过。探针不得提交，恢复时只还原探针改动。

### 7.5 回退点与提交

BM-1 全绿后独立提交：

```text
build(backend): 升级 Spring Boot 至 3.5.16
```

该提交不得包含 Modulith 依赖、注解或模块测试。需要回退时优先 `git revert` 此提交；一旦后续 Modulith 已落地，先逆序回退后续提交。

---

## 8. BM-2：最小 Modulith 依赖与真实空模型

这里的“空模型”指**先观察真实结构，不加最终约束**，不是 0 个模块。

### 8.1 步骤

1. 确认 BM-1 提交独立且工作区干净。
2. 按 §3.2 添加 BOM、`spring-modulith-api` 和 test scope 的 `spring-modulith-core`。
3. 在 17 个域根 `package-info.java` 添加 `@ApplicationModule`，此步不填 `allowedDependencies`。
4. 新增 `BusinessApplicationModules` 测试辅助类，采用 §4.1 检测语义。
5. 新增 `BusinessApplicationModulesTest`：
   - 实际模块名与独立 `EXPECTED_DOMAINS` 精确相等；
   - 数量恰好 17；
   - 明确不含 config、framework、modelruntime、retrieval、agentengine；
   - 每个模块 base package 非空且能映射到 `com.ragagent.<域>`；
   - 总主码导入面非空，防止 0 类假绿。
6. 新增临时报告测试或报告入口，调用 `BusinessApplicationModules.of().detectViolations()` 并完整打印违例。此报告不做过滤，不设置违例白名单。
7. 将完整模型和违例输出保存到 `build/assessment/boot-modulith/modulith/`。
8. 保存依赖树，核对没有 events/runtime/actuator/observability 工件。
9. 运行定向架构测试、62+ 守卫和 `mvn -B verify`。
10. 把“初始违例类别、按源域/目标域/目标包统计”写入 §14；不要把原始违例数写成永久基线。

### 8.2 模块清单断言示例

```java
ApplicationModules modules = BusinessApplicationModules.of();
Set<String> actual = modules.stream()
        .map(module -> module.getName())
        .collect(java.util.stream.Collectors.toCollection(java.util.TreeSet::new));

org.assertj.core.api.Assertions.assertThat(actual)
        .containsExactlyInAnyOrderElementsOf(BusinessApplicationModules.EXPECTED_DOMAINS);
org.assertj.core.api.Assertions.assertThat(actual)
        .doesNotContain("config", "framework", "modelruntime", "retrieval", "agentengine");
```

`getName()` 在 1.4.14 可用但已有弃用标记；实施者可改用 1.4.14 的 identifier API，前提是断言仍精确比较 17 个逻辑名，不能削弱为只比数量。

### 8.3 红态探针

至少做两项，完成后恢复：

1. 临时从 `NON_DOMAIN_PACKAGES` 删除 `config`，模块清单测试必须因多出 config 而红。
2. 临时新增 `com.ragagent.probe` 主码包及一个类，模块清单测试必须因未登记 probe 而红。

再恢复并跑绿。不得把探针提交进主码。

### 8.4 通过标准

- 模型恰好 17 域，无五个非业务包。
- 初始违例报告完整可见，没有 filter。
- 所有既有测试和守卫仍绿；报告型测试不是最终零违例门禁。
- 依赖范围符合 §3.2。

### 8.5 提交点

```text
test(backend): 建立 17 域 Spring Modulith 结构模型
```

---

## 9. BM-3：目标公开面与显式依赖台账

本任务以分析和声明设计为主，先把“谁可以依赖谁的哪个接口”算清楚，再进入逐域修改。

### 9.1 生成真实消费者台账

至少使用两种证据交叉对账：

1. `python3 scripts/checks/check-domain-contracts.py --list` 的源码 import 边；
2. ArchUnit `getDirectDependenciesFromSelf()` 的字节码依赖，覆盖无 import 的全限定名、方法调用等形态；
3. BM-2 的 Modulith violations；
4. `scripts/baselines/capability-kinds.json` 的 level；
5. `PackageRestructureBoundaryTest` 的 17 域与 R-1 规则。

每条记录至少包含：

| 字段 | 内容 |
|---|---|
| 源域 | 17 域之一 |
| 源类 | 实际消费者，不只写文件名 |
| 目标域 | 17 域之一 |
| 目标类 | 实际被依赖类型 |
| 目标包 | api/dto/storage 特殊面/agenttools 运行面/非法内部包 |
| 现有档位 | level-ok、intra-family 或其他实际类别 |
| 目标声明 | `target :: api` 等 |
| 处理决定 | 保留、移动、收窄、停止请示 |
| 证据 | 测试/报告/源码位置 |

### 9.2 对账要求

- 2026-12-04 的 36 条边、269 个类只是评估快照；BM-3 以当时实际扫描为准，并解释与快照的差异。
- 35 条 level-ok 不能机械转换为 `allowedDependencies`：必须落到具体 Named Interface。
- `session → agenttools` 要展开到具体非 api 包，不得仅保留一条“族内允许”。
- `check-domain-contracts.py` 当前的 `DOMAINS` 源码清单未列 customer，因此其输出不能单独充当完整 17 域证据；BM-3 必须用 ArchUnit/R-3 补齐 customer 消费边，并把脚本清单修正与既有基线影响单独记录，不得直接 `--write` 吞掉变化。
- storage 的 fileserve/support/config 要按真实消费者拆开，不允许一个“storage 全开”替代。
- knowledge 内嵌 wiki 仍属同一模块；不能把它误报为跨顶层域，也不能因此忽略 knowledge 内部既有包环。
- config 对业务域的装配引用不属于业务域间 allowedDependencies，由组合根与现有 ArchUnit 继续治理。

### 9.3 产出目标声明矩阵

为 17 个域逐域写出：

```text
域名
  allowedDependencies：精确目标接口列表，或显式空数组
  提供的 Named Interfaces：api、dto、经批准的特殊面
  unnamed root 公开类型：无，或逐项理由
  未解决偏差：无，或具体条目
```

约束：

- 不按“上级可依赖下级”批量生成许可，按真实消费者生成。
- 不使用 `:: *`。
- 不为了给未来调用留方便而添加当前没有消费者的依赖。
- 每个域最终都写 `allowedDependencies`，包括空数组；不能保留注解默认值而不受约束。
- 最终 Named Interface 清单与测试中的独立期望清单一一对应。

### 9.4 红态探针

- 临时从台账测试的独立期望中删除一个已知 Named Interface，测试必须红。
- 临时将某域的 `allowedDependencies` 删除一个真实使用项，BM-4 起对应的 Modulith 验证必须红。
- 临时给测试一个空类导入面，非空断言必须红。

### 9.5 通过标准与提交

- 17 域都有目标声明，36 条评估边及当前新增/消失边均有解释。
- 两个特殊面有明确处理决定。
- 没有需要业务语义重做却未上报的条目。

若本任务只更新本方案台账：

```text
docs: 登记 Modulith 公开面与依赖矩阵
```

### 9.6 实施结果：公开面与依赖矩阵（2026-12-04）

**证据对账**：源码 import 得到 36 条非 wiki/api 边 + 4 条 customer 源边；Modulith 初始 3086 条违例按目标包分布为 api 2587 / wiki 215 / knowledge 109 / support 90 / fileserve 41 / datasource 25 / web 11 / sql 8。两套证据在“源域 → 目标域”上完全一致；没有任何跨域 `dto` 依赖，也没有模块级环。

**Named Interface 清单**：

| 逻辑名 | 登记包 | 消费者 |
|---|---|---|
| `api` | 17 个域根 `api`，以及 `knowledge.api.{catalog,chunk,config,error,faq,image,kb,parser,projection,prompt,text,wiki}` | 全部跨域 api 引用（2587） |
| `wiki` | `knowledge.wiki.api` | session（94） |
| `runtime` | `agenttools.{datasource,knowledge,sql,web,wiki}` | session（274） |
| `support` | `storage.support` | session / channel / knowledge（90） |
| `fileserve` | `storage.fileserve` | session / channel / knowledge（41） |
| `dto` | 仅 BM-4 的 `favorite.dto` 样板；当前无跨域 dto 消费者 | 无 |

**17 域 allowedDependencies**（无依赖的域显式空数组）：

```text
agentmanagement: audit :: api, auth :: api, knowledge :: api, model :: api
agenttools:      auth :: api, knowledge :: api, websearch :: api
audit:           {}
auth:            audit :: api, storage :: api
channel:         agentmanagement :: api, audit :: api, customer :: api, knowledge :: api,
                 mcp :: api, storage :: fileserve, storage :: support
customer:        audit :: api
datasource:      audit :: api, knowledge :: api
favorite:        {}
initialization:  knowledge :: api, storage :: api
knowledge:       audit :: api, auth :: api, model :: api, storage :: api,
                 storage :: fileserve, storage :: support, vectorstore :: api, websearch :: api
mcp:             {}
memory:          auth :: api, customer :: api
model:           {}
session:         agentmanagement :: api, agenttools :: api, agenttools :: runtime,
                 auth :: api, channel :: api, customer :: api, knowledge :: api,
                 knowledge :: wiki, mcp :: api, memory :: api, storage :: api,
                 storage :: fileserve, storage :: support, websearch :: api
storage:         {}
vectorstore:     {}
websearch:       audit :: api, auth :: api
```

**特殊面处理决定**：

- `knowledge.wiki.api` 原方案未列；实际被 session 直接消费 7 个类。登记 `wiki` 逻辑名，不开放 `knowledge.wiki` 整包（D-01 仍保留内嵌子域事实）。
- `storage.support/fileserve` 按包登记，只给真实消费者声明；不把 storage 标 OPEN。
- `agenttools` 五个运行面包合并为 `runtime`，只给 session 声明；不允许新增消费域。
- `mcp.McpWiring` 是唯一域根 public 类型，当前无跨域消费者；BM-5D 计划等价移到 `mcp.config` 并同步装配点清单，避免 unnamed root 公开面。

**脚本修正**：`check-domain-contracts.py` 的 `DOMAINS` 补 `customer` 后，实际边从 36 变 40（新增 `customer→audit` 等 4 条，全部 level-ok），strict 通过；未执行整份 `--write`，避免 340 行基线重写掩盖审查。`可收紧 4 处` 为既有陈旧类，留待既有专项。

---

## 10. BM-4：favorite 纵向样板

favorite 当前没有对其他业务域的 import，适合做最小完整切片。若 BM-3 发现新的跨域依赖，以实际台账为准，不得继续假定空依赖。

### 10.1 修改

- `favorite/package-info.java`：显式 `@ApplicationModule(allowedDependencies = {})`。
- `favorite/api/package-info.java`：`@NamedInterface("api")`。
- `favorite/dto/package-info.java`：`@NamedInterface("dto")`。
- 新增/扩展模块声明测试，至少验证：
  - favorite 不是 OPEN；
  - api、dto 两个 Named Interface 存在；
  - `FavoriteCode`、`FavoriteResponse` 被判为 exposed；
  - `UserResourceFavoriteService` 不被 exposed；
  - favorite 仍有 internal types，证明不是整模块开放；
  - 显式空依赖与真实跨域依赖一致。

可使用 1.4.14 的 `ApplicationModule.isExposed(Class<?>)`、`getInternalTypes()`、`getNamedInterfaces()` 做精确断言。

### 10.2 验证

1. 跑 favorite 现有契约与服务测试。
2. 跑模块模型、包边界和 ArchitectureRulesTest。
3. 跑全量 `mvn -B verify` 与 `bash scripts/run-guards.sh`。
4. 确认 BM-2 原始违例中 favorite 相关项已清零；其他域的存量违例仍如实保留，不能因此声称全局零违例。
5. 将样板结构、测试写法、踩坑写入 §14，供 BM-5 复制。

### 10.3 红态探针

1. 临时从一个其他业务域引用 `favorite.service.UserResourceFavoriteService`，作用域违例报告必须出现该精确边，favorite 边界断言必须红。
2. 临时把 favorite 改成 OPEN，声明测试必须红。
3. 临时移除 `api` Named Interface，公开面断言必须红。
4. 恢复后重新跑绿，探针不提交。

### 10.4 评审门

只有以下全部成立才允许 BM-5 推广：

- 不需要 OPEN、全局 violation filter 或基线豁免；
- 能证明内部类型确实被隐藏；
- 能证明空依赖是显式且有效的；
- 现有 favorite 契约无变化；
- 红态探针有效。

提交：

```text
refactor(backend): 建立 favorite Modulith 纵向边界样板
```

---

## 11. BM-5：分批收口其余 16 域

### 11.1 总规则

- 每批最多 4 个相邻域；knowledge、session 等复杂域可单独一批。
- 只修改本批域的根声明、公开面声明、必要的直接消费方声明和等价结构调整。
- 每批先更新目标台账，再改代码；不允许改完代码后用现状反写“目标”。
- 每批运行定向测试、架构测试、62+ 守卫和 `mvn -B verify`。
- 原始 BM-2 违例按稳定的“源类 → 目标类/包”键对账；新增违例立即停止。
- 不刷新既有包环、跨域 import、SQL、RLS 等基线来迁就本批。
- 不把临时 violation 白名单永久化；本方案最终不需要任何 Modulith 违例基线。

### 11.2 推荐批次

| 批次 | 域 | 重点 |
|---|---|---|
| 5A | audit、model、vectorstore、websearch | 基础域 api/dto，真实出边与空依赖 |
| 5B | storage、auth | storage 特殊 Named Interface；auth/租户边界优先稳定 |
| 5C | customer、channel、agentmanagement | customer/channel 为后续 Sa-Token 减少冲突；channel 对 storage 等真实依赖 |
| 5D | datasource、knowledge、memory、mcp | 大域可继续拆成单域提交；knowledge 的嵌套 api 与内嵌 wiki |
| 5E | agenttools、initialization | agenttools 运行面公开范围只限经批准包；initialization 不重新划域 |
| 5F | session | 最后收口编排域，处理 agenttools 运行面与 storage 特殊面 |

### 11.3 每批执行模板

1. 确认前一批全绿且已提交。
2. 对本批每个域添加最终 `allowedDependencies` 和 Named Interface 声明。
3. 扩展独立期望清单：模块公开面、OPEN=否、显式依赖声明、真实消费者。
4. 对非 api/dto 暴露面逐类审查；没有 BM-3 依据不得新增。
5. 运行该域现有契约、HTTP、service、repository 测试。
6. 运行：

```bash
mvn -B -pl backend/app -am \
  -Dtest='Business*Test,PackageRestructureBoundaryTest,ArchitectureRulesTest' \
  -Dsurefire.failIfNoSpecifiedTests=false test
bash scripts/run-guards.sh
mvn -B verify
```

7. 触及 auth、channel、session、storage、repository 或租户链路时，重跑真 PG IT 和 `ci-smoke.sh`；无论本批触及哪些域，最终在 BM-7 都要再完整执行一次。
8. 对账违例只减不增，记录剩余项属于哪些未处理域。
9. 更新 §14 后逐批提交。

建议提交信息：

```text
refactor(backend): 收口基础域 Modulith 边界
refactor(backend): 收口 storage 与 auth Modulith 边界
refactor(backend): 收口 customer 与 channel Modulith 边界
refactor(backend): 收口知识与集成域 Modulith 边界
refactor(backend): 收口 agenttools 与 initialization Modulith 边界
refactor(backend): 收口 session Modulith 边界
```

### 11.4 停止条件

- 需要把 service/repository/mapper/domain/controller 整包公开才能继续；
- 需要 OPEN、`:: *` 或忽略违例才能继续；
- 需要改业务语义、HTTP/SSE 契约或数据库才能继续；
- 出现 BM-3 未登记的新跨域内部依赖；
- 测试数下降、跳过增加或模块测试空转；
- 为解决模块环而准备使用 `@Lazy`、事件化或大面积重构。

---

## 12. BM-6：旧守卫对照迁移，而非一键删除

### 12.1 建立覆盖矩阵

逐项比较：

| 现有规则 | Modulith 是否等价覆盖 | 决定 |
|---|---|---|
| R-1 跨域内部包访问 | 对已建模 17 域大部分等价，但检查包集合和组合根口径需核对 | 红态对照后决定保留或移除重复部分 |
| capability level / 上下级方向 | 不完全等价；allowedDependencies 是显式白名单，不自动表达蓝图层级 | 默认保留 |
| E1 跨域 domain 实体 import | Modulith 可拦内部包，但现有规则的独立语义与报告仍需对照 | 未证明前保留 |
| R-3 实际目录 ↔ 批准域清单 | 与 17 域模型断言部分重叠，但还管非域顶层包及 B257 清单 | 可去重清单，不直接删测试 |
| 包级 SCC / 4 组基线 | 不完全等价；包级环比模块级环更细 | 保留 |
| A1～A22 其他 ArchUnit | 大部分与 Modulith 无关 | 保留 |
| SQL 表属主、Mapper XML、JDBC | 不覆盖 | 保留 |
| 租户、RLS、路由、错误码、OpenAPI | 不覆盖 | 保留 |

### 12.2 删除规则的必要条件

只有同时满足以下条件才能删除一条旧规则：

1. 新规则覆盖相同源集合、目标集合和依赖类型，不是“看起来相似”。
2. 用至少一个旧规则能发现的真实/合成违例做对照，新规则同样红。
3. 删除旧规则后再注入探针，新规则仍红。
4. 恢复探针后全量绿。
5. 在提交说明中列出被删除规则及替代关系。

任一条不满足就保留。**BM-6 允许结论是“全部保留，暂不删除”**，不以减少文件或守卫数量作为成功指标。

### 12.3 CI 落点

`.github/workflows/ci.yml` 已具备：

- guards job 执行 `scripts/run-guards.sh`；
- backend job 执行 `mvn -B verify`，因此 app 中的 Modulith 测试自动成为门禁；
- 真 PG IT、启动冒烟、前端和 Docker job。

无需新建重复的 Modulith CI job。只需：

- 确认新增测试确实被 backend job 发现；
- 更新 CI 注释中“含 48 条”等陈旧静态数量，改为以 `run-guards.sh` 实际输出为准；
- 不降低现有 PG 报告、Redis 不静默跳过、前端 check:api 等门槛。

提交示例：

```text
test(backend): 对照迁移已覆盖的模块边界守卫
```

若没有可安全删除项，只更新覆盖矩阵和文档，不制造代码变更。

### 12.4 实施结果：覆盖矩阵（2026-12-04）

| 现有规则 | Modulith 是否等价覆盖 | 决定 |
|---|---|---|
| R-1 跨域内部包/实现 import | 对已建模 17 域的“非 Named Interface”访问等价；不覆盖 config 组合根和包级细化 | 保留（纵深防御，报告更细） |
| capability level / 上下级方向 | 不等价：allowedDependencies 是显式白名单，不表达三级语义 | 保留 |
| E1 跨域 `.domain` 实体 import | 内部包检查可拦，但独立语义/基线仍需 | 保留 |
| R-3 实际目录 ↔ 17 域清单 | 与模型清单部分重叠，但还管非域顶层包与 B257 清单 | 保留 |
| 包级 SCC / 4 组基线 | 不等价；模块零环不等于包级零环 | 保留 |
| A1～A22 ArchUnit | 大部分与 Modulith 无关 | 保留 |
| SQL 表属主 / Mapper XML / JDBC / 租户 / RLS / 路由 / 错误码 / OpenAPI | 不覆盖 | 保留 |

**结论：本批不删除任何守卫**。新增的 `BusinessApplicationModulesTest` 与最终 `verify()` 只增加类级模块结构门禁；`scripts/run-guards.sh` 仍为 62 条，CI 注释已改为“条数以实际输出为准”，未新建重复 job。

提交：`test(backend): 对照迁移已覆盖的模块边界守卫`。

---

## 13. BM-7：最终验收与交付

### 13.1 最终结构门禁

新增最终测试，直接执行：

```java
BusinessApplicationModules.of().verify();
```

并同时断言：

- 模块精确等于 17 域；
- config/framework/modelruntime/retrieval/agentengine 不在模块图中；
- 所有模块 `isOpen()==false`；
- 所有域根都显式包含 `allowedDependencies`，包括空数组；
- 所有实际跨域依赖都能由声明解释；
- Named Interface 精确等于批准的公开面清单；
- 没有 `:: *`；
- 没有业务域 controller/service/repository/mapper/domain/adapter 整包公开；
- 主码导入面、模块清单和公开面断言非空；
- 没有 `detectViolations().filter(...)` 或等效忽略逻辑；
- 没有为 Modulith 新增违例基线文件。

报告型 `detectViolations()` 可以保留用于诊断，但最终门禁必须是无过滤的 `verify()`。执行 Agent 应用源码扫描测试确认 `verify()` 存在于实际测试类中，避免只写文档不接线。

**实施**：最终门禁落在 `backend/app/src/test/java/com/ragagent/arch/BusinessApplicationModulesVerifyTest.java`；除 `verify()` 外还精确断言 17 域依赖矩阵、Named Interface 清单、显式空数组、无 unnamed root 公开类型、无 `:: *`、无实现包暴露、无违例 filter/基线文件。三组红态演练结果见 §14.10。

### 13.2 最终红态演练

至少在最终 `verify()` 上验证三类探针：

1. 新增一个跨域 service 引用，必须红；
2. 删除一条真实需要的 allowedDependency，必须红；
3. 制造两个业务域之间的模块级依赖环，必须红。

恢复后再次全绿。探针不得提交。

### 13.3 全量验收矩阵

逐项实际执行并记录：

- [ ] `mvn -B clean verify`；
- [ ] `python3 scripts/dev/test-summary.py`，分模块测试数与 BM-0 对账，所有减少/新增跳过有解释；
- [ ] `bash scripts/run-guards.sh`，实际数量不少于既有 62，除非 BM-6 有经红态证明的删除；
- [ ] `mvn -B spotless:check`；
- [ ] 真 PG `RAGAGENT_PG_IT=true mvn -B -Pit -pl backend/app verify`；
- [ ] `python3 scripts/dev/verify-pg-tenant-isolation-reports.py backend/app/target/failsafe-reports`；
- [ ] `bash scripts/dev/ci-smoke.sh`；
- [ ] `frontend/npm run check:api`；
- [ ] `frontend/npm run type-check`；
- [ ] `frontend/npm test`；
- [ ] `frontend/npm run build`；
- [ ] 执行与 CI 同口径的 `docker build --build-arg VERSION=boot35-modulith --build-arg BUILD_TIME="$(date -u +%Y-%m-%dT%H:%M:%SZ)" -t ragagent-server:ci .`；
- [ ] 执行 `docker run --rm --entrypoint sh ragagent-server:ci -c 'test -s /app/app.jar && test -s /app/build/generated-migrations/V1__baseline.sql'`，确认 jar 与迁移目录随镜像落地；
- [ ] 依赖树无 Modulith events/runtime 等越界工件；
- [ ] `git diff` 无金片、OpenAPI、migration、前端契约的未批准变化；
- [ ] 工作区无探针、临时类和临时配置残留。

### 13.4 文档更新

- README：Boot 3.5，简述 17 域 Modulith 结构约束；
- `docs/03-整体架构.md`：业务模块模型、公开面和组合根口径；
- `docs/02-技术栈原理与优缺点.md`、`docs/详细技术文档.md`：当前 Boot 版本事实；
- `docs/internal/HANDOFF.md`：新增本批完成记录、实际测试/守卫数、遗留偏差和下一批 Sa-Token 前置条件；
- 本方案 §14：填入每个任务提交、实际验证、遗留项。

不得把“Boot + Modulith 完成”扩大解释为“整个蓝图完成”。本批只关闭版本和 Java 业务模块结构两项。

最终提交：

```text
docs: 记录 Boot 3.5 与 Modulith 实施验收
```

**完成后只报告结果，不主动推送；等待用户确认。**

---

## 14. 实施台账（执行 Agent 填写）

### 14.1 任务记录

| 任务 | 状态 | 提交 SHA | 实际验证 | 遗留/偏差 |
|---|---|---|---|---|
| BM-0 基线冻结 | 已完成 | `1b117f8db` + `07c2cdc5a` | `mvn -B clean verify` 绿（app 4723 / framework 241 / model-runtime 299 / retrieval 158 / agent-engine 168）；62 守卫；前端 861；真 PG IT 41/0/0/0；冒烟通过 | 见 D-06～D-08 |
| BM-1 Boot 3.5.16 | 已完成 | `f7d0c7400` | `mvn -B clean verify` 绿（4723 / 241 / 299 / 158 / 168）；62 守卫；前端 861；真 PG IT 41/0/0/0；冒烟通过；版本守卫红态探针有效 | 2 处已确认契约差异：JSON 列号 4→1、OpenAPI 3 处中文描述修正 |
| BM-2 17 域模型 | 已完成 | `01ad871b1` | 模块精确 17 域；`mvn -B clean verify` 绿（app 4725 / 其余同基线）；62 守卫；初始违例 3086 条（全部为未暴露 api/特殊面，无模块环） | ArchUnit 由 1.3.0 升 1.4.2（Modulith 传递版本） |
| BM-3 公开面与依赖台账 | 已完成 | `af8e98003` | 源码 import + Modulith 3086 违例 + R-3 交叉对账；40 条边；17 域矩阵与 5 个 Named Interface 登记；customer 脚本修正后 strict 绿 | 未执行整份 `--write`（见 D-09） |
| BM-4 favorite 样板 | 已完成 | `77d922d1e` | 显式空依赖 + api/dto Named Interface；3 组红态探针全部有效；`mvn -B clean verify` 绿（app 4728）；62 守卫；favorite 契约 5 项 + 边界 3 项 | 无 |
| BM-5A 基础域 | 已完成 | `faa6c586a` | audit/model/vectorstore 空依赖、websearch 依赖 audit/auth；4 个 api Named Interface；违例 3086→2649，5A 目标域剩余 0 | 为满足 websearch 声明，提前登记 auth.api（5B 再收 auth 根） |
| BM-5B storage/auth | 已完成 | `3ae6d7f63` | storage 空依赖 + api/support/fileserve；auth 依赖 audit/storage api；违例 2649→2404，storage/auth 目标剩余 0 | 无 |
| BM-5C customer/channel/agentmanagement | 已完成 | `e0352f0dc` + `b62d2f2ee` | 三域显式依赖声明；公开面登记后违例 2404→0，5C 声明后保持 0；62 守卫 | 为消除声明顺序耦合，28 个 Named Interface 先单独提交（`e0352f0dc`） |
| BM-5D datasource/knowledge/memory/mcp | 已完成 | `9ee5de00c` | 四域显式依赖；McpWiring 等价移入 mcp.config 并同步装配点/包索引/域索引；违例保持 0；62 守卫 | 包索引/overview 的 package-info 计数同步 426→427 |
| BM-5E agenttools/initialization | 已完成 | `f06c3fdfb` | agenttools 依赖 auth/knowledge/websearch api；initialization 依赖 knowledge/storage api；违例保持 0；62 守卫 | 无 |
| BM-5F session | 已完成 | `b3ff5b000` | session 显式声明 14 个依赖（含 agenttools runtime、knowledge wiki）；17 域全部收口；违例保持 0；62 守卫 | 无 |
| BM-6 守卫对照 | 已完成 | `884680898` | 7 类规则逐项对照；结论“全部保留”，无删除；CI 注释 48→以实际输出为准；62 守卫仍绿 | 无 |
| BM-7 最终验收 | 已完成 |  | 无过滤 `verify()` + 三组红态均红后恢复；最终全量 app 4730；62 守卫；前端 861；PG IT 41；冒烟通过；镜像 jar+迁移 | 见 §14.10 |

### 14.2 测试数量对账

| 范围 | BM-0 run/failure/error/skipped | BM-1 | BM-7 | 差异解释 |
|---|---|---|---|---|
| framework | 241 / 0 / 0 / 0 | 241 / 0 / 0 / 0 | 241 / 0 / 0 / 0 |  |
| model-runtime | 299 / 0 / 0 / 1 | 299 / 0 / 0 / 1 | 299 / 0 / 0 / 1 | 跳过为 `RemoteApiChatTest.liveRemoteApiChat`（无 provider key，白名单） |
| retrieval-engine | 158 / 0 / 0 / 0 | 158 / 0 / 0 / 0 | 158 / 0 / 0 / 0 |  |
| agent-engine | 168 / 0 / 0 / 0 | 168 / 0 / 0 / 0 | 168 / 0 / 0 / 0 |  |
| app | 4723 / 0 / 0 / 1 | 4725 / 0 / 0 / 1 | 4730 / 0 / 0 / 1 | 无 PG 环境时 `SchemaBaselineContractTest` 条件跳过；PG 运行 4730 / 0 / 0 / 0；BM-2 +2、BM-4 +3、BM-7 +2 模型测试 |
| 真 PG IT | failsafe 41 / 0 / 0 / 0 | 41 / 0 / 0 / 0 | 41 / 0 / 0 / 0 | 报告门槛 20 + 9，零跳过 |
| 前端 | 861 / 0 | 861 / 0 | 861 / 0 | type-check、check:api、build 同批通过 |

### 14.3 依赖变化登记

| 工件 | BM-0 | BM-1/BM-2 | 原因与证据 |
|---|---|---|---|
| Spring Boot | 3.3.13 | 3.5.16 | 本批明确目标 |
| Spring Framework | 6.1.21 | 6.2.19 | Boot 3.5.16 BOM |
| Jackson | 2.17.3 | 2.21.4 | Boot BOM，不单独覆盖 |
| JUnit Platform | 1.10.5 | 1.12.2 | 依赖树/Surefire |
| jakarta.servlet-api | 6.0.0 | 6.0.0 | Boot 3.5.16 仍为 6.0.0 |
| Spring Modulith | 无 | 1.4.14 | 本批明确目标；core 1.4.14 的 POM 依赖 ArchUnit 1.4.2，BM-2 实测决定是否同步 |
| ArchUnit | 1.3.0 | 1.4.2 | Modulith core 1.4.14 的 POM 依赖 1.4.2；根 POM 原 1.3.0 会把传递版本压回旧线。升到 1.4.2 后现有 44 项架构测试全绿 |

### 14.4 未解决偏差登记

| 编号 | 偏差 | 为什么不在本批解决 | 后续归属 |
|---|---|---|---|
| D-01 | knowledge.wiki 内嵌于 knowledge | 不借本批重划域 | 另立域边界评审 |
| D-02 | tenant/system 能力合并在 auth | 不重划认证与租户域 | Sa-Token 方案前复核 |
| D-03 | session → agenttools 运行面 | 保留既有紧耦合，不做业务解耦 | 后续 Agent 工具 SPI 专项 |
| D-04 | storage 非 api 技术契约面 | 保持现有文件服务/配置形态 | 后续存储公开面评审 |
| D-05 | 包级 SCC 既有基线 | 模块零环不等于包级零环 | 既有解环专项 |
| D-06 | `mvn clean verify` 末尾 javadoc 分叉重跑 `initialize`，删除 `build/generated-migrations` | 既有构建生命周期问题，不在模块边界批次内修 | 另立构建修复；当前在独立守卫/冒烟前手动恢复 |
| D-07 | `test-summary.py` 未登记 `SchemaBaselineContractTest` 的条件跳过 | BM-0 已按脚本既定机制登记；不改变测试语义 | 已关闭 |
| D-08 | 架构测试用裸 `DocumentBuilder` 解析 mapper XML，依赖外网 MyBatis DTD；首次 PG IT 因连接超时误红 | 既有测试健壮性问题，重跑已绿；本批不改测试工具 | 后续改为离线 DTD/EntityResolver |
| D-09 | `check-domain-contracts.py` 基线仍是 6 条，实际已 40 条；另有 4 处陈旧类可收紧 | 整份 `--write` 会重写 340 行并掩盖审查；本批只补 `customer` 清单 | 既有域间契约专项 |

### 14.5 BM-0 基线证据（2026-12-04）

- 分支 `v0.12.3`（用户指定，替代方案 §6 的 `chore/boot35-modulith`），HEAD `7927b5531`。
- 环境：JDK 21.0.12.1、Maven 3.10.0、Node 26.0.0、npm 11.12.1、Docker 29.4.0。
- `mvn -B clean verify`：BUILD SUCCESS；app 4723 / framework 241 / model-runtime 299 / retrieval-engine 158 / agent-engine 168；守卫 62/62。
- 前端：`check:api`、`type-check`、861 tests、`build` 全绿。
- 真 PG IT：`RAGAGENT_PG_IT=true mvn -B -Pit -pl backend/app verify` 通过；failsafe 41/0/0/0；报告门槛 20+9 通过；首次因 D-08 误红，重跑绿。
- 冒烟：`/health=200`、`/v3/api-docs=404`、`/scalar=404`。
- Docker：`ragagent-server:ci` 构建通过；镜像内 `/app/app.jar` 与 `/app/build/generated-migrations/V1__baseline.sql` 均存在，`VERSION=boot35-modulith`。
- 证据目录：`build/assessment/boot-modulith/baseline/`（已 gitignore，不提交）。

### 14.6 BM-1 升级证据（2026-12-04）

- 依赖实测：Boot 3.5.16、Spring Framework 6.2.19、Jackson 2.21.4、JUnit Platform 1.12.2、Flyway 11.7.2、H2 2.3.232、jakarta.servlet-api 6.0.0；springdoc 2.8.17、MyBatis-Plus 3.5.17 未变。
- 主码兼容点：`GlobalExceptionHandler` 的 `getAllValidationResults()` 在 Spring 6.2 标记 removal，改 `getParameterValidationResults()`；framework 主码 `-Werror` 下编译通过。
- 全量：`mvn -B clean verify` 绿（4723 / 241 / 299 / 158 / 168；62 守卫）；前端 861/0 且 `check:api` 逐字一致；真 PG IT 41/0/0/0；冒烟 `/health=200`、文档 404/404；版本守卫红态探针（3.5→3.4）非零退出，恢复后绿。
- 已确认契约差异：
  1. `mb-apc-put-badjson.json` 的 Jackson 非法 JSON 诊断 `column: 4 → 1`；错误码、message、语义不变。
  2. OpenAPI 三处中文 description 由历史双重编码乱码修正为正确中文；语义比对路径/schema 零变化；同步重生成 `frontend/packages/api-client/src/schema.d.ts`（仅 3 行注释）。
- 未变项：`@MockBean` 两处仅 deprecation warning（测试编译不启用 `-Werror`），不在 BM-1 混入替换。
- 证据目录：`build/assessment/boot-modulith/boot-3.5.16/`（已 gitignore，不提交）。

### 14.7 BM-2 模型证据（2026-12-04）

- 依赖：`spring-modulith-api:1.4.14`（compile）、`spring-modulith-core:1.4.14`（test）；无 events/runtime/actuator/observability 工件。
- ArchUnit：Modulith 传递要求 1.4.2，根 POM 由 1.3.0 升到 1.4.2；`ArchitectureRulesTest` 等 44 项架构测试全绿。
- 模型：`BusinessApplicationModulesTest` 精确断言 17 域，排除 config/framework/modelruntime/retrieval/agentengine；每个域 base package 有类。
- 初始违例 3086 条，全部为 `depends on non-exposed type`，无模块环；按目标一级子包：api 2587、wiki 215、knowledge 109、support 90、fileserve 41、datasource 25、web 11、sql 8。该计数只作诊断，不是永久基线。
- 结论：所有违例都能由 `api` + `wiki`（knowledge.wiki.api）+ `runtime`（agenttools 五个运行面）+ `support/fileserve`（storage）覆盖，无需 dto 公开面（当前零跨域 dto 依赖）。
- 证据目录：`build/assessment/boot-modulith/modulith/`（已 gitignore，不提交）。

### 14.8 BM-3 台账证据（2026-12-04）

- 源码 import：466 条 api 引用 + 55 条特殊面（storage.support 43 / fileserve 12、agenttools 运行面 48、knowledge.wiki.api 7）；customer 源边 4 条（`customer→audit` 等），补 `DOMAINS` 后实际 40 条边 / 276 类，strict 通过。
- Modulith 3086 条违例与 import 边在源/目标域上完全一致；2587 条 api 可全部由 `api` Named Interface 覆盖，其余由 `wiki`/`runtime`/`support`/`fileserve` 覆盖。
- `check-domain-contracts.py` 未 `--write`：基线仍为 6 条；`--list` 的 4 条客户侧新增边均为 level-ok，不触发棘轮。整份重写会把 340 行现状一次性吞进基线，留 D-09。
- 根 public 类型盘点：仅 `com.ragagent.mcp.McpWiring`（@Configuration，无跨域消费者）；BM-5D 等价移到 `mcp.config` 并同步装配点清单。
- 证据目录：`build/assessment/boot-modulith/modulith/domain-contracts-list.txt`（已 gitignore）。

### 14.9 BM-4 favorite 样板证据（2026-12-04）

- 结构：`favorite` 显式 `allowedDependencies = {}`；`favorite.api`/`favorite.dto` 分别登记 `api`/`dto`；`FavoriteCode`、`FavoriteResponse` exposed，`UserResourceFavoriteService` internal。
- 红态探针：
  1. 临时新增 `audit.ProbeFavoriteLeak` 引用 favorite.service：Modulith 报精确边 `audit -> favorite.service.UserResourceFavoriteService`，边界测试红；既有 `check-domain-contracts` 同样红。
  2. favorite 临时改 OPEN：`isOpen()==false` 断言红。
  3. 临时移除 `@NamedInterface("api")`：公开面断言红。
- 探针均未提交；恢复后定向回归 10/0/0/0、全量 `mvn -B clean verify` 4728/241/299/158/168、62 守卫全绿。
- 证据目录：`build/assessment/boot-modulith/modulith/favorite-*.log`（已 gitignore）。

### 14.10 BM-7 最终验收证据（2026-12-04）

- 最终门禁：`BusinessApplicationModulesVerifyTest` 执行无过滤 `ApplicationModules.verify()`；同时精确断言 17 域矩阵、Named Interface 清单、显式空数组、无 unnamed root 公开类型、无 `:: *`、无 controller/service/repository/mapper/domain/adapter 暴露、无违例 filter/基线文件。
- 三组红态演练（均未提交，恢复后绿）：
  1. `audit` 引用 `favorite.service.UserResourceFavoriteService` → `verify()` 抛 `Module 'audit' depends on module 'favorite' ... Allowed targets: none`。
  2. 从 `websearch` 删除 `auth :: api` → `verify()` 抛 `depends on named interface(s) 'auth :: api' ... Allowed targets: audit :: api`，并列出 3 个消费类。
  3. 临时给 `audit` 加 `knowledge :: api` 并引用 `KnowledgeBaseReadPort` → `verify()` 抛 `Cycle detected: Slice audit ->`。
- 最终全量：`mvn -B clean verify` app **4730/0/0/1**（framework 241、model-runtime 299/1、retrieval 158、agent-engine 168）；62 守卫；`spotless:check` 通过。
- 前端：`check:api`、`type-check`、861/0、console+widget build 全绿。
- 真 PG：`RAGAGENT_PG_IT=true mvn -B -Pit -pl backend/app verify` 通过；failsafe 41/0/0/0；报告门槛 20+9。
- 冒烟：`/health=200`、`/v3/api-docs=404`、`/scalar=404`。
- 依赖树：`spring-modulith-api:1.4.14` compile、`spring-modulith-core:1.4.14` test、`archunit:1.4.2` test；无 events/runtime/actuator/observability。
- Docker：`ragagent-server:ci` 构建通过；镜像内 `/app/app.jar` 与 `/app/build/generated-migrations/V1__baseline.sql` 均存在，`VERSION=boot35-modulith`。
- 证据目录：`build/assessment/boot-modulith/modulith/`（已 gitignore）。

---

## 15. 最终 Definition of Done

只有以下全部为真，才可向用户报告“Boot 3.5.16 + Modulith 实施完成”：

1. Boot 3.5.16 有独立、全绿、可回退提交。
2. Modulith 版本为 1.4.14，依赖范围与 §3.2 一致。
3. 模块模型恰好是现有 17 个业务域，五个非业务顶层包被明确排除且未知包不会被静默忽略。
4. 每个域都有显式 allowedDependencies；公开面以 api/dto Named Interface 表达，特殊面逐项批准。
5. 无 OPEN 模块、无 `:: *`、无 violation filter、无违例基线、无空转测试。
6. 无过滤的 `ApplicationModules.verify()` 通过，三类红态探针均证明有效。
7. 现有架构、SQL、租户、RLS、路由、契约守卫仍有效；任何删除都有等价红态证据。
8. 全量 Maven、真 PG IT、启动冒烟、前端四项检查和 Docker 相关现有 CI 路径均通过。
9. 测试数和跳过项与 BM-0 对账完成，无静默覆盖损失。
10. 无未经批准的 HTTP/JSON/SSE/OpenAPI/数据库变化，无数据库迁移新增。
11. HANDOFF、当前架构文档和本方案台账已更新，遗留偏差没有被写成已完成。
12. 所有任务逐提交完成，未主动推送。

完成本批后，下一步才进入独立 Sa-Token 方案：先复用已稳定的 auth/customer/channel/session 边界，盘点现有 JWT、API Key、RBAC、WebSocket、Embed/IM 和租户上下文，再设计兼容与灰度切换；不得把认证替换回灌进本批提交。
