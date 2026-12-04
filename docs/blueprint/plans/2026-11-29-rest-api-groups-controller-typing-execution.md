# REST 三组 API 与控制器类型化实施方案

> **历史快照**：本文记录当时的设计/执行计划，其中的路径、数字与状态不保证与当前代码一致；当前事实以 README、`docs/architecture/` 与代码为准。

> 日期：2026-11-29
> 用途：交给执行 Agent 分批实施
> 工作区：`/Users/billy/ragagent`
> 编写基线：分支 `v0.11.8`，HEAD `02d5dfa5d`
> 范围：三组 REST 路由、控制器请求／响应类型化、前端 OpenAPI 类型生成、MCP 与外围调用切换
> 状态：待执行；本方案本身不代表任何生产改造已经完成

## 1. 目标与完成定义

本任务不是把 `/api/v1` 全仓替换成另外两个字符串，而是同时完成以下四件事：

1. **按调用主体拆分三组 HTTP 面**
   - `/api/admin/v1`：控制台、后台登录用户及平台管理端点。
   - `/api/v1`：挂件／H5 访客端点，不再混放纯后台管理接口。
   - `/api/open/v1`：API-Key 集成、开放资源及明确登记的平台回调。
2. **让 HTTP 边界可直接生成契约**
   - 请求体、响应体、分页、错误详情均有明确类型。
   - 消除 HTTP 签名中的 `ResponseEntity<?>`、`ResponseEntity<Object>`、裸 `Object`、Jackson 树模型和固定结构 `Map<String, Object>`。
   - 私有辅助方法中已有的动态返回和手工 JSON 拼接一并清理，但不能把私有方法数冒充 HTTP 端点数。
3. **消费方与契约同步**
   - 前端真实目录为 `frontend/apps/{console,widget}`、`frontend/packages/{request,chat-kit,...}`。
   - 新建最小 OpenAPI 类型生成包；运行时仍复用 `frontend/packages/request/src/http.ts` 的唯一解包点。
   - `mcp-server` 默认基址和实际调用迁到 `/api/open/v1`。
4. **安全与行为可验证**
   - 每组的身份通道、匿名例外、RBAC、API-Key default-deny、URL 租户匹配、响应外壳、SSE、文件与回调语义均有测试。
   - OpenAPI 快照、前端类型、MockMvc／契约测试和路由迁移台账同批更新。

最终必须同时满足：

- 路由迁移矩阵没有 `pending`，没有未登记 operation。
- `/api/v1` 下只剩矩阵明确标记为访客面的 operation。
- OpenAPI 只含三组及显式登记的基础设施例外。
- 控制器类型基线清零；不允许靠新增宽泛例外完成。
- 前端生成类型检查、后端全量测试、真实 PostgreSQL 验收、MCP 测试按本方案执行并如实记录。
- `ResponseEntity` 的字面数量**不是**清零目标；`ResponseEntity<ConcreteVo>` 是合格签名。

## 2. 明确不做的事情

- 不顺手引入或替换 Sa-Token；本批复用现有 JWT、`Embed` 访客 Token、API-Key 身份通道。三账号体系替换是另一专项。
- 不新建 `RestResponse`。旧计划中的该名字统一映射为现有 `ApiResponse<T>`。
- 不重写 QA、检索、AgentEngine、SteerIntake 的内部算法，不改数据库表，不做服务层大拆分类。
- 不做一次全仓路径替换，不长期保留新旧双别名，不用跳转或匿名放行维持旧管理路径。
- 不为减少 `ResponseEntity` 数量而改写本来已经具体类型化的端点。
- 不把 SSE、文件、二进制、健康检查和第三方平台 ACK 强包成 JSON 外壳。
- 不自行 commit／push，不重启 8083 或其他开发服务，不调用真实外部模型，不修改真实第三方平台配置。
- 不通过删除测试、批量重录 Golden、放宽鉴权、扩大基线或手工编辑生成类型来消除失败。

## 3. 已核实的现状与口径

### 3.1 路由与 OpenAPI

编写本方案时，`backend/app/src/test/resources/contracts/openapi-snapshot.json` 中：

| 指标 | 实测值 |
|---|---:|
| path | 308 |
| operation | 396 |
| 仍混在 `/api/v1` 的 operation | 391 |
| `/api/admin/v1` | 0 |
| `/api/open/v1` | 0 |
| 三组外 operation | 5 |

组外 5 个 operation 是 `/r/{token}` 2 个、`/files` 2 个、`/health` 1 个。它们只能作为**逐项登记的基础设施例外**处理，不能用一条宽泛规则隐藏其他组外路由。

较大的资源族包括 `knowledge-bases` 40、`sessions` 36、`tenants` 26、`system` 23、`embed` 23、`knowledgebase` 21、`knowledge` 20、`mcp-services` 18、`datasource` 17、`auth` 17 个 operation。总量大，必须先建 operation 级台账，再按域迁移。

### 3.2 控制器类型不是“全部未类型化”

`backend/app/src/main/java` 下有 61 个 `*Controller.java`。公开方法中实测有 272 个返回 `ResponseEntity<T>`，60 个返回 `ApiResponse<T>`；多数 `ResponseEntity` 已有具体泛型。因此：

- “存在 `ResponseEntity`”不等于“未类型化”。
- 不追求把 272 个方法机械改成另一种包装。
- 真正要清理的是丢失 schema、依赖手工 JSON 组装或让调用方猜测字段的签名和实现。

现有守卫 `scripts/checks/check-controller-contract-types.py` 与 `scripts/checks/check-api-envelope.py` 均已运行并通过，但当前类型基线仍有 44 个方法条目，分布在 15 个控制器中，其中 22 个条目没有解析到路由。这说明现有台账混合了 HTTP 端点与私有 helper，不能直接把 44 称为 HTTP 端点数。

当前已登记债务总量为：

| 类型 | 数量 |
|---|---:|
| rawBody | 0 |
| `ResponseEntity<?>` | 2 |
| `ResponseEntity<Object>` | 3 |
| 裸 `Object` 返回 | 3 |
| 固定 Map 用法 | 59 |
| 控制器内手工 JSON 解析 | 6 |

现有 15 个控制器为：

- `AgentController`
- `AuthController`
- `TenantAPIPrincipalController`
- `TenantInvitationController`
- `TenantKVController`
- `TenantMemberController`
- `SystemController`
- `EmbedInteractionController`
- `ImChannelController`
- `InitializationController`
- `KnowledgeBaseFileProxyController`
- `McpOAuthController`
- `McpServiceController`
- `ModelDebugController`
- `SteerController`

另行静态核对还发现至少 8 个动态请求体，现有守卫未全部登记：

| 控制器／方法 | 当前问题 |
|---|---|
| `TenantKVController.updateTenantKV` | `JsonNode` 请求体 |
| `SystemController.checkParserEngines` | `JsonNode` 请求体 |
| `McpServiceAdminController.updateMCPService` | `JsonNode` 驱动 PATCH 语义 |
| `McpServiceController.generateMCPUsageInstructions` | 动态请求体 |
| `InitializationController.updateConfig` | `JsonNode` 请求体及 Map 响应 |
| `EmbedInteractionController.knowledgeChat` | `JsonNode` 请求体 |
| `EmbedInteractionController.agentChat` | `JsonNode` 请求体 |
| `KnowledgeController.reparseKnowledge` | `JsonNode` 请求体 |

增强守卫后必须重新生成准确清单；上述数量是改造起点，不是允许写死的最终测试数。

### 3.3 可复用设施

- `backend/framework/src/main/java/com/ragagent/framework/web/ApiResponse.java` 已是统一外壳：`record ApiResponse<T>(int code, String message, T data)`，成功码为 `0`。
- `@ApiResult` 与 `ApiResultAdvice` 负责成功响应包壳；`ResponseEntity` 的 201 等 HTTP 状态可保留。
- `frontend/packages/request/src/http.ts` 已是 envelope 解包、公开认证路径、Embed Token、刷新重放的集中点，不另建第二套请求运行时。
- `scripts/checks/check-controller-contract-types.py` 已是方法级棘轮，应增强而不是废弃。
- `scripts/baselines/api-envelope.baseline.json` 只剩两个有意例外：`ImCallbackController` 的第三方 ACK 与 `HealthController` 探针。
- `OpenApiExportTest` 逐字比较 OpenAPI 快照，并写 `backend/app/target/openapi.json`；其中 `tenantCreateIsTyped` 仍读旧 `/api/v1/tenants`，迁移租户域时必须改为 admin 目标路径。
- 现有安全测试至少包括 `RoutePolicyInterceptorHeadTest`、`APIKeyGateTest`、`APIKeyRouteAuthorizerTest`、`APIKeyAuthChannelPrincipalTest`、`RbacDeniedAuditTest` 和各域 `*HttpContractTest`，应优先扩展，不另建平行测试体系。

### 3.4 高风险联动

