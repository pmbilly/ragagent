# 后端错误文案 i18n 分批实施方案

> 日期：2026-11-27  
> 状态：待实施  
> 执行者：独立实施 Agent  
> 蓝图依据：`docs/blueprint/architecture-blueprint.md` 5.3「多语言」、5.6 第 3 条、7 验收第 4 条  
> 范围：后端业务异常、框架异常、REST / SSE 错误出口及七种语言文案资源  
> 重要说明：本文按 2026-11-27 当前代码重新盘点，不沿用蓝图中的 650 处旧快照。本文是独立执行方案，不依赖讨论上下文。

## 1. 目标

1. 业务异常在系统内部由「数值错误码 + i18n key + 参数」表达，不再把最终展示文案硬编码为 Java 英文字符串。
2. 在错误离开系统的边界，由 Spring `MessageSource` 按请求语言渲染；业务 Service、Repository、模型 Provider 不自行解析请求头。
3. 第一阶段语言取值顺序固定为：`Accept-Language` → `zh-CN`。不实现客户偏好，不让 `RAGAGENT_LANGUAGE` 改变错误响应语言。
4. 覆盖前端现有七语种：`zh-CN`、`zh-HK`、`en-US`、`es-ES`、`pt-BR`、`ru-RU`、`th-TH`。
5. REST 与 SSE 使用同一文案目录和同一参数语义；日志、模型内部诊断可以继续使用英文，但不能绕过用户侧本地化出口。
6. 保持既有数值错误码、HTTP 状态、响应信封、`details` 结构和 SSE 事件结构稳定；文案变化必须经过显式契约差异审查。
7. 建立可持续守卫：缺 key、七语种 key 不对齐、占位符不对齐、重新引入纯文案异常，都必须在 CI 中失败。

## 2. 非目标与明确排除项

本任务不做以下事情：

- 不实现【第二阶段】客户偏好优先、欢迎语／开场白多语言编辑、一键 LLM 翻译。
- 不改变 prompt 语言、知识库主语言、检索分析器或 `RequestLanguages` 对 prompt 的既有环境变量优先级。
- 不重构前端 i18n 目录。前端普通请求和 SSE 已经发送 `Accept-Language`，只需补验证，不借本任务重做请求层。
- 不翻译日志、metrics 标签、异常类名、模型工具名、provider 请求／响应协议、MCP OAuth 协议字段、IM 平台 ACK。
- 不翻译 Tomcat 在 HTTP 解析阶段产生的协议文本，例如 `400 Bad Request`、`404 page not found`；这些不是业务异常。
- 不把上游供应商任意异常原文交给机器翻译，也不把密钥、令牌、密码、完整连接串或个人敏感信息放入文案参数。
- 不为每条文案机械新增一个数值错误码。现有 `ErrorCode` 继续表达前端分支语义；只有确有客户端分支需求时才新增码。
- 不做数据库迁移，不批量改写历史已落库的英文错误文本，不做 Redis／Nacos 热刷新。

## 3. 当前事实与实施基线

### 3.1 当前基础设施

已核实：

- 后端没有 `messages*.properties`，没有业务错误 `MessageSource` 渲染体系。
- `backend/framework/src/main/java/com/ragagent/framework/error/AppError.java` 当前只保存最终 `message`。
- `backend/framework/src/main/java/com/ragagent/framework/error/BizException.java` 同时提供构造器和静态工厂；`wireText` 还服务 Agent 工具与 SSE。
- `backend/framework/src/main/java/com/ragagent/framework/web/error/GlobalExceptionHandler.java` 除 `BizException` 外，还直接包含参数校验、400、405、500 等硬编码文案。
- `backend/app/src/main/java/com/ragagent/session/qa/QaTurnExecutor.java` 在手工启动的虚拟线程中调用 `BizException.wireText`；普通请求线程的 Locale 不会自动可靠传入该线程。
- `backend/app/src/testFixtures/java/com/ragagent/fixtures/GoldenContract.java` 支持 `-Dcontract.refresh=true` 重录，因此必须防止全量无差别重录掩盖非文案变化。
- 前端普通请求已在 `frontend/packages/request/src/http.ts` 写入 `Accept-Language`；SSE 已在 `frontend/packages/chat-kit/src/api/chat/streame.ts` 写入同一请求头。
- console / widget 的七语种入口分别位于 `frontend/apps/console/src/i18n/locales.ts` 和 `frontend/apps/widget/src/i18n/locales.ts`。

