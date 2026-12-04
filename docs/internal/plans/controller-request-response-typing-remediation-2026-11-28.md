# Controller 请求绑定与响应类型改造方案

> 日期：2026-11-28  
> 状态：实施中（WP1–WP7 请求绑定完成；WP1–WP9 完成（WP8 剩 8 项动态例外）；WP10 零值时间审计完成，待前端确认后再迁移）  
> 实施对象：接手本任务的 Agent  
> 范围：`backend/app` 自有 HTTP API；必要时同步 `framework` 的 Web 基础设施、契约测试、OpenAPI 快照与前端消费方  
> 核心决策：**解除“Go 错误文案、字段大小写和零值时间默认不可变化”的约束，但不删除契约测试，不默许线上协议被无意破坏。**

---

## 0. 给实施 Agent 的执行摘要

本任务不是简单替换几个泛型，而是清除 Go handler 风格在 Java HTTP 边界上的残留：

- `@RequestBody(required = false) String rawBody` + 手写 Jackson 绑定；
- `ResponseEntity<?>` / `ResponseEntity<Object>` / `Object` 返回；
- 固定结构响应用 `Map<String, Object>` 拼装；
- Controller 或局部 Service 手写校验、错误文案和错误响应；
- 将 Go 零值时间、Go validator 文案、Jackson 内部异常原文当作永久契约。

按以下顺序实施：

1. 建立端点台账和防回流守卫；
2. 用 `createTenant` 完成一个纵向样板；
3. 请求侧 DTO + `@Valid` 清零；
4. 响应侧 VO 化，成功与错误分支解耦；
5. 错误出口统一到全局异常处理；
6. 零值时间单独治理；
7. 每批跑定向契约、OpenAPI、守卫；每域结束跑全量验证。

**不要把 66 个 rawBody 端点塞进一次大改。每个工作包控制在 5～10 个端点，并按“请求 / 响应 / 零值时间”分轴提交变更。**

---

## 1. 当前事实与基线

### 1.1 静态扫描结果

扫描范围：`backend/app/src/main/java/**/*Controller.java`，不含文档、测试、前端和历史归档。

| 类型 | 当前数量 | 文件数 | 处置目标 |
|---|---:|---:|---|
| `@RequestBody(required = false) String rawBody` | 66 | 26 | 自有业务 API 清零 |
| `ResponseEntity<?>` | 55 | 16 | 清零，包括 Controller 内局部异常处理器 |
| `Map<String, Object>` | 93 | 21 | 全部分类；固定结构清零，真正动态载荷登记保留 |

以上数字是 2026-11-28 当前工作区的实测基线，不沿用旧蓝图中的 78 / 121 / 1,256。

### 1.2 典型实证

`backend/app/src/main/java/com/ragagent/auth/controller/TenantCatalogController.java`：

```java
@PostMapping("/api/v1/tenants")
public ResponseEntity<?> createTenant(
        @RequestBody(required = false) String rawBody) {
    return creationService.createTenant(rawBody);
}
```

`backend/app/src/main/java/com/ragagent/auth/controller/TenantCreationService.java` 仍负责：

- 根据调用者身份选择不同请求结构；
- 手写 `TenantRequestValidator.bindBody`；
- 手写 `validateCreateBinding`；
- 通过 `Object data` 在 `TenantRowView` 与 Map 之间切换；
- 最终返回 `ResponseEntity<?>`。

当前 `backend/app/src/test/resources/contracts/openapi-snapshot.json` 中，`POST /api/v1/tenants`：

- 请求体是 `type: string`；
- 响应只是无字段的 `object`；
- 实现返回 201，文档只描述 200。

### 1.3 已有基础设施，不要重建

以下能力已经存在，应直接复用：

- `framework/web/error/GlobalExceptionHandler.java`
  - DTO / BindException 校验；
  - `HandlerMethodValidationException`；
  - 空请求体、坏 JSON、字段类型错误；
  - 统一业务异常和错误信封。
- `framework/web/NonNullRequestBodyAdvice.java`
  - `@NonNullBody` 拒绝 JSON 字面量 `null`；
  - `@RejectEmptyBody` 处理特定空体语义。
- `framework/web/ApiResultAdvice.java`
  - `@ApiResult` 成功响应统一包装。
- `app/src/testFixtures/java/com/ragagent/fixtures/GoldenContract.java`
  - 金片统一读取、掩码、比较、重录；
  - 当前 JSON 比较已经做深度归一，并非纯字节比较。
- `app/src/test/java/com/ragagent/openapi/OpenApiExportTest.java`
  - springdoc OpenAPI 快照门。