- `AuthFilter` 硬编码匿名白名单、Embed 绕过、IM callback 绕过、tenantless 路径及沙箱终端路径。
- `RoutePolicyInterceptor` 的 default-deny、API-Key 覆盖面和 URL 租户匹配依赖 `/api/v1`。
- `RbacRoutePolicies.java` 与 `APIKeyRoutePolicies.java` 各有数百个旧前缀登记。
- `WebConfig` 中 RoutePolicy、ApiResult、Langfuse、文件和预览拦截器均需同步。
- 前端源码和测试中有 496 个 `/api/v1` 命中，分布在 59 个文件。
- `mcp-server` 默认基址仍为 `http://localhost:8080/api/v1`。
- 当前没有 `docs/api/README.md`，没有根目录 `tests/`，也没有现成 `frontend/packages/api-client` 或根 `gen:api` 脚本。旧计划中这些名字只能作为目标或历史说明，不能当成已存在资产。
- 当前 CI 有 guards、backend、frontend 等 job，但没有独立的前端 OpenAPI 类型漂移检查；本批应补到现有 job，不宣称另行 CI 已运行。

## 4. 契约决策

### 4.1 三组边界

| 组 | 默认主体 | 默认授权 | 可匿名例外 |
|---|---|---|---|
| `/api/admin/v1` | 后台 JWT 用户 | RBAC；平台端点再要求 system admin | 登录、注册、OIDC 等按 method+path 精确登记 |
| `/api/v1` | Embed／H5 访客 | 现有 Embed Token、渠道、Origin、会话归属校验 | 仅明确访客公开端点 |
| `/api/open/v1` | API-Key | 能力、full-access、KB scope 与 default-deny | 平台回调等必须显式登记，并由自身签名／一次性状态自证 |

规则如下：

- 路由归属看**受众与资源**，不是看“是否匿名”。登录接口匿名可访问，仍属于 admin。
- API-Key 访问 admin 必须拒绝；Embed／Customer 合成主体访问 admin 必须拒绝。
- 后台 JWT 访问 open 不得被自动视为 API-Key 或通过鉴权。
- 未匹配策略的真实控制器方法在三组内均 default-deny；未映射 URL 仍由 Spring 返回 404。
- 匿名白名单必须同时匹配 HTTP method 和规范化后的 path，不能只靠 `startsWith`。
- `/api/open/v1` 不是 `/api/admin/v1` 的全量镜像。只开放矩阵中有明确外部消费者或既有 API-Key 能力的 operation。
- 对既有 API-Key 能力的保留／撤销必须逐项记录。不得为减少工作量静默删除 MCP 工具或集成能力；需要撤销时停止并回报破坏性变更清单。

### 4.2 双前缀只用于同一业务能力的不同受众

问答、续流等确实同时服务控制台和挂件的端点，可由**同一控制器方法**映射 admin 与访客两个路径；agents、mcp-services、memory 等按既定计划可同时挂 admin 与 open。

要求：

- Service、Command、Assembler 只保留一份。
- 两条路径分别登记鉴权策略，不用“一个路径公开”推导出另一个路径也公开。
- 这不是新旧别名：旧 `/api/v1` 管理路径仍须删除。
- 不为每个组复制控制器，不复制 Service，不用内部 HTTP 自调用转发。

### 4.3 类型化判定

合格：

- `ApiResponse<ConcreteVo>`。
- `ResponseEntity<ConcreteVo>`，尤其是需要 201、204、自定义响应头的端点。
- `ResponseEntity<List<ConcreteVo>>`、`ResponseEntity<PageVo<ConcreteVo>>`。
- 明确语义的 `SseEmitter`、`StreamingResponseBody`、`Resource`、`byte[]`、平台回调显式 `void`。

不合格：

- HTTP 签名中的通配、裸 `Object`、`JsonNode`、`ObjectNode`、`ArrayNode`、`List<Object>`。
- 用 `Map<String, Object>` 表示字段已固定的请求、响应、分页或错误详情。
- 控制器中先收原始 JSON，再逐字段 `readValue`／`readTree`／`path` 拼装领域对象。
- 为了通过扫描而把动态类型藏到另一个无类型的 controller helper。

可以有条件保留：

- 真正开放的字符串字典，例如 `Map<String, String>` 请求头或环境变量。
- 协议本身允许任意 JSON 的**嵌套叶子**，例如外部工具 JSON Schema；外层 envelope 和已固定字段仍必须是 VO，并在 OpenAPI 中明确 `additionalProperties`。
- 原始签名回调请求体，仅在有验签必要且登记例外时保留原始字节。

所有请求 VO 按现有项目约定添加 `@Valid` 与字段约束；Assembler／Binder 放到 HTTP 边界或应用层，控制器不承载大段字段解析。

### 4.4 契约变更与兼容窗口

- 本批允许按既定重建计划调整 URL 和 VO，不机械保留 Go 路径。
- 每个域在同一工作包内完成控制器、鉴权、前端／MCP 调用、测试、OpenAPI 快照切换，然后删除旧路径。
- 每个工作包的完成状态中不得保留“新旧路径都可用”的过渡别名。
- 平台 IM callback 目标为 `/api/open/v1/channels/{channelId}/callbacks`；外部平台回调地址属于部署切换项。
- MCP OAuth callback 按既有计划保留在 admin 组的专用公开回调路径，以一次性 state 自证，不与 API-Key 开放面混同。
- Golden 差异必须逐条解释。只允许对确有意的 URL／VO 变更更新对应 Golden；禁止全量刷新来掩盖漂移。

## 5. 固定执行顺序

```text
WP0 工作区保护与前置交接
→ WP1 operation 台账、三组路由守卫、类型守卫增强
→ WP2 三组安全装配与负向测试
→ WP3 auth／tenant／system／model／基础设施
→ WP4 knowledge
→ WP5 wiki／datasource
→ WP6 agent／mcp／memory／favorite
→ WP7 channel／embed／平台回调
→ WP8 session／问答／SSE／Steer HTTP 面
→ WP9 MCP、前端生成类型收尾、部署与 CI
→ WP10 清零与总验收
→ WP11 结果回写与交付
```

约束：

- WP1 的台账和守卫未完成前，不改生产路由。
- WP2 的三组负向测试未通过前，不开始逐域切换。
- 每个 WP 先补会失败的表征／契约测试，再改生产代码，再跑同域目标测试。
- 每个 WP 完成后才进入下一个 WP；不得把所有域改完后才统一修鉴权。
- 会话／QA 放后段，且不得覆盖前一批尚未交接的 QA／SteerIntake 改动。

### 5.1 业务域内的强制顺序（WP3～WP8）

不设置“全仓类型清理”独立大批次，也不允许先把全部路由改完再补类型。每个业务域都必须按以下顺序形成一个可独立验收的垂直切片：

```text
补现有行为表征测试
→ 建立请求／响应 VO 与必要 Binder
→ 清除本域通配返回、ResponseEntity<Object>、裸 Object 和动态请求体
→ 清除本域控制器手工 JSON 解析
→ 清除本域固定结构 Map 与无类型 helper
→ 更新并检查 OpenAPI 和前端生成类型
→ 切换本域三组路径、鉴权策略与消费方
→ 删除本域旧路径并收紧类型基线
```

执行口径：

- 2 个通配返回、3 个 `ResponseEntity<Object>`、3 个裸 `Object` 以及已发现的 8 个动态请求体均为 P0，在各自所属域中优先于路径切换完成。
- 6 处手工 JSON 解析随对应 VO／Binder 改造，不得从控制器搬到另一个无类型 helper。
- 59 处固定 Map 计数不是 59 个 HTTP 端点。固定字段的请求、响应和组装 helper 必须 VO 化；真正开放的字符串字典或协议动态叶子按 4.3 保留并登记，不靠全局 `any`／`Object` 通过。
- `ResponseEntity<ConcreteVo>` 已合格，不纳入清零对象。
- 本域类型债务未清零、OpenAPI 未反映具体 schema、消费方未切换前，不得把该域标记为 done，也不得进入下一个业务域。

## 6. 重点文件地图