### 3.2 当前 BizException 创建点实测

扫描范围仅为 `backend/*/src/main/java`，排除 `BizException.java` 自身、测试和 testFixtures。识别：

- `new BizException(...)`
- `BizException.badRequest / unauthorized / forbidden / notFound / conflict / internal / serviceUnavailable(...)`

当前共 **1,172 个创建表达式**：

| 类别 | 数量 | 实施含义 |
|---|---:|---|
| 纯字符串字面量 | 860 | 可在核对语义后迁移为固定 key；相同语义应去重 |
| 字符串拼接等动态文案 | 124 | 必须提取参数，不得把整句拼接结果作为 key |
| 变量、方法返回值、`getMessage()` 等表达式 | 184 | 必须逐条追溯来源，区分业务哨兵与上游诊断 |
| 常量 | 4 | 追溯常量定义与使用面后迁移 |
| **合计** | **1,172** | 不等于 1,172 个唯一 key |

按域分布如下；它是分批与对账基线，不是允许不经审查直接替换的数量：

| 域 / 模块 | 创建点 | 域 / 模块 | 创建点 |
|---|---:|---|---:|
| knowledge | 348 | auth | 170 |
| session | 154 | mcp | 110 |
| model-runtime | 71 | model | 59 |
| datasource | 52 | initialization | 39 |
| agentmanagement | 33 | storage | 29 |
| channel | 27 | vectorstore | 18 |
| websearch | 16 | framework | 13 |
| retrieval-engine | 8 | audit | 7 |
| memory | 7 | favorite | 5 |
| config | 4 | customer | 2 |
| **总计** | **1,172** | | |

上表排版不影响分组：完整数值集合为 348、170、154、110、71、59、52、39、33、29、27、18、16、13、8、7、7、5、4、2，总和必须等于 1,172。

### 3.3 不能机械替换的典型位置

- `TenantRbacException` 的 `Kind` 与英文 message 同时承担身份和文案职责，部分 controller 还按端点重映射。必须保留 `Kind`，禁止根据英文文本 `switch` 反推 key。
- `McpMetadataException` 同样按 `Kind` 和 `refresh` 上下文改变 HTTP 文案；OAuth 的 `details` 与协议元数据不属于待翻译正文。
- `DuplicateKnowledgeException` 的错误码 2400 / 2401 和 `details.existingKnowledgeId` 是前端跳转契约，必须原样保留。
- 分块预览的 2402 / 2403 及相应 `details` 不得被通用 BAD_REQUEST 替代。
- `LoginResult.message()`、`SessionNotFoundException.getMessage()`、`ResourceModeException.getMessage()` 等表达式不能简单变成 `error.common.unknown`；要在源头引入明确 Reason / Kind 或让原异常直接携带 key。
- `VectorStoreController` 等位置直接暴露 Jackson / 上游 `getMessage()`。用户侧应改为稳定的本地化业务文案，原始异常留日志；若原 `details` 已是对外契约，则逐项审查后保留。
- Agent 内部 `wireText` 与用户 SSE 错误不是同一场景：前者可保持英文诊断，后者必须按请求 Locale 渲染。

## 4. 已拍板的技术设计

### 4.1 对外契约：key 不新增到响应 JSON

内部异常必须带 i18n key，但本任务**不新增 `messageKey` 到对外响应**。原因是：

- 蓝图要求「错误码 + i18n key，由 MessageSource 渲染」，不要求把 key 暴露给浏览器。
- 保持 `{code,message,data}`、`{error:{code,message,details}}` 及 SSE `ErrorData` 形状不变，可避免 OpenAPI、前端生成类型和金片发生无关结构漂移。
- 前端仍按稳定数值 `code` 分支，不应开始解析 message 或依赖内部资源 key。

不得改变既有字段名、字段可空性、HTTP 状态或 SSE `type / stage / sessionId`。本任务预期的对外差异只有渲染后的自然语言文本，以及经审查的原上游原文收敛。

### 4.2 文案资源与物理归属

在 `backend/framework/src/main/resources` 建立统一错误资源目录：

```text
messages.properties              # zh-CN，唯一默认与最终回落
messages_zh_HK.properties
messages_en_US.properties
messages_es_ES.properties
messages_pt_BR.properties
messages_ru_RU.properties
messages_th_TH.properties
```