- `scripts/checks/check-contract-sync.py`
  - 契约键签名变化必须显式签字。

### 1.4 当前缺口

- 66 个端点仍未接入标准 DTO 绑定；
- 55 个 `ResponseEntity<?>` 仍阻止编译期和 OpenAPI 类型推导；
- `scripts/run-guards.sh` 中没有 rawBody / 弱类型返回的专项守卫；
- 旧金片仍锁定 Jackson 原文、Go 校验文案和零值时间；
- `GoldenContract` 已支持语义比较，但改造流程仍把“旧响应默认不可变化”当作前提。

---

## 2. 目标与非目标

### 2.1 必须达到

1. 自有 HTTP API 的请求和响应都有具体 Java 类型。
2. 请求 DTO 使用不可变 record，并通过 `@Valid` 声明结构校验。
3. Controller 不再解析 JSON 字符串，不再手写校验列表，不再返回错误 Map。
4. Service / Port 不继续传递 HTTP rawBody；跨层传递 DTO、Command 或明确领域对象。
5. 固定结构响应全部使用 VO / record。
6. 业务失败通过 `BizException` 或明确的结果对象表达，不使用 `ResponseEntity<?>` 合并不同形状。
7. Go / Jackson 偶发文案不再自动构成兼容义务。
8. OpenAPI 中普通 JSON 请求不再出现 `type: string`；自定义状态码必须正确导出。
9. 新增代码无法绕过本次规范。

### 2.2 明确不做

- 不重写整个 API，不统一更改所有 URL。
- 不更换 Spring MVC、Jackson、校验框架或 ORM。
- 不引入 MapStruct 等新框架。
- 不删除契约金片或把断言改成“只检查 200”。
- 不把真正的开放 JSON、工具参数、事件 metadata 全部机械改成 VO。
- 不在本专项重做 `@ApiResult` 成功信封体系。
- 不要求请求 DTO 改造必须等待所有零值时间清理完毕。
- 不新建前端 `api-client` 包；当前仓库不存在文档中提到的 `frontend/packages/api-client/package.json`，前端代码生成恢复另立任务。

---

## 3. 目标设计规范

### 3.1 请求 DTO

位置：对应业务域的 `dto` 包；单一 Controller 私有且确定不跨域复用的简单请求也可留在 Controller 内，但跨 Service / Port 的请求必须独立定义。

标准形态：

```java
public record CreateXxxRequest(
        @NotBlank(message = "name: must not be blank")
        @Size(max = 128, message = "name: size must be between 0 and 128")
        String name,

        @Size(max = 512, message = "description: size must be between 0 and 512")
        String description) {
}
```

Controller：

```java
@PostMapping("/api/v1/xxx")
public ResponseEntity<XxxRespVo> create(
        @NonNullBody @RequestBody @Valid CreateXxxRequest request) {
    return ResponseEntity.status(HttpStatus.CREATED)
            .body(xxxService.create(request));
}
```

规则：

- 必填 body 使用 `@RequestBody` 默认的 `required = true`；
- 字面量 `null` 也必须拒绝时，加 `@NonNullBody`；
- 真正允许无 body 的端点才使用 `required = false`，并集中定义缺省值；
- 必填字段使用 `@NotNull` / `@NotBlank` / `@NotEmpty`，不要在 Controller 再写一遍；
- 数值字段需要区分“未传”和 0 时使用包装类型；
- DTO 只承载输入，不绑定 Entity、RowView 或响应 VO；
- 字符串 trim、大小写归一、默认值填充电到 DTO 的明确方法或 Service 入口处；
- 字段名默认 camelCase；
- 旧 snake_case 输入默认停止支持；确有外部消费者证据时，可用 `@JsonAlias` 做有期限的输入兼容，不得形成永久双字段契约；
- 未知字段策略沿用当前 Spring Jackson 配置，不在本专项顺带改成全局严格拒绝。

### 3.2 更新 / PATCH 语义

更新接口必须逐端点确认：

- 未传字段；
- 显式空串；
- 显式 `null`；
- 类型错误；
- 全空对象。

不得因为改成 record 而把“未传”意外变成“清空”。如现有协议要求区分 absent 与 null，使用明确的 PATCH 字段包装或边界字段存在性模型，不得回退到 Controller 解析 rawBody。

### 3.3 响应 VO

规则：

- 普通 200：直接返回具体 VO；
- 201 / 自定义状态：`ResponseEntity<ConcreteVo>`；
- 空响应：`void` 或 `ApiResponse<Void>`；
- SSE / 文件 / 第三方原始协议：保留真正合适的响应类型；
- 固定分页：`XxxPageRespVo(items, total, page, pageSize)`；
- 固定状态：`StatusRespVo(String status)`；
- 连通性测试：`ConnectionTestResponse(boolean connected, String error)`；
- 嵌套 DTO / Entity 必须同步映射，不得出现“外壳是 VO、内部仍泄露领域对象”；
- `ResponseEntity` 不应出现在普通 Service 中，状态码由 Controller 决定。