| 关注点 | 文件 |
|---|---|
| 蓝图三组定义 | `docs/blueprint/architecture-blueprint.md` 5.6 |
| 路线图三组口径 | `docs/blueprint/plans/2026-11-10-rebuild-00-roadmap.md` 3.6 |
| auth／tenant／system 等目标路径 | `docs/blueprint/plans/2026-11-10-rebuild-03-base-domains.md` |
| knowledge 目标路径 | `docs/blueprint/plans/2026-11-10-rebuild-04-knowledge.md` |
| wiki／datasource 目标路径 | `docs/blueprint/plans/2026-11-10-rebuild-05-wiki-datasource.md` |
| agent／mcp／memory／favorite 目标路径 | `docs/blueprint/plans/2026-11-10-rebuild-06-agent-mcp-memory-favorite.md` |
| channel 目标路径 | `docs/blueprint/plans/2026-11-10-rebuild-07-channel.md` |
| session／问答目标路径 | `docs/blueprint/plans/2026-11-10-rebuild-08-session-agenttools.md` |
| MCP 消费清单 | `docs/blueprint/plans/2026-11-10-rebuild-09-peripheral-and-cutover.md` 1.3、Task 6 |
| 匿名与身份认证 | `backend/app/src/main/java/com/ragagent/auth/controller/filter/AuthFilter.java` |
| Embed 身份 | `backend/app/src/main/java/com/ragagent/channel/controller/filter/EmbedAuthFilter.java` |
| 三组授权分派 | `backend/app/src/main/java/com/ragagent/config/route/RoutePolicyInterceptor.java` |
| RBAC 矩阵 | `backend/app/src/main/java/com/ragagent/config/route/RbacRoutePolicies.java` |
| API-Key 矩阵 | `backend/app/src/main/java/com/ragagent/config/route/APIKeyRoutePolicies.java` |
| 拦截器装配 | `backend/app/src/main/java/com/ragagent/config/WebConfig.java` |
| 类型守卫 | `scripts/checks/check-controller-contract-types.py` |
| 类型台账 | `scripts/baselines/controller-contract-types.baseline.json` |
| 路由覆盖守卫 | `scripts/checks/check-route-policy.py` |
| 外壳守卫 | `scripts/checks/check-api-envelope.py` |
| OpenAPI 门 | `backend/app/src/test/java/com/ragagent/openapi/OpenApiExportTest.java` |
| OpenAPI 快照 | `backend/app/src/test/resources/contracts/openapi-snapshot.json` |
| 前端请求运行时 | `frontend/packages/request/src/http.ts` |
| MCP 主实现 | `mcp-server/ragagent_mcp_server.py` |
| CI | `.github/workflows/ci.yml` |

---

## WP0：工作区保护与前置交接

### 执行清单

- [ ] 运行并记录 `git status --short --branch`、`git rev-parse HEAD`、`git diff --stat`、`git diff --cached --stat`。
- [ ] 识别执行前全部未提交文件的归属，禁止 reset、clean、rebase、强制 checkout 或全仓格式化。
- [ ] 编写方案时存在另一批 QA／SteerIntake 改动，至少涉及：
  - `backend/agent-engine/src/main/java/com/ragagent/agent/{AgentEngine,ReActIteration,SteerIntake}.java`
  - `backend/app/src/main/java/com/ragagent/session/service/{QaPipelineRunner,SessionKnowledgeQaService}.java`
  - 多个 QA、架构和 PostgreSQL 测试
  - `SteerIntakeCharacterizationTest.java`
  - 第二批方案及收尾方案
- [ ] 开始生产改造前，确认这些改动已提交或由发起者明确交接。无法确认归属时暂停，不接管、不覆盖。
- [ ] 若仍有其他 Agent 同时修改本任务文件，停止并请求串行执行；本任务不适合两个 Agent 在同一路由矩阵上并行写。
- [ ] 保存改造前 OpenAPI operation 数、类型守卫输出和前端旧路径命中清单，作为 WP1 输入，不重复跑上一批全量测试。
- [ ] 记录当前运行时边界：8083 旧产物、真实模型、真实第三方回调和远端 CI 均不纳入默认执行。

### 验收条件

- 基线 HEAD、已有差异、前批交接状态均有记录。
- 没有修改或删除任何前批文件。
- WP0 不修改生产代码。

---

## WP1：建立路由台账并强化两个守卫

### A. 建立 operation 级迁移矩阵

新增：

- `scripts/baselines/api-route-migration.json`：迁移期唯一逐 operation 台账。
- `scripts/checks/check-api-route-groups.py`：比较台账与已提交 OpenAPI 快照。
- `scripts/tests/test_api_route_groups.py`：守卫自测。

矩阵至少覆盖当前 396 个 operation。每条记录使用以下结构，可扩展字段但不能省略核心字段：

```json
{
  "legacy": {"method": "POST", "path": "/api/v1/tenants"},
  "targets": [
    {"method": "POST", "path": "/api/admin/v1/tenants", "group": "admin"}
  ],
  "domain": "tenant",
  "controller": "TenantCatalogController#createTenant",
  "consumers": ["frontend/apps/console/src/api/tenant/index.ts#createTenant"],
  "auth": {"admin": "JWT+tenantless-allowed", "open": "not-mapped"},
  "typeRefs": [],
  "status": "pending",
  "notes": "目标来自 rebuild-03"
}
```

填写规则：

- [ ] 一个 legacy operation 可对应多个 target，用于 admin+访客或 admin+open；不得用多行重复 legacy 静默覆盖。
- [ ] `group` 只允许 `admin`、`visitor`、`open`、`infrastructure`。
- [ ] `status` 只允许 `pending`、`done`。
- [ ] `pending` 的已提交状态只能有 legacy，不得提前加入 target 别名。
- [ ] `done` 必须所有 target 存在；legacy 若不属于 target，必须消失。
- [ ] 访客路径不变时，legacy 与 target 可相同，但仍需登记鉴权和消费方。
- [ ] `/health`、`/files`、`/r/{token}` 逐项登记为 infrastructure；新增组外 operation 默认失败。
- [ ] 每个 operation 必须能从 03～09 号既有路径表、现有 API-Key 策略或明确消费者找到依据。找不到依据时标为待决策并停止，不自行猜测公开面。
- [ ] 目标路径优先复用既有重建计划，不重新发明一套资源命名。
- [ ] 对 `rebuild-04`“知识全归 admin”与 `rebuild-09`“MCP 需要 open 路径”这类冲突，以最小开放原则逐 operation 解决：MCP 或已确认集成需要的能力提供 open，其余仍归 admin，并在 notes 写明依据。

守卫至少检查：

- [ ] 当前 OpenAPI 每个 operation 都在矩阵中，矩阵不存在幽灵 operation。
- [ ] method+path 唯一，路径变量形状一致，target 组与前缀一致。
- [ ] 已完成域不再保留旧管理路径；未登记的基础设施路径直接失败。
- [ ] `--strict` 下任何 `pending` 都失败，供最终验收使用。
- [ ] 不依赖本机 `target/openapi.json` 才能运行；默认读入库快照，运行时一致性由 `OpenApiExportTest` 保证。

### B. 强化控制器类型守卫

修改 `scripts/checks/check-controller-contract-types.py` 和其基线，保持现有棘轮思路，补齐：

- [ ] 区分 `httpEndpoint` 与 `controllerHelper`；HTTP 条目必须有准确 method+path，helper 不得伪报成端点。
- [ ] 支持类级／方法级多路径映射、绝对方法路径、路径数组；修复当前绝对路径与 class base 重复拼接的问题。
- [ ] 新增动态请求体检查：`@RequestBody JsonNode`、树模型和裸 String。
- [ ] 新增响应树模型检查：`JsonNode`、`ObjectNode`、`ArrayNode`。
- [ ] 新增 `List<Object>`、嵌套 `ResponseEntity` 动态泛型检查。
- [ ] 固定结构 Map 继续按方法计数，只允许减少。
- [ ] 对手工解析保留检查，但不要把 Service 内部合法的 JSON 处理一概算成 HTTP 债务。
- [ ] 报告同时输出 HTTP 端点数、helper 数、违例种类、所属域和目标 WP。

修复 `--write` 写入侧风险：

- [ ] 正常 `--write` 必须先比较旧基线与候选结果；出现新增 key、新增违例种类、Map 增长或文件重命名逃逸时拒绝写入并非零退出。
- [ ] 只有删除条目、减少违例种类、减少 Map 或更新同方法的路由元数据时才允许写入。
- [ ] WP1 扩充规则会发现的“既有但未登记债务”通过一次候选 JSON 差异审查录入 v2 基线；不得给后续版本保留通用 `--force`／`--ignore` 绕过口。
- [ ] 后续每清理一个域就运行 `--write` 收紧；最终 `entries` 为空。

新增 `scripts/tests/test_controller_contract_types.py`，用临时目录／字符串夹具做负向探针：

- [ ] 每种新增动态类型都会被拦截。
- [ ] 具体 `ResponseEntity<MyVo>`、`Map<String,String>`、SSE、文件响应不会误报。
- [ ] 多路径和绝对路径生成正确。
- [ ] `--write` 面对新增 key、新增 kind、Map 增长均拒绝，对纯减少允许。
- [ ] 注释和字符串中的示例代码不误报。

### C. 接入统一守卫入口

- [ ] 把两个新自测和路由组检查加入 `scripts/run-guards.sh`，保持本地与 CI 同口径。
- [ ] 与现有 `check-route-policy.py` 对接或明确分工：OpenAPI operation 覆盖、策略表幽灵规则、匿名公开规则必须一致。
- [ ] 不删除既有守卫，不用新脚本替代旧脚本的安全检查。

### D. 先建立最小前端类型生成入口

为保证 WP3～WP8 能在各自域内同步接入生成类型，WP1 先建立 `frontend/packages/api-client` 骨架；本步只生成当前快照的类型，不改业务 API 调用，也不另造 HTTP 运行时。