这是 **1 个 zh-CN 基包 + 6 个语言覆盖包 = 7 个逻辑语种**。不再复制一份 `messages_zh_CN.properties` 造成双源漂移。

选择 framework 作为物理资源位置的原因：framework 已被 model-runtime、retrieval-engine、agent-engine、app 共同依赖，底层模块抛出带 key 的异常时，其英文诊断和单元测试也能读取同一资源。framework 只拥有渲染机制和通用错误 key；业务 key 按域命名，不允许 framework Java 代码反向 import 任何业务类。

Spring 配置要求：

- `ResourceBundleMessageSource` 或 Boot 等价自动配置，basename 为 `messages`。
- 显式 UTF-8。
- `fallbackToSystemLocale = false`。
- 禁止 `useCodeAsDefaultMessage = true`，不得把缺 key 静默返回给用户。
- 文案随 jar 发布，不接数据库、Redis、Nacos，不做运行期热更新。

### 4.3 Locale 解析规则

在 Web 边界配置错误响应专用 Locale 解析，不复用 `RequestLanguages.localeFromRequest`，因为后者的环境变量优先级服务 prompt，不是本任务的错误语言规则。

按标准 `Accept-Language` language-range 与 q 权重选择，而不是简单取第一个逗号前的标签。结果只可能落到七种支持语言或 `zh-CN`：

| 输入示例 | 期望 |
|---|---|
| 无头、空白、无法解析 | `zh-CN` |
| `zh-CN,zh;q=0.9` | `zh-CN` |
| `zh-HK` / `zh-Hant` | `zh-HK` |
| `en-US,en;q=0.8` / `en-GB` | `en-US` |
| `es-ES` / `es` | `es-ES` |
| `pt-BR` / `pt` | `pt-BR` |
| `ru-RU` / `ru` | `ru-RU` |
| `th-TH` / `th` | `th-TH` |
| 不支持的 `fr-FR` | `zh-CN` |
| 系统默认 Locale 为英文、请求无头 | 仍为 `zh-CN` |

具体别名映射可集中在一个 `ErrorLocaleResolver`，但不要把语言码加入请求 VO。

### 4.4 异常模型：先兼容，后删除旧接口

为避免一次性改 1,172 处，采用两阶段 API。

#### 迁移期

保留现有纯文案构造器和工厂，让未迁移域保持原行为；新增带 key 的临时工厂，例如 `notFoundI18n`、`badRequestI18n`。`AppError` 增加不可变的 `messageKey` 与参数列表，旧四参构造器暂时保留。

```java
// 迁移前
throw new BizException(AppError.notFound("Knowledge base not found"));
throw BizException.badRequest("invalid model type: " + type);

// 迁移期
throw new BizException(AppError.notFoundI18n("error.knowledge.base.not-found"));
throw BizException.badRequestI18n("error.model.type.invalid", type);
```

参数在异常内部使用不可变 `List<Object>` 或等价防御复制，不直接保留可变的调用方数组。参数只允许展示所需的字符串、数字、枚举稳定标识；禁止传 Entity、VO、异常对象或敏感配置。

#### 收尾期

全部域迁移后：

- 删除纯文案旧构造器、旧工厂和临时 `*I18n` 名称。
- 最终 `AppError` 只保存 `code / messageKey / messageArgs / details / httpCode`，不再保存每条异常的英文展示字符串。
- 最终调用恢复为语义清晰的 `AppError.notFound(key, args...)`、`BizException.badRequest(key, args...)`。
- 单独提交这次机械正名和旧 API 删除，不与业务域迁移混在同一提交。

这样每个域只迁移一次，收尾是一次可全局编译验证的 API 正名；不需要先机械改写全部旧调用两次。

### 4.5 渲染边界

新增单一 `ErrorMessageRenderer`（名称可微调，职责不得分裂）：

1. `render(AppError, Locale)`：给 `GlobalExceptionHandler` 使用。
2. `wireText(Throwable, Locale)`：给用户侧 SSE 使用，沿 cause 链寻找最近的 `BizException`，保留既有 `error code: N, error message: M` 前缀，只本地化 `M`。
3. 内部 Agent 工具／非请求诊断需要兼容 `BizException.wireText(Throwable)` 时，明确使用 `en-US` 资源，不读取系统 Locale，也不读取请求线程状态。

业务层只构造 key 和参数，不注入 `MessageSource`，不预先翻译。禁止出现「Service 已翻译一次、Handler 又翻译一次」的双重渲染。