### 3.4 多形状返回的处理

禁止继续使用：

```java
public ResponseEntity<?> update(...) {
    if (success) {
        return ResponseEntity.ok(resource);
    }
    return ResponseEntity.ok(errorMap);
}
```

按语义选择：

1. **真正的异常**：抛 `BizException`，成功方法只返回资源 VO；
2. **预期的业务试验结果**：例如连通性失败仍返回 200，则定义统一 `ConnectionTestResponse`；
3. **确有不同成功形状**：优先统一为明确的结果 record；不得用 `?` 掩盖；
4. **第三方开放 JSON**：使用有边界的 `JsonNode` 或登记保留的动态 Map，并补 OpenAPI 说明。

### 3.5 `Map<String, Object>` 分类标准

| 场景 | 判定 | 处理 |
|---|---|---|
| 固定键的 HTTP 响应 | 债务 | 改 record / VO |
| 跨 Service 方法传业务字段 | 债务 | 改 Command / Query / BO |
| 用 Map 模拟多返回值 | 债务 | 改结果 record |
| 工具 arguments、事件 metadata | 合理动态载荷 | 可保留并说明 |
| 第三方 credentials / provider settings | 通常合理 | 边界保留，能收敛的固定外壳仍改 VO |
| 任意 JSON 树、JSONB 中间态 | 合理 | 使用 JsonNode 或登记的 Map |
| 全局错误体 | 固定结构 | 改 typed ErrorResponse / ErrorDetail |

**93 处的目标是“全部分类”，不是“93 处全部替换成 record”。**

---

## 4. 契约变更治理

### 4.1 三类变化

| 类别 | 定义 | 示例 | 验收 |
|---|---|---|---|
| A：行为保持 | 仅 Java 类型和绑定方式变化 | DTO 替代 rawBody，合法输入输出不变 | 原金片通过，OpenAPI 类型改善 |
| B：清除偶发兼容 | 修改不应长期承诺的 Go / Jackson 行为 | Go validator 文案、Jackson 原文、JSON null 变零值对象、自有 API 零值时间 | 先写新预期，审查金片 diff，确认前端 |
| C：主动契约调整 | 修改调用方需要适配的结构或路由 | 字段改名、响应嵌套变化、拆分 admin 路由 | 前后端同批；外部 API 必要时版本化 |

### 4.2 金片规则

- A 类变化不得修改金片；
- B / C 类变化必须先明确新契约，再通过真实响应重录；
- 不得为了让测试变绿而批量无差别刷新；
- 每批附一份变更清单：文件、旧值、新值、原因、类别、前端影响；
- `GoldenContract` 已做 JSON 深度比较，不应再以“键序变了”为理由保留 Map；
- 非 JSON 文本、SSE 帧仍按原文比较；
- 键签名变化后，先核对前端，再执行 `check-contract-sync.py --write`；
- 对公开 embed / 外部集成面，如果第三方可能依赖零值或错误文案，应按 C 类处理，不得擅自当作无影响。

### 4.3 错误码原则

- 业务规则错误继续使用现有 `DomainCode`；
- 请求体语法、结构、Bean Validation 错误统一由 `GlobalExceptionHandler` 处理；
- 若旧端点把领域参数码用于普通绑定错误，迁移到统一 Validation 码属于 B 类变化，必须登记；
- 不得为保留旧文案重新增加 Controller 局部异常处理器；
- 前端已消费的业务码必须搜索调用点并同批处理。

---

## 5. 工作包划分

### WP0：台账、基线与防回流守卫

#### 任务

1. 建立端点台账，字段至少包括：
   - route / operation；
   - Controller 方法；
   - 当前请求绑定目标；
   - 当前成功 / 失败响应形状；
   - 对应契约测试和金片；
   - 前端或外部消费方；
   - 鉴权 / 资源检查与 body 解析顺序；
   - 分类 A / B / C；
   - 计划工作包。
2. 新增 `scripts/checks/check-controller-contract-types.py`。
3. 新增端点级基线 JSON，不能只记总数，防止“删一个旧违例、新增一个新违例”。
4. 将守卫接入 `scripts/run-guards.sh`。
5. 为新端点执行硬零，对存量端点执行只减不增。
6. 为守卫增加红态探针，证明每种违例都会非零退出。

#### 守卫至少识别