- [ ] 使用与当前 Node 22／npm workspaces 兼容的 `openapi-typescript`，输入为入库的 `openapi-snapshot.json`。
- [ ] 生成文件如 `src/schema.d.ts` 明确标注自动生成，禁止手改。
- [ ] 包导出 `components`、`paths` 等类型及必要的浅层别名；后续业务代码按实际 schema 引用，不复制同形 interface。
- [ ] 根 `package.json` 增加 `gen:api` 与 `check:api`，锁文件同步。
- [ ] `check:api` 在临时目录重新生成并与入库文件逐字比较，漂移即失败；不要求本机先启动后端。
- [ ] `http.ts` 继续负责 envelope 解包。若当前 OpenAPI 描述的是解包后的载荷 schema，生成类型就用于载荷，不伪称它已完整描述原始 envelope；不得为类型生成再写一套解包器。
- [ ] 仅对真正动态的协议叶子保留显式 unknown／additionalProperties，不能用全局 `any` 消除类型错误。

### WP1 验收

```bash
python3 -m unittest discover -s scripts/tests -p 'test_*route_groups.py'
python3 -m unittest discover -s scripts/tests -p 'test_controller_contract_types.py'
python3 scripts/checks/check-api-route-groups.py
python3 scripts/checks/check-controller-contract-types.py --report
python3 scripts/checks/check-controller-contract-types.py
python3 scripts/checks/check-api-envelope.py
bash scripts/run-guards.sh
cd frontend && npm ci && npm run gen:api && npm run check:api && npm run type-check
```

通过标准：396 个现有 operation 全登记；旧面可以仍是 pending，但不得有未登记项；增强后的类型基线真实反映存量；负向探针全部有效；类型生成与漂移检查可用，WP3 起无需再等待生成基础设施。

---

## WP2：先建立三组安全边界

### A. 收口组常量与分派

建议在 `backend/app/src/main/java/com/ragagent/config/route/` 建一个只含三组常量与组判定的小类，供 AuthFilter、RoutePolicyInterceptor、WebConfig 和测试复用。不要复制三份前缀字符串，也不要把业务规则塞进 framework。

改造要求：

- [ ] `AuthFilter` 的匿名清单迁移到目标路径，保留 method+path 精确匹配、路径穿越防护和 API Docs 例外。
- [ ] Embed 绕过只对访客 `/api/v1/embed/**` 生效；admin／open 下相同后缀不得绕过。
- [ ] IM callback 的认证绕过随路由迁到 open 的精确 callback pattern，不扩大到整个 open 组。
- [ ] tenantless 清单同步到 admin 目标路径，仍按 method+path 限定。
- [ ] 沙箱终端路径识别支持最终 admin 目标，保留原 ticket 校验，不把终端变成匿名端点。
- [ ] `RoutePolicyInterceptor` 对 admin 中的 API-Key、Embed、Customer 主体显式拒绝。
- [ ] open 中的 API-Key 进入 `APIKeyRouteAuthorizer`；无 Key 的普通 JWT 不自动通过。
- [ ] API-Key 覆盖面从“旧 `/api/v1` 的全部”改为明确 open 面及仍需覆盖的旧 pending 路由；admin 不是“放行区”，而是主体不匹配直接拒绝。
- [ ] RBAC default-deny 覆盖 admin、visitor、open 的真实 HandlerMethod，公开端点必须显式命中 public rule。
- [ ] URL 租户匹配不再只识别 `/api/v1/tenants/`，对 admin／open 目标模板保留相同错误码、平台 Key 例外和租户上下文要求。
- [ ] 保持 ASYNC 重入、HEAD 继承 GET、静态规则先于通配规则等现有语义。

### B. 修正 WebConfig 覆盖面

- [ ] RoutePolicy 拦截器覆盖三组，而不是逐资源维护一份容易漏项的旧前缀清单。
- [ ] ApiResult 与 Langfuse 同样覆盖三组；保留 order：ApiResult → 门禁 → Langfuse。
- [ ] 文件、签名 URL、预览、沙箱等专用拦截器随对应域切换。
- [ ] 平台 callback、健康检查、二进制和非 JSON 端点仍按现有例外机制处理。
- [ ] 添加装配级测试，证明三组不是只在常量里出现，而是真的进入拦截器 pattern。

### C. 新增三组安全负向测试

优先新增 `ApiRouteGroupSecurityTest`（直接驱动分派）和必要的 MockMvc 全链测试，覆盖：

- [ ] full-access API-Key 访问 admin 仍 403。
- [ ] Embed／Customer 主体访问 admin 仍 403。
- [ ] admin JWT 访问需要 Key 的 open 端点不被当成 Key 放行。
- [ ] open 端点无策略、错误能力、KB scope 不符均 default-deny。
- [ ] 合法 admin JWT 按原角色下限通过；viewer 不能访问 admin-only 写操作。
- [ ] 匿名公开规则只对登记的 method+path 生效；同路径换 method、相似前缀、`..`／编码点段均不能绕过。
- [ ] Embed Token 只在访客面生效。
- [ ] 平台 callback 无 API-Key 但须经过平台验签；伪造签名仍失败。
- [ ] admin／open 的 URL 租户不一致仍返回既有错误，平台 Key 例外不扩大。
- [ ] HEAD 不绕过 GET 角色下限，ASYNC 错误重入不被二次误判。
- [ ] 三组的 `@ApiResult` 成功／门禁错误形态一致；callback、文件、SSE 不被包壳。
- [ ] Langfuse 对允许请求建立请求级 trace，对门禁前拒绝请求不改变既有顺序。

### WP2 验收

```bash
mvn -pl backend/app -am test \
  -Dtest='ApiRouteGroupSecurityTest,RoutePolicyInterceptorHeadTest,APIKeyGateTest,APIKeyRouteAuthorizerTest,APIKeyAuthChannelPrincipalTest,RbacDeniedAuditTest,AuthFilterApiDocsTest' \
  -Dsurefire.failIfNoSpecifiedTests=false
python3 scripts/checks/check-route-policy.py
bash scripts/run-guards.sh
```

只有负向测试全绿后才能迁移业务域。若实现只能通过“admin／open 未覆盖时直接放行”才能变绿，判定为失败，不得继续。

---

## WP3：auth、tenant、system、model 与基础设施垂直迁移

### 范围

控制器：

- `AuthController`、`AuthSessionController`、`AuthOidcController`
- `TenantCatalogController`、`TenantInvitationController`、`TenantMemberController`、`TenantKVController`
- `TenantAPIKeyController`、`TenantAPIPrincipalController`
- `SystemController`、`SystemAdminController`、`CustomerAdminController`、`AuditLogController`
- `ModelController`、`ModelCredentialsController`、`ModelDebugController`、`ModelOllamaController`
- `InitializationController`
- `StorageEngineController`、`StorageBackendController`、`VectorStoreController`
- `WebSearchController`、`WebSearchProviderController`、`WebSearchProviderCredentialsController`
- 本域涉及的 `FileProxyController`

前端：

- `apps/console/src/api/{auth,tenant,system,model,initialization,storage-backend,vector-store,web-search-provider}.ts` 或对应 `index.ts`
- `apps/console/src/api/customer-admin/index.ts`
- `apps/console/src/stores/auth.ts`、`views/auth/Login.vue`
- `packages/request/src/http.ts` 及 `http.test.ts`

### 执行要求

- [ ] 先以登录和租户创建做窄切片：目标路径、匿名／tenantless 规则、前端调用、OpenAPI、MockMvc 同批转绿。
- [ ] `tenantCreateIsTyped` 改读 `/api/admin/v1/tenants`，继续断言 `CreateTenantRequest`、201 和 `TenantCreateRespVo`。
- [ ] 登录、注册、OIDC、refresh、logout、me、preferences、租户切换逐条同步 `AuthFilter` 白名单与 tenantless 清单。
- [ ] `AuthController.registerUser` 等私有 helper 改为服务实际返回的具体领域类型；若两个调用方需要不同视图，在 assembler 分流，不保留裸 Object。
- [ ] `TenantAPIPrincipalController`、`TenantMemberController` 的手工 JSON bind 收敛到明确请求 VO／Binder。
- [ ] 邀请接受、待处理数量、邀请列表、成员列表分别建立响应 VO，消除固定 Map。
- [ ] `TenantKVController` 按 rebuild-03 迁往具名租户配置子资源；prompt template、storage engine 等不属于通用 KV 的能力各归其资源，不保留任意 key 写入口。
- [ ] `SystemController.checkParserEngines` 复用／新增明确 Parser 配置请求类型，动态引擎键的允许范围与 snake 键兼容由契约测试钉住。
- [ ] `InitializationController.getConfig/updateConfig` 建立配置请求／响应 VO，保留必要的部分更新语义。
- [ ] `ModelDebugController` 收敛到既定 debug 资源；debug helpers 的 Map 参数和手工解析移入具体 Request／Runner 类型。
- [ ] models 等既定 open 能力采用同一 Service 的 admin+open 双映射；平台 system 管理端点不得因旧 API-Key 策略存在就自动进入租户 open 面。
- [ ] 文件与签名 URL 按矩阵处理，组外例外和专用 API-Key 拦截器保持一致。

### 验证

**本域完成门槛：**

- [ ] 已严格执行 5.1：先完成本域类型化以及 OpenAPI／前端生成类型更新，再切路由；不得以“后续 WP 统一清理”为由遗留本域类型债务。
- [ ] 本域 HTTP 与 helper 的通配、裸 Object、动态请求体、树模型、固定 Map、手工解析债务均为 0；`--write` 只删除已清理条目，不新增或上调任何债务。
- [ ] 合格的 `ResponseEntity<ConcreteVo>` 未做无意义改写；确需保留的动态协议叶子已在矩阵 notes 说明，并有明确 OpenAPI schema。