缺 key 防御：

- 测试和启动校验中：缺 key 直接失败。
- 生产防御分支：记录带 key 的错误日志与指标，先尝试 `zh-CN` 同 key；若仍缺失，使用同 HTTP 语义的通用本地化文案，绝不把 key、堆栈或系统默认语言文本返回给用户。
- 防御分支不能替代完整性测试，也不能被用来放行缺失资源。

### 4.6 REST 与 SSE

REST：

- `GlobalExceptionHandler` 在响应前调用 renderer。
- 迁移期旧异常没有 key 时保持原文；新异常必须走资源。
- 400 / 401 / 403 / 404 / 405 / 409 / 429 / 500 / 503 等通用错误使用 `error.common.*`。
- Bean Validation 标准约束按约束类型和参数渲染；不得继续通过匹配整段英文 `defaultMessage` 作为主要长期机制。

SSE：

- 在启动虚拟线程**之前**捕获请求 Locale。
- 用带 `try/finally` 的 `LocaleScope.run(...)` 或等价封装，在虚拟线程内设置并在结束后清理；不得只依赖普通 ThreadLocal 的自然传播。
- `QaTurnExecutor` 的 `ErrorData.error` 通过 `wireText(serviceErr, requestLocale)` 生成。
- 保持原事件类型、stage、错误码前缀、落库和完成事件顺序。
- 非 BizException 的用户侧兜底返回本地化通用内部错误；原始异常只进日志。若既有金片钉住原文，必须列入显式差异表。
- 后台任务没有请求语言时使用 `zh-CN`，不得继承上一个任务的 Locale。未来第二阶段才叠加客户偏好。

### 4.7 key 与参数规范

key 形态：

```text
error.common.<case>
error.<domain>.<aggregate-or-feature>.<case>
```

示例：

```properties
error.auth.login.invalid-credentials=...
error.knowledge.base.not-found=...
error.knowledge.duplicate-file=...
error.mcp.oauth.authorization-required=...
error.session.attachment.decode-failed=...
```

规则：

- 使用稳定业务语义，不使用 Java 类名、行号、HTTP URL 或整句英文作为 key。
- 相同业务语义复用 key；不同 HTTP 状态或不同前端分支不得为了复用而丢失语义。
- 资源文件按 key 字典序排列，禁止重复 key。
- 使用 `{0}`、`{1}` 占位符；七语种的占位符集合必须一致。
- 注意 `MessageFormat` 对单引号的特殊语义，必须有用含撇号语言的实际格式化测试。
- 不在文案中拼接用户可控 HTML；前端仍按纯文本展示。
- 初版 en-US 尽量逐字保留原英文，以降低契约 diff。语法优化和文案改写另批，不与机械迁移混合。

## 5. 动态文案与非字面量审计规则

184 个表达式和 124 个拼接是本任务真正的风险点。每一处必须归入以下一类：

| 类别 | 处理 |
|---|---|
| A. 自有固定业务语义 | 固定 key，保留原错误码和 HTTP 状态 |
| B. 自有带参数业务语义 | key + 最小展示参数，如类型、ID、上限 |
| C. 领域哨兵／Result.message | 在源头增加 Reason / Kind / key；外层按明确枚举映射，不比较英文文本 |
| D. 上游或框架任意诊断 | 用户 message 改稳定通用 key；原始诊断进日志，details 仅在既有契约明确允许时保留 |
| E. 非用户侧模型／工具诊断 | 可保留英文 `wireText`，但若同一异常进入 REST / SSE，用户出口仍必须本地化 |
| F. 协议或框架底层文本 | 记录排除理由，不强行翻译；排除范围限于第 2 节 |

不得出现以下伪完成：

- `BizException.badRequest(e.getMessage())` 直接改成 `badRequestI18n(e.getMessage())`。
- 用英文全文做 key，再在各 properties 中重复同一英文全文。
- 为消除扫描告警而全部映射为 `error.common.internal`。
- 在 controller 中按 `message.contains(...)` 选择 key。
- 把上游异常原文作为 `{0}` 传给所有语言，然后宣称该条已翻译。

每批提交说明必须给出非字面量分类数；无法确认来源的项目保留在审计表，不得静默略过。

## 6. 分批实施步骤

每一批都是独立提交、独立回滚点。批次内先跑定向测试，再跑全量闸门；不得把多个域压成一个无法审查的大提交。