- 任意参数名的 `@RequestBody String`，不能只搜 `rawBody`；
- `ResponseEntity<?>`；
- `ResponseEntity<Object>`；
- Controller 公开方法裸返回 `Object`；
- Controller 中 `readValue(rawBody, ...)` / `readTree(rawBody)`；
- 固定结构 `ResponseEntity<Map<String, Object>>`，动态白名单单独登记。

#### 例外规则

仅以下情况可申请例外：

- 签名验证必须读取原始字节的 webhook；
- 外部协议明确要求原文透传；
- 真正任意 JSON 且短期无法形成稳定 schema。

例外必须记录路由、理由、责任域和移除条件；签名场景优先使用 `byte[]`，不纳入普通业务 DTO 豁免。

#### 完成条件

- 基线复扫与 66 / 55 / 93 对得上；
- 新加一条 rawBody 或 `ResponseEntity<?>` 能可靠报红；
- 删除基线条目后守卫变绿；
- `bash scripts/run-guards.sh` 全绿。

---

### WP1：`createTenant` 纵向样板

这是后续批次的参考实现，必须同时打通请求、响应、异常、契约和 OpenAPI。

#### 改造点

1. 新增独立 `CreateTenantRequest`，不得直接绑定 `TenantRowView`。
2. 公共字段 `name` / `description` 使用 Bean Validation。
3. 保留当前同一端点的自助与管理员路径时：
   - DTO 可暂为输入字段超集；
   - 自助路径只读取 name / description，与当前行为一致；
   - 管理员路径通过明确字段白名单构造内部命令；
   - 主键、时间、状态等服务端字段不得因绑定整对象而被信任。
4. `TenantCreationService` 接收 DTO / Command，返回具体结果，不再返回 `ResponseEntity`。
5. Controller 负责 201。
6. 用具体 `TenantCreateRespVo` 替代 `Object data`：
   - 保持当前 tenant 字段平铺；
   - 自动创建 API Key 时增加可空 `apiKey`；
   - 无 key 时按当前响应省略策略处理；
   - 删除 `tenantWithApiKey` 的 JsonNode → TreeMap 深排序绕行。
7. `TenantCatalogController` 的 list / search / get / update / delete / KV 接口另设后续小批，不为“一次做完整类”扩大样板范围。

#### 新预期测试

至少覆盖：

- 自助创建成功，201；
- 管理员创建成功，201；
- 自动 API Key 开关开 / 关；
- name 缺失、空串、全空白；
- name 长度 128 / 129；
- description 长度 512 / 513；
- 包含补充平面 Unicode 字符的长度边界；
- 空 body；
- JSON `null`；
- 坏 JSON；
- name / description 类型错误；
- 未识别字段；
- 无权限、创建开关关闭、配额超限；
- Owner 创建失败和回滚路径；
- OpenAPI 请求 `$ref`、响应 VO、201 响应。

注意：当前手工校验使用 `codePointCount`，而 `@Size` 的字符计数语义并不完全相同。若产品仍要求码点边界，实现自定义码点约束；若采用 `@Size`，必须作为 B 类变化登记，不能默默改变。

#### 样板完成条件

- 不再出现 rawBody / `ResponseEntity<?>` / `Object data`；
- 不再调用 `TenantRequestValidator.bindBody` 和 `validateCreateBinding`；
- 合法创建响应字段不因 VO 化而丢失；
- OpenAPI 不再把该请求导出为 string，并包含 201；
- 契约差异均有分类和审查记录。

---

### WP2：低风险请求绑定批

目标：优先处理已有内部请求类、业务路径较直观的端点。

| 域 / 文件 | rawBody 数 |
|---|---:|
| `vectorstore/VectorStoreController` | 3 |
| `storage/StorageBackendController` | 3 |
| `storage/StorageEngineController` | 1 |
| `websearch/WebSearchProviderController` | 3 |
| `websearch/WebSearchProviderCredentialsController` | 1 |
| `agentmanagement/AgentController` | 2 |
| `customer/CustomerAdminController` | 1 |
| `favorite/UserFavoriteController` | 1 |
| **合计** | **15** |

每 5～10 个端点拆一批，不要求这 15 个一次完成。

步骤：

1. 将现有 `bind` / `parseOrValidator` 的目标类提升或整理为标准请求 record；
2. 把 required / max / type 校验迁移到约束注解；
3. Controller 改收 DTO；
4. Service 改收 DTO / Command；
5. 删除不再使用的 binder 和 ObjectMapper；
6. 同文件固定结构 Map 响应可顺批改 VO，但错误文案变化单独记录；
7. 更新 OpenAPI 与契约测试。

---

### WP3：auth 请求与响应批