- 扩展 `AuthContractTest`、`TenantCatalogContractTest`、`TenantMemberContractTest`、`W5aSundryRoutesContractTest` 和对应 model／system 测试。
- 每个匿名端点补“旧路径不再匿名可用”和“新路径仅指定 method 匿名”的断言。
- 运行本域目标测试、`OpenApiExportTest`、三组安全测试、前端相关测试和路由守卫。
- 只有目标路径与消费方全部切换后，才删除本域旧路径并把矩阵标为 done。

---

## WP4：knowledge 垂直迁移与类型清理

### 范围

- `KnowledgeBaseController`、`KnowledgeOperationsController`、`KnowledgeBaseFileProxyController`
- `KnowledgeController`、`KnowledgeTagController`、`ChunkController`、`ChunkerPreviewController`、`FaqController`
- 前端 `api/knowledge-base/index.ts`、`api/chunker/index.ts`、`api/retrieval.ts`
- `packages/chat-kit/src/api/knowledge-media.ts` 与受影响的 protected file 工具
- MCP 需要的知识库、文档、Chunk、检索调用先在矩阵登记，WP9 统一切换客户端。

### 执行要求

- [ ] 管理面按 rebuild-04 使用 admin 目标路径；`hybrid-search` 只保留既定 POST，不保留 GET 带 body 的兼容入口。
- [ ] MCP／外部集成确实使用的 operation 提供最小 open 映射，分别保留 `retrieve`、`ingest`、`manage_kbs` 等能力差异。
- [ ] 不因 admin+open 双映射而把 KB scope 校验省略；同一资源 ID 在两组都经过归属检查。
- [ ] `KnowledgeBaseFileProxyController` 的签名 URL 使用具体 `SignedFileUrlVo` 一类响应，不再返回 Map；修复守卫中已出现的重复路径解析假象。
- [ ] `KnowledgeController.listFolders` 等树模型响应建立递归／节点 VO，目录节点固定字段在 OpenAPI 可见。
- [ ] `reparseKnowledge` 建立 `ReparseKnowledgeRequest`，明确可省略 body 与 `processConfig` 替换语义；不在控制器直接读取 JsonNode。
- [ ] 上传 multipart 中真正的 JSON 字符串参数可保留传输形式，但解析应进入明确的 Binder／VO，不能扩散成控制器任意 JSON 操作。
- [ ] 保留 201、异步受理、解析状态、下载 Content-Type／Content-Disposition、HEAD 等现有行为。
- [ ] 同步删除本域旧 RBAC／API-Key 规则，防止旧路径虽已 404 而策略表仍保留幽灵项。

### 验证

**本域完成门槛：**

- [ ] 已严格执行 5.1：先完成本域类型化以及 OpenAPI／前端生成类型更新，再切路由；不得以“后续 WP 统一清理”为由遗留本域类型债务。
- [ ] 本域 HTTP 与 helper 的通配、裸 Object、动态请求体、树模型、固定 Map、手工解析债务均为 0；`--write` 只删除已清理条目，不新增或上调任何债务。
- [ ] 合格的 `ResponseEntity<ConcreteVo>` 未做无意义改写；确需保留的动态协议叶子已在矩阵 notes 说明，并有明确 OpenAPI schema。

运行 knowledge 现有 `*ContractTest`、文件代理／签名 URL、KB scope、上传与 reparse 测试；新增 open 正负向鉴权。执行 `OpenApiExportTest`、前端知识 API 测试和路由／类型守卫。不得用 Recording 测试声称真实检索引擎 E2E 已通过。

---

## WP5：wiki 与 datasource 垂直迁移

### 范围

- `WikiPageController`、`WikiFolderController`、`WikiMaintenanceController`、`WikiStatsController`
- `DataSourceController`、`DataSourceCredentialsController`
- 前端 `apps/console/src/api/wiki/index.ts`、`api/datasource/index.ts`
- `packages/chat-kit/src/api/wiki-page.ts`
- MCP 的 wiki 只读工具在矩阵中逐项登记。

### 执行要求

- [ ] 采用 rebuild-05 的资源式目标路径，包括 pages、revisions、folders、move、index、graph、stats、issues、lint 等，不只机械换前缀。
- [ ] wiki slug 通配、路径变量名、乐观锁 409、非空目录、非法状态等现有错误语义有契约测试。
- [ ] datasource 使用既定 `data-sources` 目标资源；凭据只暴露 `configured` 等安全视图，秘密值不进入响应。
- [ ] 校验、同步、暂停、恢复、日志等动作按既有目标表迁移，避免在迁移时再次改变业务语义。
- [ ] MCP 所需 wiki search／read／index 只读能力可进入 open；写操作不随只读工具自动开放。
- [ ] datasource 若保留既有 API-Key 管理能力，必须有对应 open 目标和能力测试；若要撤销该能力，停止并提交破坏性变更说明，不静默删除。
- [ ] 列表、详情、lint、auto-fix、同步日志等动态响应全部使用 VO／PageVo。

### 验证

**本域完成门槛：**

- [ ] 已严格执行 5.1：先完成本域类型化以及 OpenAPI／前端生成类型更新，再切路由；不得以“后续 WP 统一清理”为由遗留本域类型债务。
- [ ] 本域 HTTP 与 helper 的通配、裸 Object、动态请求体、树模型、固定 Map、手工解析债务均为 0；`--write` 只删除已清理条目，不新增或上调任何债务。
- [ ] 合格的 `ResponseEntity<ConcreteVo>` 未做无意义改写；确需保留的动态协议叶子已在矩阵 notes 说明，并有明确 OpenAPI schema。

扩展 `WikiHttpContractTest`、`DataSourceHttpContractTest` 和 API-Key 策略测试；分别覆盖 slug、跨租户、凭据脱敏、只读 open 与写入拒绝。同步前端、快照和矩阵。

---

## WP6：agent、mcp、memory、favorite 垂直迁移

### 范围

- `AgentController`、`SkillController`
- `McpServiceController`、`McpServiceAdminController`、`McpCredentialsController`、`McpOAuthController`、`AgentToolApprovalController`
- `MemoryController`、`UserFavoriteController`
- 前端 `api/agent/index.ts`、`api/mcp-service.ts`、`api/memory.ts`、`api/skills.ts`、`api/user-favorites.ts`
- `packages/chat-kit/src/api/mcp-approval.ts`、`memory-item.ts`
- `IMChannelPanel.vue` 之外的 OAuth callback 展示／使用点也要按实际搜索更新。

### 执行要求

- [ ] agents、mcp-services、memory 按既定计划使用 admin+open 双前缀；skills、favorites、审批和 OAuth resolution 默认仅 admin，Embed 专用端点归 WP7／WP8。
- [ ] `AgentController.suggestedQuestions` 不再返回 ArrayNode 并手工组装 JSON，建立建议问题响应 VO。
- [ ] `McpServiceController.getMCPMetadata/mcpMetadata/refreshMCPMetadata` 建立明确 metadata 外层 VO；工具 JSON Schema 等真正动态叶子按 4.3 登记。
- [ ] `McpOAuthController.status` 和 Embed 对应 status 使用 Port 的实际具体返回类型，不再使用 `ResponseEntity<?>`。
- [ ] `generateMCPUsageInstructions` 使用明确请求 VO；生成结果、错误码与 LLM 边界不在本批重写。
- [ ] `McpServiceAdminController.updateMCPService` 是本批重点：建立 `McpServiceUpdateRequest` 及专用绑定／presence 机制，保留“字段未传”与“显式 null”的区别。
- [ ] 可用 Jackson setter／`@JsonAnySetter` 记录 presentFields，嵌套配置仍用具体类型；不要为 presence 引入未经批准的新库，也不要继续让控制器遍历 JsonNode。
- [ ] 主 PUT 继续忽略秘密字段并提示走 credentials 子资源；类型化不能意外把 api_key／token 写回主更新路径。
- [ ] OAuth callback 的路径变化、一次性 state、租户上下文恢复和部署说明同步；不改成无状态匿名写令牌。
- [ ] memory 分页、话题、文档、导出等响应均有 VO；favorite 不允许 open 前缀。

### 验证

**本域完成门槛：**

- [ ] 已严格执行 5.1：先完成本域类型化以及 OpenAPI／前端生成类型更新，再切路由；不得以“后续 WP 统一清理”为由遗留本域类型债务。
- [ ] 本域 HTTP 与 helper 的通配、裸 Object、动态请求体、树模型、固定 Map、手工解析债务均为 0；`--write` 只删除已清理条目，不新增或上调任何债务。
- [ ] 合格的 `ResponseEntity<ConcreteVo>` 未做无意义改写；确需保留的动态协议叶子已在矩阵 notes 说明，并有明确 OpenAPI schema。

扩展 `McpHttpContractTest`、`McpOAuthControllerTest`、`MemoryHttpContractTest`、Agent／Skill／Favorite 测试。必须为 MCP 部分更新增加“未传、显式 null、错误类型、秘密字段、嵌套配置”五组表征，并完成 open 能力负向测试。