### B0：冻结基线、建立清单与测试骨架（无行为变化）

1. 从当前主码重新生成创建点清单，字段至少含：文件、行、域、调用形式、原文／表达式、错误码、HTTP 状态、是否进入 REST / SSE / 内部工具。
2. 先核对总数是否为 1,172；若前置提交已改变数量，记录差值和原因，不强行迎合旧数字。
3. 为 184 个表达式、124 个拼接、4 个常量建立 A～F 分类列。纯字面量也要标注重复语义，key 数不能按出现次数计算。
4. 盘点 BizException 之外的用户错误出口：认证 Filter、路由门禁、直接 `ResponseEntity` 错误、`GlobalExceptionHandler`、Bean Validation、SSE、普通后台任务。`PlainTextErrorReportValve` 仅登记为协议排除项。
5. 记录全量测试、守卫、前端测试和 OpenAPI 快照基线。金片数量只能增加或有明确迁移解释，不得减少。
6. 建立术语表：workspace / tenant、agent、knowledge base、chunk、embedding、rerank、MCP、OAuth、channel 等在七语种中的统一译法。
7. 新增目录完整性测试骨架，但本批不迁移业务文案、不刷新金片。

验收：清单覆盖全部创建点，分类总数对账一致；工作树中只有本任务文件。发现其他未提交改动时不得 reset、checkout 或顺手提交。

### B1：MessageSource、异常模型与最小试点

1. 建立七个逻辑语种资源、UTF-8 配置、`ErrorLocaleResolver`、`ErrorMessageRenderer`。
2. 为 `AppError / BizException` 增加迁移期 key + args 能力，旧 API 保持原行为。
3. 实现语言别名、q 权重、默认 zh-CN、不支持语言回落和关闭系统 Locale 回落。
4. 增加资源完整性测试：key 集合、重复 key、空文案、占位符集合、非法占位符、UTF-8 实际读取。
5. 仅迁移 `customer` 的 2 个创建点作为纵向试点，打通 REST 实际响应。
6. 对每个试点断言：无头为 zh-CN、en-US 为原英文、其余五语种返回各自译文，code/status/body shape 不变。

回滚：单提交 revert 即恢复；未迁移旧异常不受影响。

### B2：框架错误、参数校验骨架与 SSE 语言传播

1. 迁移 framework 的 13 个创建点和 `GlobalExceptionHandler` 自有通用文案。
2. 标准校验约束先覆盖 NotBlank / NotNull / NotEmpty / Size / Min / Max / Pattern / 类型错误；保留字段名、换行连接、字典序和分页特殊语义。
3. 自定义注解文案建立显式清单，不能仍靠整段中文或英文原样返回而漏检。
4. 实现 SSE Locale 捕获、虚拟线程设置与 finally 清理；迁移 `QaTurnExecutor` 用户错误出口。
5. 保留 `BizException.wireText` 对 Agent 内部诊断的英文兼容，并添加资源缺失时的确定性测试。
6. 测试至少覆盖：普通 REST、SSE 错误帧、包装后的 BizException、非 Biz 异常、两个连续不同语言请求、虚拟线程复用后无语言污染。

本批只允许通用错误和对应 SSE 金片发生审查后的文案差异，不得改 SSE 帧结构。

### B3：auth 全域（170）

建议再分 B3a / B3b 两个提交：

- B3a：登录、注册、会话、OIDC、账户与核心用户路径。
- B3b：租户、成员、邀请、API Key、系统管理与 `TenantRbacException`。

要求：

- `LoginResult` 等结果对象用 Reason / Kind 表达失败原因，controller 不再翻译任意 `result.message()`。
- `TenantRbacException.Kind` 保留；同一 Kind 在不同端点可有不同 key，映射必须依赖端点语义。
- 401 / 403 / 404 / 409 和现有业务码不得串改。
- 登录、邀请、owner 保护、API key 角色限制等已有金片逐条对拍。

### B4：knowledge 管理、访问与 FAQ

覆盖 `service/management`、`service/access`、`support/access`、`service/faq`、相关 controller 和 domain guard。

要求：

- 优先处理 `KnowledgeBaseService`、访问 Guard、FAQ 导入／查重等高频错误。
- 相同「不存在／无权限／重复／状态冲突」语义在域内复用 key，但不得跨域建立无意义全能文案类。
- FAQ 导入的行号、上限、重复项等参数保持顺序和 details 结构。

