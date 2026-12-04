# W6 RLS 批（PostgreSQL 行级安全）——量化先行的执行方案

- **日期**：2026-11-23　**状态**：待评审（先执行 W6-0 量化，据数据拍板 A/B/C）
- **上游**：蓝图 D5（隔离=插件自动注入+RLS 兜底）、蓝图计划1 Task 5（fail-closed 策略模板）、framework-optimization-roadmap-2026-11-22 §WP4
- **性质**：**先量化再拍板**，不默认按蓝图上 RLS——量化结果可能导向更便宜的替代方案

---

## 0. 现状基线（2026-11-23 实测）

| 事实 | 数据 |
|---|---|
| 租户过滤机制 | `TenantFilterGuard`（framework/persistence，InnerInterceptor，**探测型不改写 SQL**），46 表注册表（TENANT_TABLES） |
| 运行模式 | `tenant-filter-guard: enforce`（application.yml:69，SELECT 缺租户谓词即抛 `MybatisPlusException`） |
| fail-open 边界 | 方言/动态 SQL **解析失败放行**（类注释明示）；JOIN 次表与 UNION 分支不查；`tenant_id` 子串出现即算过（宁漏勿误） |
| 豁免机制 | 无 `@IgnoreTenant` 注解（主码 0 处）；靠 46 表白名单 + 手写 tenant_id 谓词 |
| 数据源账号 | **单属主 `postgres`**（application.yml:34 `DB_USER:postgres`）——RLS 对属主不生效 |
| 测试库 | **H2 内存库**（`jdbc:h2:mem:testdb`），**不支持 RLS**——4292 条测试全在 H2 上 |
| JdbcTemplate 使用 | 仅 10 个文件（ArchUnit 白名单已限住） |
| RLS 历史 | git 全历史无实现提交（plan03「RLS 12 绿」的记忆已过期） |

**结论**：当前没有数据库层兜底——租户隔离的全部重量压在应用层一个 fail-open 的探测守卫上。RLS 的价值是真实存在的（纵深防御），但**它的紧迫性和成本形状必须由量化数据决定**。

## 1. W6-0 量化先行（0.5 天，三个数据点）

### D1. enforce 档的真实拦截面（运行期证据）

开发栈起应用（`scripts/dev/dev-up.sh`），跑一轮常规界面操作（登录、知识库列表/详情、问答、设置页），然后：

```bash
# 统计拦截次数与分布（哪些表、哪类 SQL 触发缺谓词拦截）
docker logs WeKnora-app-dev 2>&1 | grep -c "TenantFilterGuard"
docker logs WeKnora-app-dev 2>&1 | grep "TenantFilterGuard" | grep -oE "(FROM|from|JOIN|join) [a-z_]+" | sort | uniq -c | sort -rn | head -20
```

**判读**：拦截 ≈ 0 → guard 在常规路径上无漏网（好信号，但不能证明没有边缘漏网）；拦截 > 0 → 列出被拦的 SQL 形态，判断是「guard 误报」（该放行的被误拦）还是「guard 兜底」（真越权被拦下）。

### D2. 绕过 MyBatis 的直写路径（guard 覆盖盲区）

`TenantFilterGuard` 是 MyBatis InnerInterceptor，**只管 MyBatis 通道**。统计绕过面：

```bash
# JdbcTemplate 直写（不经 MyBatis）的使用点与 SQL 形态
grep -rn "jdbcTemplate\.\|JdbcTemplate jdbc\|NamedParameterJdbcTemplate" backend/app/src/main backend/retrieval-engine/src/main backend/model-runtime/src/main --include="*.java" | grep -v "import\b" | head -30
# 这些 SQL 里带 tenant_id 谓词的比例（guard 管不到的地方是否手写补齐了）
```

**判读**：JdbcTemplate 直写 SQL 若**没带** tenant 谓词且 guard 管不到 → **真实越权漏洞**（RLS 必做，或先补这些点的谓词——比 RLS 便宜）。

### D3. 46 表查询的解析失败率（fail-open 缺口有多大）

fail-open 的核心风险是「jsqlparser 解析失败 → 放行」。抽查 46 表的 SQL 形态：

```bash
# 手写 SQL（注解 SQL + XML + 字符串拼接）在全部查询里的占比——这些是解析失败的高发区
grep -rn "@Select\|@Update\|@Insert\|@Delete" backend/app/src/main --include="*.java" | wc -l
find backend/app/src/main -name "*.xml" -path "*mapper*" | wc -l
# 复杂 SQL 形态（WITH / UNION / 特殊函数 / 子查询嵌套）——jsqlparser 可能解析失败的形态
grep -rln "WITH \|UNION\|LATERAL\|jsonb_\|string_agg\|array_agg" backend/app/src/main --include="*.java" --include="*.xml" | wc -l
```

**判读**：解析失败率高的 SQL 形态越多，fail-open 的口子越大。若复杂 SQL 占比 < 5%，fail-open 缺口很小，先收紧「解析失败→拦截」的成本远低于 RLS 全量批。

## 2. 决策树（量化后拍板）