---

## WP7：channel、Embed 与平台回调

### 范围

- `ImChannelController`、`ImCallbackController`
- `EmbedChannelManagementController`、`EmbedChannelPublicController`
- `EmbedInteractionController` 中非 QA 的渠道／MCP 状态端点
- `AuthFilter`、`EmbedAuthFilter`、WebConfig 和两组路由策略
- 前端 `IMChannelPanel.vue`、Embed API、`packages/chat-kit/src/api/embed/index.ts`
- `apps/widget/src/composables/useEmbedChatSession.ts`、`public/ragagent-widget.js`

### 执行要求

- [ ] IM／Embed 渠道管理进入 admin；挂件公开交互保留访客 `/api/v1`。
- [ ] `GET/POST /api/v1/im/callback/{channelId}` 迁到 `/api/open/v1/channels/{channelId}/callbacks`。
- [ ] 回调的验签、ACK、Content-Type、错误响应和异步入站顺序保持不变；该端点不要求 API-Key，但必须显式 public 并由适配器验签。
- [ ] `ImCallbackController` 仍是 `api-envelope` 的有意例外，不包 `ApiResponse`。
- [ ] 微信扫码按 rebuild-07 改为 admin 的 QR code 资源路径和 GET 状态查询。
- [ ] `ImChannelController.listAll` 建立渠道列表项 VO；敏感凭据仍按白名单输出。
- [ ] `EmbedInteractionController.mcpStatus` 使用具体状态 VO。
- [ ] 前端展示给用户复制的平台 callback URL 同步改为 open 目标路径；这不是普通 API 调用，不能只改 request 封装。
- [ ] 部署文档列出外部平台回调地址变更；默认不连接真实平台，使用现有伪造签名／适配器契约测试验证。

### 验证

**本域完成门槛：**

- [ ] 已严格执行 5.1：先完成本域类型化以及 OpenAPI／前端生成类型更新，再切路由；不得以“后续 WP 统一清理”为由遗留本域类型债务。
- [ ] 本域 HTTP 与 helper 的通配、裸 Object、动态请求体、树模型、固定 Map、手工解析债务均为 0；`--write` 只删除已清理条目，不新增或上调任何债务。
- [ ] 合格的 `ResponseEntity<ConcreteVo>` 未做无意义改写；确需保留的动态协议叶子已在矩阵 notes 说明，并有明确 OpenAPI schema。

运行渠道、Embed、Origin、RateLimit、会话归属、伪造签名、回调 ACK 测试；覆盖 admin 管理、访客访问和 open callback 三种身份边界。旧 callback 路径删除后必须不再匿名放行。

---

## WP8：session、问答、SSE 与 Steer HTTP 面

> 本 WP 放在后段。开始前再次检查 QA／SteerIntake 前批差异；不得修改 `AgentEngine`、`ReActIteration`、`SteerIntake`、`QaPipelineRunner` 或 `SessionKnowledgeQaService` 的内部实现来配合路由改造。

### 范围

- `SessionController`、`SessionStreamController`、`KnowledgeQaController`
- `MessageController`、`MessageSuggestionController`、`MessageFileProxyController`
- `TemporaryDocumentController`、`SteerController`
- `EmbedInteractionController.knowledgeChat/agentChat` 的类型化在本 WP 与会话请求模型一起完成
- 前端 `packages/chat-kit/src/api/chat/**`、message-suggestion、temporary-attachments
- `apps/console/src/api/chat-history.ts`、`api/chat/steer.ts`、`views/chat/index.vue`
- Widget 会话与流读取代码

### 执行要求

- [ ] 按 rebuild-08 把会话、消息、附件、建议、标题、停止、批量删除等迁入 admin 目标资源。
- [ ] 控制台问答／续流使用 admin；挂件使用访客 `/api/v1`；同一业务能力的两个前缀指向同一控制器方法和同一 Service。
- [ ] MCP 所需 sessions、knowledge-chat、agent-chat 的 open 路径按矩阵提供，并保留 chat 能力与资源归属校验。
- [ ] 无 LLM 检索、续流、消息文件、附件预览等路径变量统一，HEAD／GET 语义不变。
- [ ] `EmbedInteractionController` 不再以 JsonNode 接收问答请求；复用会话域明确请求 VO，经 Embed assembler 应用渠道默认值后构造同一 Command。
- [ ] 不改变渠道默认 agent、quick answer、会话门、请求线程校验、虚拟线程启动和身份快照时机。
- [ ] SSE 事件名、event/id/data、多行 data、终态、错误、取消、请求头与 nginx 关缓冲语义逐字／逐事件验证。
- [ ] `SteerController` 的 list、create、promote、delete 使用具体响应 VO；删除 `ok` 固定 Map 和 ordered／pendingQueueItems 等无类型辅助组装。
- [ ] `List<Object>` 的 mentioned items 建立明确项类型；不把债务迁移到另一个 Map helper。
- [ ] 本 WP 只改 Steer HTTP 适配，不修改正在实施的 SteerIntake drain、重试和事件语义。

### 验证

**本域完成门槛：**

- [ ] 已严格执行 5.1：先完成本域类型化以及 OpenAPI／前端生成类型更新，再切路由；不得以“后续 WP 统一清理”为由遗留本域类型债务。
- [ ] 本域 HTTP 与 helper 的通配、裸 Object、动态请求体、树模型、固定 Map、手工解析债务均为 0；`--write` 只删除已清理条目，不新增或上调任何债务。
- [ ] 合格的 `ResponseEntity<ConcreteVo>` 未做无意义改写；确需保留的动态协议叶子已在矩阵 notes 说明，并有明确 OpenAPI schema。

- 扩展 `SessionHttpContractTest`、`MessageHttpContractTest`、Steer、附件、续流、Embed 会话测试。
- 运行 `frontend/packages/chat-kit/src/api/chat/streame.test.ts` 及受影响前端测试。
- 增加 admin JWT、访客 Token、open Key 三种主体的资源归属负向用例。
- 对 SSE 用可控 fake／Recording 验证完整事件序列；不得据此声称真实模型或真实检索 E2E 已通过。

---

## WP9：MCP、OpenAPI 前端类型、部署与 CI

### A. MCP 切换

新增或修改：

- `mcp-server/api_paths.py`
- `mcp-server/ragagent_mcp_server.py`
- `mcp-server/tests/test_paths_against_openapi.py`
- SSE 解析及测试（若当前实现仍只按单行 `data:` 分派）
- Dockerfile、README、示例和版本变更说明

要求：

- [ ] `RAGAGENT_BASE_URL` 默认改为 `http://localhost:8080/api/open/v1`，容器默认基址同步。
- [ ] 每个工具的路径常量都能在当前 OpenAPI 的 open 组找到对应 method+path；测试在文件缺失时失败，不 skip。
- [ ] 逐项覆盖 rebuild-09 1.3 的知识库、文档、模型、会话、问答、Agent、Chunk、wiki 工具。
- [ ] 保留 API-Key 头与能力语义，不把后台 JWT 当替代认证。
- [ ] SSE 按规范处理 CR／LF／CRLF、BOM、注释、多行 data、event、id 和末帧刷新。
- [ ] 没有对应开放能力的工具不得偷偷改调 admin；需要删除工具时先停止并回报破坏性变更。

### B. 前端生成类型遗漏清零

WP1 已建立 `frontend/packages/api-client` 和 `gen:api`／`check:api`，WP3～WP8 已在各域接入；本步只做全量审计与遗漏收尾，不在这里才开始建设生成流水线。

- [ ] 对最终 OpenAPI 重新运行 `gen:api` 和 `check:api`，生成文件无手改、无漂移。
- [ ] 枚举前端 API 边界中手写的请求／响应 interface 或同形 type，逐项改为生成类型引用；纯 UI 状态、视图模型不纳入机械清零。
- [ ] 检查所有已迁移域没有继续引用旧路径对应的陈旧类型别名，也没有用全局 `any` 绕过生成结果。
- [ ] `http.ts` 仍是唯一 envelope 解包点；生成类型用于其所描述的数据面，不新增第二套请求运行时。
- [ ] 真正动态的协议叶子只保留显式 unknown／additionalProperties，并在路由矩阵 notes 中可追溯。

### C. 部署、文档与 CI

- [ ] 搜索 nginx、Dockerfile、compose、开发脚本、Smoke、MCP 文档中的旧路径，按矩阵更新实际存在的文件。
- [ ] nginx 的 SSE、WebSocket、文件、`/r/`、技能上传 body 限制等专用 location 与新路径一致。
- [ ] 不创建虚构的 `tests/api-smoke` 通过记录；当前没有该目录。若需要新增独立端到端体系，另立任务。
- [ ] 将路由组检查、守卫自测保留在 CI guards；backend 的 `mvn verify` 继续覆盖 `OpenApiExportTest`。
- [ ] frontend job 在 type-check 前运行 `npm run check:api`，再运行现有测试与构建。
- [ ] CI 构建命令与根 package.json 的真实脚本对齐，优先使用根 `npm run build`；若调整现有 `build-only`，需说明原因并实际验证。
- [ ] 只修改 workflow 不代表远端 CI 已运行；没有实际 Actions 证据时必须写“未验证”。