### B5：knowledge 分块、Wiki、索引与存储

覆盖 `service/chunk`、wiki、enrichment、index、storage、其余 knowledge 创建点。

要求：

- `DuplicateKnowledgeException` 保留 2400 / 2401 与 `existingKnowledgeId`。
- 2402 / 2403 保留专用码和预览行为。
- `WikiErrorMapper` 依据异常类型 / Kind 映射，不从英文正文反推。
- 文档解析、OCR、向量写入等上游错误区分用户可操作原因与内部诊断。
- 完成后 knowledge 348 个基线创建点必须全部有去向，不允许「本批剩余」无表登记。

### B6：session 全域与 SSE 残口（154）

覆盖 controller、conversation、qa、service、adapter 等。

要求：

- `SessionNotFoundException`、`ResourceModeException` 等使用明确 Reason / 类型映射。
- 附件解析、data URL、图片落库等动态错误不得泄漏原始 Java 异常文本。
- 普通消息、临时文档、stop / steer、知识问答、Agent 问答均验证。
- 再次扫描 session 内 `BizException.wireText` 与直接 setError，确保没有绕过 renderer 的用户出口。
- 保持停止、取消、断连、落库、重连语义不变。

### B7：model、vectorstore、retrieval-engine（85）

1. 迁移 app model 的 59、vectorstore 的 18、retrieval-engine 的 8 个创建点。
2. 模型连接测试和向量库连接测试保留原有成功／失败判定、错误码与详情形状。
3. 配置 JSON 解析失败使用稳定的参数错误 key；原始 Jackson 路径可在既有 details 允许时保留，否则只进日志。
4. 检索引擎专用异常码和 SSRF 指引不能被通用文案覆盖。

### B8：model-runtime（71）

1. 按 Provider 公共校验、Remote API、流式读取、各厂商配置分组迁移。
2. 上游 HTTP 状态、provider code、request ID 等诊断继续用于日志；用户 message 使用自有稳定语义。
3. 不翻译 provider 协议字段，不把 API key、base URL 凭据、请求体放入参数。
4. Agent 内部英文 `wireText` 与 en-US 资源对拍；REST / SSE 同异常按请求语言渲染。
5. 厂商测试中原英文断言优先改为 key + en-US 渲染断言，不再只调用 `getMessage()` 判断业务身份。

### B9：mcp（110）

1. 处理 service、controller、repository、adapter 与 OAuth 流程。
2. `McpMetadataException.Kind`、refresh 上下文和 OAuth required 专用文案必须保留。
3. `details` 中的 OAuth 元数据、工具列表和协议字段不做翻译。
4. 审批、授权、连接变化、目录过大、无效工具等分别使用明确 key。
5. 后台 OAuth 刷新无请求 Locale 时使用 zh-CN 或保持内部英文诊断；若最终进入某个用户请求，必须在该请求边界按其 Locale 渲染。

### B10：datasource、channel、storage、websearch（124）

1. datasource 52：连接、同步、标签、凭据和第三方连接器。
2. channel 27：Embed、IM、回调及交互；第三方平台 ACK 原文不动。
3. storage 29：存储配置、连接、文件与 Provider。
4. websearch 16：Provider 配置、连接与查询。
5. 对凭据和连接错误做敏感参数审查；不能为了「保留信息」把 secret 放进七语种资源参数。
6. 外部回调无 Accept-Language 时不得向第三方平台返回平台不认识的本地化 ACK；只本地化本产品用户侧 API 响应。

### B11：其余域清零（95）

覆盖：

- agentmanagement 33
- initialization 39
- audit 7
- memory 7
- favorite 5
- config 4

B1 已迁移 customer 2，此处不得重复。完成后按域重新扫描，1,172 个基线创建点必须全部有「已迁移 / 明确排除」记录，且 BizException 业务创建点原则上不应再有排除；真正排除项仅限第 2 节非业务范围。

### B12：非 BizException 用户出口补齐

1. 将 B0 发现的认证 Filter、路由门禁、直接响应、Bean Validation 自定义文案逐项本地化。
2. Filter 不能简单抛 BizException 期待 `@RestControllerAdvice` 接管；应通过明确的错误响应写出器复用 renderer，并保持原信封。
3. 不改变认证顺序、权限判断、状态码和 CORS／安全头行为。
4. 保持 Tomcat 协议错误和标准 reason phrase 排除，记录测试依据。
5. 对所有用户错误出口做英文残留扫描；命中项按业务错误、内部诊断、协议排除三桶分类，而不是一律删除英文。