| 量化结果 | 拍板 | 方案 | 成本 |
|---|---|---|---|
| D1≈0 且 D2 无越权 且 D3 低 | **A. 只收紧 guard 的 fail-open**（「解析失败放行」改「解析失败拦截」+ 已知缺口登记） | 0.5 天 | 最小 |
| D2 有真实越权（JdbcTemplate 直写跨租户） | **B1. 先补直写点谓词**（D2 列出的每一处），再视 D1/D3 决定是否 RLS | 0.5~1 天起 | 小且止血快 |
| D1 有真实越权被拦（guard 在兜底但工作正常）+ D3 高 + 团队要 SaaS 强度隔离 | **B2. RLS 全量批**（§3 完整方案） | 3~5 天 | 大但一次到位 |
| 量化显示 guard 与业务 SQL 已足够严、SaaS 多租户强度非当前需求 | **C. 不做**（guard + 白名单维持，RLS 列入第二阶段观察项） | 0 | 零 |

**推荐预期（诚实版）**：当前 enforce 档 guard 已在拦截（兜底有效），JdbcTemplate 面仅 10 文件（很小）——**最可能落在 A 或 B1**（收紧 fail-open + 补直写点谓词，而不是 46 表 RLS 全量）。但这是预期不是结论，由 D1~D3 的数据说话。

## 3. 若拍 B2（RLS 全量批）的完整方案（3~5 天）

蓝图 Task 5 的四个技术钉子**必须带走**（实测换来的洞见）：

1. **fail-closed 策略模板**（防池化连接残留空串坑）：
   ```sql
   tenant_id = nullif(current_setting('app.tenant_id', true), '')::bigint
       OR current_setting('app.tenant_id', true) = 'system'
   ```
   **禁止**「会话变量为空则放行」——`SET LOCAL` 结束后池化连接上 `current_setting` 返回**空串而非 NULL**，写成空则放行等于给这条连接永久开全租户权限。
2. **系统通道显式哨兵 `'system'`**（@IgnoreTenant 等系统任务用）——不能不写值（空串会被策略拒绝）。
3. **属主/应用双账号**：Flyway 用属主建表，应用运行用**非属主** `ragagent_app`（否则 RLS 对属主不生效、测试假绿）。`deploy/db/init/10-roles.sql` 建角色 + V 迁移授权（ALTER DEFAULT PRIVILEGES）。
4. **`staleSessionVariableAfterTransactionDeniesAllRows` 测试钉** + **四步反向验证**（注释 SET LOCAL / 只留裸 JdbcTemplate / 去掉 nullif / 临时信任头）——每一步都必须红，证明测试真的在测 RLS 而非假绿。

实施顺序（承接 WP4 路线图但按实测修正）：
- **W6a**：双账号 + 受限角色基建 + 真 PG 测试轨（Testcontainers `ragagent/postgres:17-pgvector-pgroonga` 或 dev PG 的 `ragagent_app`）——H2 不支持 RLS，4292 条测试的 RLS 断言只能跑在真 PG 上，测试基建是最大的一座成本山（1~1.5 天）。
- **W6b**：`TenantLineInnerInterceptor`（MyBatis-Plus 自动注入 tenant 谓词）注册，与 TenantFilterGuard 并存双锚——`SET LOCAL app.tenant_id`（事务内）/ `set_config(...,false)`（非事务降级，结束清回空串）；`@IgnoreTenant` 注解+切面（保存原值恢复，不写死 false）。
- **W6c**：46 表 RLS 策略 DDL（fail-closed 模板）+ FORCE ROW LEVEL SECURITY；手写 tenant_id 谓词按棘轮分批清零（插件已自动注入，手写是重复）；删三守卫 + 白名单（验证 diff=0 后切换）。
- **W6d**：`TenantAwareJdbcTemplate`（JdbcTemplate 路径同规则设会话变量）+ fail-closed 缺上下文即抛 `TenantContextMissingException`（不是 PG 的 `invalid input syntax for type bigint: ""`）；四步反向验证 + 全量 verify + 50 守卫。

## 4. 评审焦点（先答这四问再开工）

1. **量化方法认可吗**：D1 用开发栈日志统计、D2 用 JdbcTemplate 使用点枚举、D3 用复杂 SQL 形态占比——这三项能否覆盖 fail-open 的真实缺口？还是需要补一个「跨租户读取的负面对拍用例」（手动构造 tenant A 的 token 读 tenant B 的资源验证 guard 行为）？
2. **决策树的拍板阈值**：D3 的「复杂 SQL 占比 < 5%」门槛是否合理？还是改看「解析失败的真实发生次数」（要 guard 加 debug 日志跑一轮）？
3. **若拍 B2，真 PG 测试轨的形态**：Testcontainers 容器（CI 友好但本地起镜像慢）vs dev PG 的受限角色（复用开发栈但 CI 也要起同款）——倾向哪个？
4. **46 表策略 DDL 的归属**：进 Flyway 版本化迁移（V4__rls_policies.sql）还是 deploy/db/init（库初始化脚本）？建议 Flyway（与表结构同生命周期）。

## 5. 明确不做（本批边界）

- 不做「按 schema 分库」（D6：动态数据源渗透事务/迁移/缓存/后台任务，远超本批）；
- 不做「读侧 JOIN 次表与 UNION 分支的 RLS 等价校验」——guard 边界收窄是登记在案的已知限制，RLS 策略天然覆盖它们（DB 层无关 JOIN 形态），无需额外工作；
- 不动现有 46 表的数据行（RLS 只加策略不改数据）。