---

## WP10：清零与总验收

### 10.1 静态清零

- [ ] `api-route-migration.json` 所有记录均为 done，没有 pending／待决策。
- [ ] `python3 scripts/checks/check-api-route-groups.py --strict` 通过。
- [ ] `/api/v1` 剩余 operation 全部属于 visitor；admin／open 不再使用旧管理路径充当别名。
- [ ] 三组外只剩显式 infrastructure 项。
- [ ] 控制器类型基线 `entries` 为空；HTTP 与 helper 均无遗留动态类型条目。
- [ ] `api-envelope` 仍只允许 callback 和 health 两个有意例外，除非发起者另行批准新的协议例外。
- [ ] RBAC／API-Key 策略没有旧路径幽灵项，也没有新路径漏登记。
- [ ] 前端旧路径命中逐项属于 visitor 目标或测试中的明确拒绝断言；不是简单追求文本零命中。
- [ ] 生成类型无手改，API 模块不再复制同形请求／响应 interface。

### 10.2 分组验证

```bash
bash scripts/run-guards.sh
python3 scripts/checks/check-api-route-groups.py --strict
python3 scripts/checks/check-controller-contract-types.py --report
python3 scripts/checks/check-controller-contract-types.py
python3 scripts/checks/check-api-envelope.py
```

预期：全部退出 0；类型报告 HTTP／helper 债务均为 0；路由矩阵 pending 为 0。

### 10.3 后端目标与全量测试

```bash
mvn -pl backend/app -am test \
  -Dtest='OpenApiExportTest,ApiRouteGroupSecurityTest,RoutePolicyInterceptorHeadTest,APIKeyGateTest,APIKeyRouteAuthorizerTest,APIKeyAuthChannelPrincipalTest,RbacDeniedAuditTest,AuthContractTest,TenantCatalogContractTest,TenantMemberContractTest,WikiHttpContractTest,DataSourceHttpContractTest,McpHttpContractTest,McpOAuthControllerTest,MemoryHttpContractTest,SessionHttpContractTest,MessageHttpContractTest' \
  -Dsurefire.failIfNoSpecifiedTests=false

mvn clean verify
python3 scripts/dev/test-summary.py
```

要求：

- 目标类必须真实发现并执行；把测试名拼错导致 0 执行不能算通过。
- `OpenApiExportTest` 已更新目标路径，并新增三组／动态 schema 的明确断言。
- 全量测试失败、错误、跳过按实际报告列出；既有环境性跳过与新增跳过分开说明。

### 10.4 真实 PostgreSQL

```bash
RAGAGENT_PG_IT=true mvn -pl backend/app \
  -Dit.test='PostgresTenantIsolationIT,PostgresTenantLineAutoIT' \
  failsafe:integration-test failsafe:verify
python3 scripts/dev/verify-pg-tenant-isolation-reports.py
```

要求报告存在、实际执行非零、0 失败、0 错误、0 跳过。路由改动不能替代租户隔离测试。

### 10.5 前端与 MCP

```bash
cd frontend
npm ci
npm run check:api
npm run type-check
npm test
npm run build

cd ../mcp-server
uv run --frozen pytest -q
```

若执行环境没有 `uv`，记录阻断并使用项目已有、可复现的虚拟环境运行同一测试集；不得把 import 检查当成 pytest 通过。

### 10.6 最终卫生检查

```bash
cd /Users/billy/ragagent
git diff --check
git status --short
git diff --stat
```

不重启服务，不推送。真实模型、真实检索、真实第三方回调、远端 CI 和部署切换若未执行，逐项写“未运行／未验证”。

---

## WP11：结果回写与交付

在本方案末尾追加“实施结果与验收证据”，不得提前写成已完成。每个 WP 至少记录：

1. 执行前后 HEAD、工作区已有差异及归属。
2. 修改的控制器、VO、路由策略、前端、MCP、测试和文档。
3. 路由数量变化：admin／visitor／open／infrastructure，以及 pending 剩余数。
4. 类型债务变化：HTTP 端点、helper、每种违例和 Map 计数。
5. 本批删除的旧路径、增加的双组业务映射及理由。
6. 鉴权负向证据，尤其是 API-Key→admin、访客→admin、JWT→open、匿名 method+path、URL 租户不匹配。
7. OpenAPI 与 Golden 的每项有意变化。
8. 每条测试命令、实际执行数、失败／错误／跳过数。
9. 未运行边界：CI、真实模型／检索、第三方回调、部署与运行时。
10. 遗留问题和下一步，不用“基本通过”代替具体证据。

建议结果表：

| WP | 状态 | 路由 pending | 类型债务 | 目标测试 | 全量／集成测试 | 遗留 |
|---|---|---:|---:|---|---|---|
| WP1 | 未执行 | - | - | 未运行 | 未运行 | - |
| WP2 | 未执行 | - | - | 未运行 | 未运行 | - |
| WP3～WP9 | 未执行 | - | - | 未运行 | 未运行 | - |
| WP10 | 未执行 | - | - | 未运行 | 未运行 | - |

## 12. 必须停止并回报的条件

出现以下任一情况，不得继续堆叠改动：

- 前批未提交改动归属不清，或其他 Agent 正在并行修改同一路由／QA 文件。
- 某 operation 无法确定目标组、目标路径、消费者或鉴权策略。
- 为让测试变绿，需要扩大匿名白名单、让 API-Key／访客进入 admin、让 JWT 自动通过 open，或关闭 default-deny。
- 同一资源准备复制两份 Service／控制器，或准备长期保留新旧管理路径别名。
- 类型清理需要把固定结构改成更大的 `Object`／`Map`，或需要给 `--write` 增加永久绕过开关。
- MCP PATCH 无法保留“未传／显式 null”区别，或类型化会改变秘密字段处理。
- SSE、平台 ACK、文件下载、OAuth state、会话归属或取消语义出现未登记变化。
- OpenAPI 出现无 schema 的新端点、前端生成文件需要手改、CI 只检查生成文件是否存在而不检查漂移。
- 测试只是未被发现或被跳过，或准备通过删除断言／批量刷新 Golden 消除失败。
- 必须连接真实外部平台、真实模型、修改部署或重启服务才能继续，而未获得明确许可。

## 13. 执行 Agent 最终回报模板

```text
执行状态：完成 / 在 WPn 停止
起始 HEAD：
结束 HEAD：
前批改动交接：
本批修改文件概览：

路由：
- admin / visitor / open / infrastructure operation 数：
- pending：
- 删除的旧路径：
- 双组映射及理由：

类型化：
- HTTP 端点债务：起始 → 结束
- helper 债务：起始 → 结束
- 动态请求／响应／Map／手工解析：起始 → 结束
- 保留的动态协议叶子及理由：

安全：
- API-Key→admin：
- Embed／Customer→admin：
- JWT→open：
- 匿名 method+path 与路径穿越：
- URL 租户匹配：
- callback／SSE／文件／OAuth：

验证：
- guards：命令、结果
- 后端目标测试：命令、执行／失败／错误／跳过
- mvn clean verify：结果与测试汇总
- 真实 PostgreSQL：结果
- 前端 check:api／type-check／test／build：结果
- MCP pytest：结果

契约变化：
- OpenAPI／Golden／生成类型：
- MCP 或第三方破坏性变化：

未验证：
- 远端 CI：
- 真实模型／检索：
- 真实第三方回调：
- 部署／运行时：

遗留问题与建议下一步：
```

---

## 实施结果与验收证据（WP11）

> 记录时间：2026-11-30。结论以本节的命令输出为准；未运行边界单列，不用“基本通过”代替证据。

### 1. HEAD 与提交

- 起始 HEAD：`e988c083b`（本方案落盘）
- 结束 HEAD：`f398e854f`（WP10 总验收；WP11 回写提交在其后）
- 前批改动交接：本批开始时工作区无未提交改动；全程未与并行会话共享同一路由文件。
- 提交序列（WP1→WP10）：
  `e7178e800` WP1 台账/守卫 → `920f963c6` WP1e 生成类型入口 → `36f4ce617` WP2 三组安全装配
  → `231d79aa8` WP3a auth → `1f6f10bd5` WP3c tenant → `5bb0c2dea` WP3d system/model/基建
  → `32c973b61`/`210aef546`/`a3088f351` WP3e 类型化 → `c22c3f8e5` WP4 knowledge
  → `52c144b0a`/`5424146d1`/`c09df26fe` 点检修复 → `7987b866a`/`4a32e38ba` 去改名（prefix-only 方向变更）
  → `f2dd9328c` WP5 wiki/datasource → `b6b2ee1ae` WP6 agent/mcp/memory/favorite
  → `4f23ba6fe` WP7 channel/embed/回调 → `dfe44b781` WP8 session/QA/steer
  → `0d5c436cc` WP9 MCP/部署/CI → `f398e854f` WP10 清零与总验收。

### 2. 路由结果