### B13：删除旧 API、翻译校对与最终验收

1. 删除迁移期纯文案 API，将 `*I18n` 机械正名为最终 API；编译器必须证明无旧调用残留。
2. 启动或测试时验证全部资源可加载，七语种 key 和占位符一致。
3. 机器翻译只生成初稿。zh-CN 与 en-US 先校对，再校对 zh-HK、es-ES、pt-BR、ru-RU、th-TH；术语、变量、标点、语序和敏感表述均需检查。
4. Agent 不得把机器翻译标记为「人工校对完成」。工程验收与发布验收分开：
   - **工程完成**：代码、资源、测试、七语种草稿齐全。
   - **发布完成**：人工校对签字完成。
5. 最终全量验证并更新 HANDOFF；如有尚未校对语种，只能交付工程完成状态，不能宣称蓝图验收全部完成。

## 7. 金片、OpenAPI 与测试纪律

### 7.1 金片不得全量盲刷

每个涉及文案的批次严格执行：

1. 改前跑相关测试，记录原基线。
2. 改后在 `contract.refresh=false` 下运行，收集真实差异。
3. 逐文件确认只有预期的 `message`、字段级校验文案或 SSE 错误文本变化；code、status、details、事件类型和事件顺序均不变。
4. 只对已审查的域测试运行 `-Dcontract.refresh=true`，禁止执行全量 `mvn -Dcontract.refresh=true clean verify`。
5. 审查 `git diff` 中每份金片；提交说明列出重录文件数和代表性差异。
6. 新增 en-US 显式请求测试锁住原英文，新增无头请求测试锁住 zh-CN，避免测试只能靠大量重录后失去旧行为锚点。

动态上游原文改为通用文案属于**有意的错误语义收紧**，必须在批次记录中单独列出，不能混在普通翻译 diff 中。

### 7.2 必增测试

至少包括：

- 七语种逐key完整性和占位符一致性。
- 七语种各一条真实 REST 错误响应，不只测试 properties 文件。
- 无头、非法头、q 权重、别名、不支持语言、系统 Locale 干扰。
- 参数含撇号、双引号、Unicode、数字和空值时的格式化。
- 缺 key 在测试中失败；生产防御分支不泄漏 key。
- 数值错误码、HTTP 状态、响应信封和 details 不变。
- SSE 虚拟线程 Locale 捕获、清理、连续请求隔离、包装异常、非 Biz 异常。
- Agent 内部英文诊断不受请求 Locale 影响。
- 后台任务默认 zh-CN，不继承前一任务语言。
- OpenAPI schema 无结构漂移；若快照只剩描述或示例变化，也须逐条说明。

### 7.3 每批闸门

```bash
mvn -B clean verify
bash scripts/run-guards.sh
```

前端虽原则上无需改代码，但至少在 B1、B2、B6、B12、B13 以及任何触及请求层的批次执行：

```bash
cd frontend
npm test
npm run type-check
npm run check-i18n
npm run scan-i18n-gaps
```

记录真实命令、退出码、测试数和守卫数。不得复制历史 HANDOFF 的通过数字充当本批结果。

## 8. 防回流守卫

建议新增两类检查，而不是只依赖一次人工扫描：

1. **Java 资源测试**：加载全部 bundle，验证 key、占位符、重复项、默认回落和真实 MessageSource 渲染。
2. **源码守卫**：沿用当前 `scripts/run-guards.sh` 体系，检查旧纯文案异常 API、可疑 `*I18n(e.getMessage())`、未登记英文错误出口和临时 `*I18n` 名称残留。

源码守卫必须配红态探针：故意加入一处旧写法时确实失败，还原后复绿。扫描应排除注释和 testFixtures，但主码中的排除项必须有明确清单，不允许宽泛忽略整个域。

如果后续整体架构已把源码规则迁入 Java 测试，可将第二项改成等价 Java 测试；本任务不为此单独重写仓库守卫体系。

## 9. 回滚策略

- B0 纯清单和测试骨架可独立 revert。
- B1 是增量能力，revert 后未迁移业务完全回到旧行为。
- B2～B12 每域一个提交；某域译文或映射出错只 revert 该域，不影响其他域。
- 单条译文错误优先只修资源文件，不改业务代码，不需要数据库回滚。
- B13 旧 API 删除独立提交；若发现漏迁，revert B13 可暂时恢复兼容层，再补漏，不能紧急重新引入随意硬编码。
- 无数据库迁移、无历史数据重写、无缓存失效负担。回滚只影响之后产生的响应语言，历史已落库错误文本保持原样。