| 文件 | rawBody 数 |
|---|---:|
| `auth/apikey/TenantAPIKeyController` | 2 |
| `auth/system/SystemController` | 2 |
| `auth/AuthSessionController` | 2 |
| `auth/TenantCatalogController` | 3（含 WP1 样板） |
| **合计** | **9** |

重点：

- 复用 WP1 样板；
- 检查 API Key 的 `expiresAtUnix` 等 0 / null 语义；
- 搜索前端业务码消费，尤其是 tenant 创建和系统设置；
- 自助与管理员输入权限不得因统一 DTO 而扩大；
- `TenantCatalogController` 中的 `Object`、固定 Map 列表和分页同域收口。

---

### WP4：wiki 与 datasource 批

| 域 / 文件 | rawBody 数 |
|---|---:|
| `wiki/WikiPageController` | 3 |
| `wiki/WikiFolderController` | 3 |
| `wiki/WikiMaintenanceController` | 1 |
| `datasource/DataSourceController` | 4 |
| `datasource/DataSourceCredentialsController` | 1 |
| **合计** | **12** |

重点：

- 先消除 `kbGuard.check(...) -> ResponseEntity<?>` 这种“错误作为返回值”的设计，改为异常或明确结果；
- datasource 创建 / 更新不要把整棵 JsonNode 传入 Service 作为长期业务输入；
- provider credentials 等动态对象可以保留在边界，但外层请求字段必须 typed；
- `statusBody`、`ancestors`、资源列表等固定结构改 record；
- 检查“资源不存在 + 坏 body”的现有状态码优先级，变化必须登记。

---

### WP5：initialization 与 model 批

| 文件 | rawBody 数 |
|---|---:|
| `initialization/InitializationController` | 7 |
| `model/ModelOllamaController` | 2 |
| **合计** | **9** |

重点：

- 当前多个 Service 返回 `Object`，必须逐个确认实际结果形状；
- 连通性测试使用统一结果 record，不把预期失败伪装成任意 Object；
- 模型参数、远程提供商配置等真正动态部分可保留 Map / JsonNode；
- 不为消除 Object 而复制大量第三方响应树；
- 对外只暴露业务真正使用的字段时，属于 C 类响应收窄，需前端确认。

---

### WP6：channel / embed 批

| 文件 | rawBody 数 |
|---|---:|
| `EmbedInteractionController` | 8 |
| `EmbedChannelManagementController` | 3 |
| `EmbedChannelPublicController` | 1 |
| `ImChannelController` | 3 |
| **合计** | **15** |

重点：

- 先梳理 embed payload patch、customerToken、MCP approval 的跨层流向；
- `EmbedSessionPort`、adapter 和 Service 不得只改 Controller 后仍长期传 raw JSON；
- 需要 patch 的 payload 应先绑定 typed request，再在明确字段上应用渠道默认值；
- 签名或第三方回调原文属于例外，不与普通业务 rawBody 混淆；
- suppressed 建议响应与正常建议响应统一为具体 VO；
- 外部 embed 面的任何线格式变化按 C 类审查。

---

### WP7：session / SSE 批

| 文件 | rawBody 数 |
|---|---:|
| `KnowledgeQaController` | 3 |
| `MessageSuggestionController` | 2 |
| `SteerController` | 1 |
| **合计** | **6** |

最后实施，原因：涉及 SSE、异步线程、embed 共用管线和请求改写。

重点：

- `CreateKnowledgeQARequest` / `SearchKnowledgeRequest` 已有类，直接改为 Spring 绑定；
- `query` 等约束迁入 DTO；
- 删除 `QaRequestBinder.parseOrBindError` 后，保留真正与附件解码相关的业务校验；
- `QaEntryRunner`、`EmbedSessionPort` 等跨层签名改为 typed request；
- SSE 已开始后不能改变 HTTP 状态，错误帧与 HTTP 错误的边界必须保持明确；
- 校验提前可能改变错误发生时机，需覆盖重复运行、未知 session、坏 body 的组合测试。

---

### WP8：响应弱类型专项

`ResponseEntity<?>` 当前分布如下，应与上述请求批次协同，但可以独立做零行为变化的显式化：

| 文件 | 数量 |
|---|---:|
| `vectorstore/VectorStoreController` | 2 |
| `websearch/WebSearchProviderCredentialsController` | 1 |
| `websearch/WebSearchProviderController` | 6 |
| `channel/EmbedChannelPublicController` | 1 |
| `channel/EmbedInteractionController` | 3 |
| `mcp/McpServiceAdminController` | 7 |
| `mcp/McpOAuthController` | 1 |
| `mcp/McpCredentialsController` | 2 |
| `wiki/WikiMaintenanceController` | 5 |
| `wiki/WikiPageController` | 8 |
| `wiki/WikiStatsController` | 4 |
| `wiki/WikiFolderController` | 5 |
| `auth/TenantCatalogController` | 1 |
| `auth/TenantInvitationController` | 1 |
| `datasource/DataSourceController` | 5 |
| `storage/StorageBackendController` | 3 |
| **合计** | **55** |