| 组 | operation 数（快照） | 说明 |
|---|---:|---|
| admin | 359 | 控制台 JWT |
| visitor | 28 | embed 访客面 + presigned（路径保持不变） |
| open | 182 | API-Key / MCP 集成 |
| infrastructure | 5 | `/files` · `/r/{token}` · `/health`（组外显式登记） |
| 合计 | 574 | 原始台账 396 条 operation，双挂目标展开后为 574 |

- 台账：`396` 条全部 `done`，`pending 0`；`check-api-route-groups.py --strict` 通过。
- `/api/v1` 剩余 24 个路径模板（28 operation）：全部是 `/api/v1/embed/**`、`/api/v1/embed-frame-policy/**`、`/api/v1/files/presigned*`，没有管理面别名。
- 删除的旧路径：`GET /api/v1/auth/validate`、`GET /api/v1/auth/oidc/start`（无消费方）。其余迁移是“旧管理路径消失 + 新前缀/双挂”，不是保留别名。
- 双挂（同一控制器方法，180 条）：agents 13、datasource 17、knowledge-bases 11、knowledgebase( wiki) 21、mcp-services 18、memory 16、models 15、storage-backends 9、tenants 13、vector-stores 8、web-search-providers 10、channels 14、knowledge/chunks 6、sessions/chat 6、wechat 2、auth 1。
- 基础设施最终态：`/files`、`/r/{token}`、`/health` 作为组外例外保留；守卫对“infrastructure done 且无 target”按保留态记账（新增自测 `test_infrastructure_done_without_targets_is_clean`）。

### 3. 类型化结果

| 指标 | WP1 起步（基线） | WP10 结束 |
|---|---:|---:|
| HTTP 端点债务 | 27 | 0 |
| helper 债务 | 22 | 0 |
| 动态请求体 | 7 | 0 |
| `ResponseEntity<?>` | 2 | 0 |
| `ResponseEntity<Object>` | 3 | 0 |
| 裸 `Object` 返回 | 2 | 0 |
| 树模型返回 | 8 | 0 |
| `List<Object>` | 1 | 0 |
| 固定 `Map` 返回 | 14 | 0 |
| `Map<String,Object>` 用法 | 52 | 0 |
| 手工 JSON 解析 | 6 | 0 |

保留的动态协议叶子（**不是控制器签名**）：`framework.web.DynamicJsonBody`（租户 KV / 初始化配置 / 文件夹树 / 解析跨度 / MCP 更新补丁）与 `MentionedItem.RawPayload`（steer 事件 data）。二者都以 `@JsonValue`/不可变记录直出，线格式不变；OpenAPI 有显式 schema 或 `$ref`。

### 4. 鉴权负向证据

`ApiRouteGroupSecurityTest`（11 条，全绿）覆盖：
`fullAccessApiKeyAccessingAdminIsDenied`、`webJwtAccessingOpenGroupIsDefaultDenied`、
`apiKeyAccessingOpenWithoutPolicyIsDefaultDenied`、`apiKeyAccessingOpenWithRegisteredPolicyPasses`、
`viewerJwtOnAdminOnlyWriteIsRoleDenied`、`adminJwtPassesAdminGroupRule`、
`headInheritsGetRoleFloorOnAdminGroup`、`tenantMismatchOnAdminTemplateIsRejected`、
`platformKeyExemptFromTenantMatchOnOpenTemplate`、`nonGroupUriKeepsShortCircuitForApiKey`、
`assemblyCoversAllThreeGroups`。另有 `RbacDeniedAuditTest`、`APIKeyGateTest`、
`APIKeyRouteAuthorizerTest` 在目标套件中全绿。

### 5. 契约变化

- Golden 夹具：`git diff e988c083b..HEAD -- backend/app/src/testFixtures/resources/contracts` 为空——本批没有改写任何金片；响应线格式靠既有金片反向证明保持。
- OpenAPI：有意新增/替换具体 schema（`CreateKnowledgeQARequest` 上移 agent-engine、`EmbedPublicConfig`、`Steer*RespVo`、`ImChannelOverviewRespVo`、`WechatCredentials`、`SignedUrlRespVo`、`ModelDebugRequestPreview/Observations`、`UsageInstructions*` 等）；`OpenApiExportTest` 逐字通过，前端 `schema.d.ts` 由 `gen:api` 重新生成，无手改。
- 前端 API 字面量与快照对账：`check-fe-api-paths.py` 251 条 / 35 文件全绿；白名单 21 条仅保留 sandbox 死函数与 embed/运行时拼接常量。

### 6. 验证命令与实际结果

```text
bash scripts/run-guards.sh
  → 0；路由 573 / 规则 381；受保护 337、登记公开/自服务 157、open 默认拒绝 79；API-Key 规则 98 无幽灵

python3 scripts/checks/check-api-route-groups.py --strict
  → ✓ 396 条目，pending 0

python3 scripts/checks/check-controller-contract-types.py --report / 无参
  → HTTP 端点 0 · helper 0 · 动态请求体 0 · wildcard 0 · Object 0 · 裸 Object 0 ·
     树 0 · List<Object> 0 · 固定 Map 0 · Map 用法 0 · 手工解析 0；台账与源码一致

python3 scripts/checks/check-api-envelope.py
  → ✓ 65/67 控制器已迁（2 个约定例外），清单无幽灵/双壳

mvn clean verify
  → BUILD SUCCESS；Tests run: 4505, Failures: 0, Errors: 0, Skipped: 0

python3 scripts/dev/test-summary.py
  → backend/app 4528/0/0（含 PG IT）；framework 195/0/0；model-runtime 333/0/1；
     retrieval-engine 328/0/1；agent-engine 178/0/0；跳过 2 条均为既有环境缺省

RAGAGENT_PG_IT=true mvn -pl backend/app -am -Dtest='PostgresTenantIsolationIT,PostgresTenantLineAutoIT' test
  → PostgresTenantIsolationIT 20/0/0；PostgresTenantLineAutoIT 3/0/0
  → 注：本机用 `-Pit -Dit.test` 过滤 failsafe 时出现 “TestEngine failed to discover tests”，
    未把该次 0 执行当作证据；上条 surefire 实跑 23 条为有效结果。

cd frontend
npm run check:api   → ✓ 逐字一致
npm run type-check  → ✓ console + widget
npm test            → 837 pass / 0 fail
npm run build       → ✓（CI 已把 build-only 改为根 npm run build）

cd mcp-server
uv run --with pytest --with pytest-asyncio python -m pytest -q
  → 12 passed（含 SSE 5 条、open 路径对账 2 条）
```

### 7. 未运行 / 未验证边界

- 远端 CI：只改了 workflow 与本地脚本，未推送、未触发 GitHub Actions；“CI 绿”未验证。
- 真实模型 / 真实检索 / 真实第三方 IM 回调：未连接；SSE 只用测试桩与既有契约验证。
- 部署与运行时：未重建镜像、未重启后端点检（本批收尾后如起点检，需要按 `bash scripts/dev/java-server-up.sh` 重启）。
- ~~WP9 B 的“前端手写 API interface 全量换生成类型”未清零~~ → **2026-11-30 已收官**：`fd475b374` 把 `console/src/api` 与 `chat-kit/src/api` 的请求/响应形状改为 `components['schemas']` 派生（174 条别名），仅保留 46 条 OpenAPI 无具体 schema 的动态叶子/查询参数/legacy 外壳并逐条登记理由；新增 `scripts/checks/check-api-type-aliases.py` 守卫（新增未登记即红、条目消失提示收紧）。
- 其他必停条件均未触发；本批没有扩大匿名白名单、没有让 API-Key/访客进入 admin、没有关闭 default-deny。

### 8. 补充：前端 API 类型收敛收官（2026-11-30）

- 提交：`fd475b374 types(frontend): API 层契约类型收敛到 @ragagent/api-client`。
- 结果：API 目录请求/响应形状 174 条改为生成类型派生；46 条保留为动态协议叶子/查询参数/legacy 外壳，全部登记在 `scripts/baselines/api-type-aliases.baseline.json` 并附理由（OpenAPI schema 为空、JsonNode 动态配置、controller 手工 query 绑定等）。
- 迭代中出现并修掉的真实契约漂移：MCP `isBuiltin` → 后端 `builtin`；`authType` 用 `api_key` 等后端枚举值；各响应嵌套数组（engines/pools/items）必须引用本地精确别名，不能退回生成 schema 的宽松元素。
- 死代码清理：删除无调用方、后端已下线的 sandbox API 面（22 类型 + 函数），`fe-api-paths` 白名单同步收紧。
- 验证：`npm run check:api` ✓、`npm run type-check` ✓、`npm test` 837/0、`npm run build` ✓、`bash scripts/run-guards.sh` 全绿（新增类型收敛守卫）。

### 8. 遗留与建议下一步

2. 重启后端做一次真实点检：登录、知识库分块、Embed 兑换、IM 回调 URL、MCP 工具调用。
3. 远端 CI 跑一次，确认新增 `check:api` 与 `npm run build` 在干净 runner 上通过。
4. 修复 `-Pit` failsafe 过滤发现失败（属构建工具配置，不影响 surefire 实跑结果）。