## 10. 风险与禁止事项

| 风险 | 防止方式 |
|---|---|
| 把 650 当当前真值，漏掉后来新增的创建点 | 以 B0 重新扫描为准，当前基线是 1,172 |
| 1,172 处被机械变成 1,172 个低质量 key | 按业务语义去重，保留现有码，逐域审查 |
| `getMessage()` 同时承担业务身份 | 使用 Kind / Reason，禁止英文文本分支 |
| 异步 SSE 仍显示默认语言或串语言 | 显式捕获、设置、finally 清理和并发测试 |
| 缺 key 静默显示 key 或系统语言 | 关系统回落，完整性测试 + 安全通用兜底 |
| 金片盲刷掩盖 code / details / SSE 变化 | 先 diff、后定向重录、逐文件审查 |
| 翻译时泄露 secret 或上游敏感正文 | 参数白名单和日志／用户文案分离 |
| MessageFormat 单引号、复数或语序错误 | 真实格式化测试 + 人工校对 |
| 为清理英文而修改第三方协议或 Tomcat 文本 | 第 2 节排除清单 + 协议金片 |
| Agent 把机器翻译称为人工完成 | 工程完成 / 发布完成双状态 |

此外禁止：

- 在本任务中顺带改 API URL、rawBody、Ops/Support 命名、租户隔离或前端目录。
- 修改与本任务无关的未提交文件，或用 `git reset --hard`、`git checkout --` 清理他人工作。
- 为了省事一次性重写所有异常并只保留一个泛化错误码。
- 以「测试通过」替代译文人工校对。

## 11. 执行记录要求

每批完成后在本文追加或更新实施台账，并在 `docs/internal/HANDOFF.md` 批次记录中写明：

- 批次、提交 hash、域和实际创建点数。
- 新增／复用 key 数，累计已迁移数与剩余数。
- A～F 动态文案分类数及需要后续决策的项目。
- 定向测试、全量测试、守卫、前端闸门的真实结果。
- 金片重录数量、OpenAPI 是否变化、SSE 是否实测。
- 回滚点和遗留问题。

最终报告必须分别给出：

1. 工程迁移覆盖率。
2. 七语种资源完整性。
3. REST / SSE / Filter / Validation 出口覆盖情况。
4. 人工校对状态。
5. 仍有英文的清单及其属于内部诊断、上游协议还是遗漏。

## 12. 最终验收清单

### 12.1 结构与代码

- [ ] 主码所有业务 `BizException` 都有数值 code、i18n key 和必要的不可变参数。
- [ ] 旧纯文案异常 API 与迁移期 `*I18n` 临时命名已删除。
- [ ] 不存在把 `e.getMessage()` 直接当 key 的调用。
- [ ] 不存在通过英文 message 判断业务类型的新增逻辑。
- [ ] 业务 Service / Provider 未注入请求 MessageSource，渲染集中在边界。
- [ ] 未引入客户偏好、Redis 热刷新或语言字段进 VO。

### 12.2 语言与资源

- [ ] 七个逻辑语种完整，zh-CN 基包 + 六个覆盖包无重复 key、空值和孤立 key。
- [ ] 七语种占位符集合一致，实际 MessageSource 格式化通过。
- [ ] 无请求头、非法头和不支持语言均回落 zh-CN，不受服务器默认 Locale 影响。
- [ ] 机器初稿与人工校对状态被如实区分。

### 12.3 行为与契约

- [ ] 既有数值错误码、HTTP 状态、响应信封和 details 无非预期变化。
- [ ] REST 与 SSE 都按请求语言返回，SSE 事件结构、前缀和完成顺序不变。
- [ ] Agent 内部诊断保持英文确定性，不串用请求语言。
- [ ] 认证 Filter、Validation 等直接出口已覆盖或有协议级排除证据。
- [ ] OpenAPI 无结构漂移，金片差异均经逐项审查。
- [ ] 全量 Maven、守卫和相关前端闸门真实通过，测试数无 unexplained 减少。

只有以上工程项和人工校对均完成，才能宣称蓝图「所有业务异常带错误码与 i18n key，messages 覆盖七语种，译文经人工校对」的验收项完成。