处理顺序：

1. 单一返回形状：直接改具体 VO；
2. 成功 + 错误两种形状：错误改异常；
3. 多种正常业务结果：改统一结果 record；
4. Controller 局部异常处理器：改 typed error VO 或移入全局处理器；
5. 真正的动态载荷：登记例外，不用 `?`。

### WP8 已评估例外（保留弱类型，不硬造联合类型）

| 端点 | 形状 | 理由 |
|---|---|---|
| `GET /mcp-services/{id}/oauth/status` | attempt 查询 `{authorized,state}` / token 状态对象 | 由可选 query 参数决定；两形状无共同字段 |
| `GET /embed/.../mcp-services/{svcId}/oauth/status` | 同上（经 `McpApprovalPort.authorizationStatus`） | 端口直接透传 mcp 的状态对象 |
| `GET/POST /mcp-services/{id}/metadata` | `McpMetadata` 或 JSON `null` | 从未同步时是字面 null，Java 类型无法同时表达 null 与对象 |
| `GET/PUT /tenants/kv/{key}` | 7 类配置对象 / `null` | 形状由 key 决定，且包含动态 JSONB 段 |

以上 8 项在守卫台账中保留，后续若形成稳定联合契约再迁移。

---

#### 未使用错误码清理（2026-11-28）

- 审计口径：枚举常量既无 `Enum.CONST` 源码引用，也无数字码在 Java / TS / Vue / JSON 中出现（i18n 键本身不计）。
- 删除 18 个不再抛出的业务码：
  - agent / auth / tenant：`INVALID_REQUEST_PARAMETERS`、`AUTH_KEY_PARAMS_INVALID`、`CREATE_PARAMS`
  - datasource / favorite / mcp / session：`CONNECTOR_FAILURE`、`INVALID_REQUEST_BODY`、`EMBED_BODY_PARSE_FAILED`、`SUGGESTION_MODEL_MISSING`
  - storage：`ENGINE_CHECK_BODY_INVALID`、`NAME_AND_PROVIDER_REQUIRED`、`NAME_FIELD_REQUIRED`、`PROVIDER_FIELD_REQUIRED`
  - vectorstore：`CONFIG_FIELDS_REQUIRED`、`CONFIG_INVALID`、`FIELD_REQUIRED`、`INVALID_REQUEST_BODY`
  - websearch：`NAME_AND_PROVIDER_REQUIRED`、`NAME_FIELD_REQUIRED`、`PROVIDER_FIELD_REQUIRED`
- 同步删除 7 个 locale 资源里的 `code_<num>` 键。
- 保留 3 个框架通用码：`TOO_MANY_REQUESTS` / `SERVICE_UNAVAILABLE` / `TIMEOUT`（HTTP 语义保留，暂不删）。
- 验证：`mvn clean verify` 4445 个测试全过；守卫 56 条全绿。

### WP9：全局错误出口收口

1. 将 `GlobalExceptionHandler.errorBody()` 的 LinkedHashMap 改为 typed response；
2. 保持 `{code,message,data}` 与 `{error:{code,message,details}}` 的分派规则，除非另有契约变更；
3. 删除 Controller 中重复的 bad JSON / validation / not-found 局部处理；
4. 对必须保留特殊错误外壳的外部接口，定义具体 `LegacyErrorResponse`，不要返回 Map；
5. 禁止把内部异常原文直接写给客户端；原始异常进日志并保留 stack；
6. 坏 JSON / 类型错误的 details 使用稳定文案；
7. 嵌套字段错误输出完整路径，如 `items[0].name`，而不是只取最后一个字段；
8. 不依赖 Jackson 英文异常消息判断空输入；
9. 保留现有请求语言渲染和业务码机制。

---

### WP10：Go 零值与命名单独治理

#### HTTP 响应目标

- 自有 API 中“没有时间”统一表达为 `null`；
- 时间字段使用 `OffsetDateTime` / `Instant`，由统一 Jackson 配置输出 ISO-8601；
- 不再输出 `0001-01-01T00:00:00Z` 作为正常 HTTP 占位；
- 空集合与 null 的选择按业务语义定义，不照搬 Go nil slice；
- `trimGo` 等命名改为当前语义名称，例如 `normalizeText`，不再以 Go 为参照。

#### 可以暂时保留的内部场景

- 数据库游标；
- 需要固定排序起点的哨兵；
- RSS / 飞书等连接器内部时间计算；
- 持久化 JSONB 已有格式，且变更需要数据迁移的场景。

内部保留不代表 HTTP 继续暴露。应在 VO / 装配边界把内部哨兵转换为 `null`。

#### 审计结论（2026-11-28，只读）

- HTTP 侧零值时间集中在两域：`datasource`（DataSourceResponse / SyncLog / Resource / FetchedItem）
  与 `memory`（MemoryDocView / MemoryTopicView / MemoryDocAffinity）。
- 前端源码中未检索到 `0001-01-01` 字面量，也没有“零值时间”判定；但这些字段仍被用于展示格式化。
- 连接器游标 / RSS / 飞书内部时间属于允许保留的内部哨兵，不应改。
- 结论：前端格式化函数对 `null` 均有兜底（空串/`--`/“从未同步”），迁移不影响功能，已实施。
- 已迁移：`DataSourceResponse.lastSyncAt/createdAt/updatedAt`、`SyncLogResponse.startedAt/finishedAt/createdAt/updatedAt`、
  `ResourceResponse.modifiedAt`、`MemoryDocView.lastUsedAt`、`MemoryTopicView.lastSeenAt`、
  `MemoryDocAffinity.lastUsedAt/createdAt/updatedAt`；统一经 `ZeroTimes.orNull` 在 VO 边界转换。
- 仍保留：连接器游标、RSS/飞书内部时间、持久化 JSONB 哨兵（非 HTTP 面）。
- 金片变更：`ds-update`、`ds-resources` 的零值改 `null`；memory HTTP 金片不含零值，无需改。

#### 删除条件

只有在主码和持久化兼容责任都清除后，才删除：

- `ZeroTimes`；
- `ZeroTimeSerializer`；
- `orGoZero`；
- `trimGo`；
- 其他 Go 兼容工具。

外部 embed、Agent 工具或公开事件如仍依赖零值，按 C 类变更处理，不得强行全局替换。

---

## 6. 测试要求

### 6.1 每个端点的最低测试矩阵

按适用性覆盖：

- 合法最小输入；
- 合法完整输入；
- 空 body；
- JSON `null`；
- 空对象；
- 坏 JSON；
- 字段类型错误；
- 缺必填字段；
- 空白字符串；
- 最小 / 最大 / 越界值；
- 未传字段、显式 null、显式空串的差异；
- 未知字段；
- 旧 snake_case 是否明确拒绝或忽略；
- 未认证 / 无权限；
- 资源不存在与坏 body 的组合；
- 成功响应字段与状态码；
- 预期业务失败的响应形状。

### 6.2 OpenAPI 断言

除快照比对外，为本专项增加结构断言：

- 普通 JSON 请求不得为 `type: string`；
- 请求 DTO 必须有具体 schema / `$ref`；
- 必填字段进入 `required`；
- 响应不得是无字段 object，除非已登记动态载荷；
- 201、204 等状态与实现一致；
- 固定响应字段完整；
- 动态 Map 白名单有明确 `additionalProperties` 或说明。

### 6.3 前端核查

对 B / C 类变化：

- 搜索请求字段、响应字段、错误码和业务文案的所有消费点；
- 运行前端 type-check 与相关测试；
- 成功结构变化时前后端同批修改；
- 外部消费者无法由仓库验证时，在交付说明中明确标记“未验证”，不得写成无影响。

---

## 7. 验证命令

以下命令均从仓库根目录执行。

### 7.1 格式化

```bash
mvn -B -q -pl backend/app spotless:apply
```

如果改了 framework 或其他模块，对相应模块一并格式化。

### 7.2 定向测试

```bash
mvn -B -pl backend/app -am test \
  -Dtest='TenantCatalogContractTest,ValidationContractTest' \
  -Dsurefire.failIfNoSpecifiedTests=false
```

将测试名替换为本批实际域名测试，不要只跑 Controller 单测而漏掉 HTTP 契约。

### 7.3 OpenAPI

```bash
mvn -B -pl backend/app -am test \
  -Dtest=OpenApiExportTest \
  -Dsurefire.failIfNoSpecifiedTests=false
```

有意变更时单独重录：

```bash
mvn -B -pl backend/app -am test \
  -Dtest=OpenApiExportTest \
  -Dcontract.refresh=true \
  -Dsurefire.failIfNoSpecifiedTests=false
```

### 7.4 契约金片重录

先编译，确保测试类使用最新比较入口：

```bash
mvn -B -pl backend/app -am test-compile
mvn -B -pl backend/app surefire:test \
  -Dtest='TenantCatalogContractTest' \
  -Dcontract.refresh=true
```

替换为本批测试名。重录后必须逐文件审查 diff，不允许把 refresh 当作普通通过命令。

### 7.5 契约签字与守卫

```bash
python3 scripts/checks/check-contract-sync.py
```

只有完成键变化和前端影响审查后才执行：

```bash
python3 scripts/checks/check-contract-sync.py --write
bash scripts/run-guards.sh
```

### 7.6 前端

```bash
cd frontend
npm run type-check
npm test
cd ..
```

若本批触及前端构建面，再运行：

```bash
cd frontend
npm run build
cd ..
```

### 7.7 全量闸门

每个域收尾至少一次；修改 framework / 跨模块 Port 时，该批必须立即执行：

```bash
mvn -B clean verify
bash scripts/run-guards.sh
```

---

## 8. 防回流与最终验收

### 8.1 每批完成条件

- 本批 rawBody / 弱类型条目从守卫基线删除；
- 没有新增其他违例来“抵消”减少量；
- 请求、响应和跨层签名均已改，不是只改 Controller 表面；
- 定向测试通过；
- OpenAPI 快照与结构断言通过；
- 金片无变化，或变化全部有 A / B / C 分类和审查；
- 守卫全绿；
- 触及跨模块时全量 verify 全绿；
- 文档台账更新剩余数量。

### 8.2 全专项 Definition of Done

- [ ] 自有业务 Controller 的 `@RequestBody String` 为 0；
- [ ] `ResponseEntity<?>` 为 0；
- [ ] 自有业务 Controller 的 `ResponseEntity<Object>` 和裸 `Object` 返回为 0，登记例外除外；
- [ ] Controller 不再手工 `readValue` / `readTree` 解析业务 body；
- [ ] Service / Port 不再传普通业务 rawBody；
- [ ] 93 处 Controller Map 全部完成分类，固定结构为 0；
- [ ] 动态载荷均有白名单理由和 OpenAPI 表达；
- [ ] Bean Validation 错误、坏 JSON、空 body、类型错误统一走全局处理；
- [ ] 不再向客户端透传 Jackson / Go 原始错误文案；
- [ ] 自有 HTTP API 不再输出 Go 零值时间，公开外部面的例外均已登记；
- [ ] OpenAPI 请求 / 响应类型完整，状态码正确；
- [ ] 新端点硬零守卫和存量棘轮均生效，红态探针有效；
- [ ] 全部契约、OpenAPI、前端和全量后端闸门通过；
- [ ] 所有未能验证的外部兼容影响均明确列出，没有“应该不影响”的交付表述。

---

## 9. 主要风险与应对

| 风险 | 典型位置 | 应对 |
|---|---|---|
| DTO 提前绑定改变错误优先级 | websearch 更新、QA、资源守卫 | 组合测试；状态变化按 B / C 类登记 |
| `@Valid` 与旧手校验边界不同 | tenant 长度、空白字符串 | 明确新规则；必要时自定义约束 |
| PATCH 未传与 null 混淆 | datasource、model、设置 | 每端点补三态测试 |
| VO 漏字段或嵌套泄露 | tenant、wiki、datasource | 完整读取源类型；嵌套逐层映射；OpenAPI 字段断言 |
| 误改真正动态 JSON | credentials、工具参数、事件 data | 白名单分类，不机械清零 Map |
| SSE 已开始后无法改 HTTP 错误 | session、embed | 分离 HTTP 前错误与流内错误测试 |
| 公开外部客户端依赖旧行为 | embed、Agent 工具 | 按 C 类处理；不能仅凭仓库内搜索判定无影响 |
| 批量刷新掩盖意外变化 | 所有契约域 | 小批重录、逐文件 diff、变更清单 |
| 只改 Controller，raw JSON 继续跨层 | channel、QA、initialization | 验收必须检查 Service / Port 签名 |

---

## 10. 实施 Agent 的交付格式

每个工作包完成后，交付说明必须包含：

1. 本批路由与 Controller 方法清单；
2. 请求 DTO、响应 VO、删除的 binder / Map / 局部异常处理器清单；
3. rawBody、`ResponseEntity<?>`、固定 Map 的剩余实测数量；
4. A / B / C 契约变化表；
5. 金片与 OpenAPI 变更文件清单；
6. 前端消费方及验证结果；
7. 实际运行的测试命令和结果；
8. 未解决项、例外项及下一批建议。

不得只报告“编译通过”或“已 VO 化”。必须证明 HTTP 行为、OpenAPI 和跨层类型都符合本方案。
