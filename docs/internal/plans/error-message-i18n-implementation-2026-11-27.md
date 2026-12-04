# 后端错误码与错误文案 i18n 分批实施方案

> 日期：2026-11-27  
> 修订：v2（业务码为文案主键；默认回落 en-US；旧码集中切换）  
> 状态：待实施  
> 执行者：独立实施 Agent  
> 蓝图依据：`architecture-blueprint.md` 5.3、5.6 第 3 条、7 验收第 4 条；`plans/2026-11-10-rebuild-00-roadmap.md` 3.3、3.4、3.6  
> 范围：后端业务错误码、业务异常、框架异常、REST / SSE 错误出口、七种语言文案资源及仓内客户端错误码切换  
> 已确认偏离：原 roadmap 3.6 与总蓝图 5.6 的默认回落为 zh-CN；本方案经产品决策改为 **en-US**。B0 必须同步受影响蓝图或登记正式偏离，避免其他 Agent 继续按旧口径实施。  
> 重要说明：本文按 2026-11-27 当前代码重新盘点，不沿用蓝图中的 650 处旧快照。本文是独立执行方案，不依赖讨论上下文。

## 1. 目标

1. 每个业务错误场景由唯一、稳定的十位业务错误码表达；文案 key 确定性地派生为 `code_<错误码>`。
2. 业务异常在系统内部携带「业务码 + 参数 + details + HTTP 语义」，不再把最终展示文案硬编码为 Java 英文字符串。
3. 在错误离开系统的边界，由 Spring `MessageSource` 按请求语言渲染；业务 Service、Repository、模型 Provider 不自行解析请求头。
4. 第一阶段语言取值顺序固定为：有效且受支持的 `Accept-Language` → `en-US`。不实现客户偏好，不让 `RAGAGENT_LANGUAGE` 改变错误响应语言。
5. 覆盖前端现有七语种：`zh-CN`、`zh-HK`、`en-US`、`es-ES`、`pt-BR`、`ru-RU`、`th-TH`。
6. REST 与 SSE 使用同一业务码、文案目录和参数语义；日志、模型内部诊断可以继续使用英文，但不能绕过用户侧本地化出口。
7. 迁移期保持既有对外响应码，避免翻译与客户端码切换互相放大风险；全部仓内消费者就绪后，在一个独立批次统一切换为十位业务码。
8. 保持 HTTP 状态、响应信封、`details` 结构和 SSE 事件结构稳定；所有文案与响应码差异必须经过显式契约审查。
9. 建立可持续守卫：重复码、未注册码、缺文案、七语种不对齐、占位符不对齐、重新引入纯文案异常，都必须在 CI 中失败。

## 2. 非目标与明确排除项

本任务不做以下事情：

- 不实现【第二阶段】客户偏好优先、欢迎语／开场白多语言编辑、一键 LLM 翻译。
- 不改变 prompt 语言、知识库主语言、检索分析器或 `RequestLanguages` 对 prompt 的既有环境变量优先级。
- 不重构前端 i18n 目录；只调整默认语言一致性、错误码分支和必要测试。
- 不翻译日志、metrics 标签、异常类名、模型工具名、provider 请求／响应协议、MCP OAuth 协议字段、IM 平台 ACK。
- 不翻译 Tomcat 在 HTTP 解析阶段产生的协议文本，例如 `400 Bad Request`、`404 page not found`；这些不是业务异常。
- 不把上游供应商任意异常原文交给机器翻译，也不把密钥、令牌、密码、完整连接串或个人敏感信息放入文案参数。
- 不把 1,172 个异常创建点机械变成 1,172 个业务码；相同业务场景必须复用码。
- 不长期维护两套公开业务码，不在响应中永久增加 `legacyCode`、`businessCode` 或 `messageKey` 字段。
- 不做数据库迁移，不批量改写历史已落库的英文错误文本，不做 Redis／Nacos 热刷新。

## 3. 当前事实与实施基线

### 3.1 当前基础设施

已核实：

- 后端没有 `messages*.properties`，没有业务错误 `MessageSource` 渲染体系。
- `backend/framework/src/main/java/com/ragagent/framework/error/AppError.java` 当前只保存最终 `message`。
- `backend/framework/src/main/java/com/ragagent/framework/error/BizException.java` 同时提供构造器和静态工厂；`wireText` 还服务 Agent 工具与 SSE。
- `backend/framework/src/main/java/com/ragagent/framework/error/ErrorCode.java` 是少量通用码和专用码的全局枚举；大量不同业务场景共用 1000 等通用码。
- `GlobalExceptionHandler` 除 `BizException` 外，还直接包含参数校验、400、405、500 等硬编码文案。
- `QaTurnExecutor` 在手工启动的虚拟线程中调用 `BizException.wireText`；普通请求线程的 Locale 不会自动可靠传入该线程。
- `GoldenContract` 支持 `-Dcontract.refresh=true` 重录，因此必须防止全量无差别重录掩盖非预期变化。
- 前端普通请求已在 `frontend/packages/request/src/http.ts` 写入 `Accept-Language`；SSE 已在 `frontend/packages/chat-kit/src/api/chat/streame.ts` 写入同一请求头。
- console 内建默认语言与 widget 的文案 fallback 已偏向 en-US，但共享请求和 widget 仍有 zh-CN 后援路径；默认英文必须做端到端一致性审查，不能只改后端。
- 前端已有按旧数值码分支的真实逻辑，例如 2200 / 2201；旧码切换不能当成后端私有重构。

### 3.2 当前 BizException 创建点实测

扫描范围仅为 `backend/*/src/main/java`，排除 `BizException.java` 自身、测试和 testFixtures。识别：

- `new BizException(...)`
- `BizException.badRequest / unauthorized / forbidden / notFound / conflict / internal / serviceUnavailable(...)`

当前共 **1,172 个创建表达式**：

| 类别 | 数量 | 实施含义 |
|---|---:|---|
| 纯字符串字面量 | 860 | 核对业务场景后分配或复用业务码 |
| 字符串拼接等动态文案 | 124 | 业务码 + 参数，不得把整句拼接结果作为 key |
| 变量、方法返回值、`getMessage()` 等表达式 | 184 | 逐条追溯来源，区分业务哨兵与上游诊断 |
| 常量 | 4 | 追溯常量定义与使用面后迁移 |
| **合计** | **1,172** | 不等于 1,172 个唯一业务码 |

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

完整数值集合为 348、170、154、110、71、59、52、39、33、29、27、18、16、13、8、7、7、5、4、2，总和必须等于 1,172。

### 3.3 不能机械替换的典型位置

- `TenantRbacException` 的 `Kind` 与英文 message 同时承担身份和文案职责，部分 controller 还按端点重映射。必须保留 `Kind`，根据端点语义分配业务码，禁止根据英文文本反推。
- `McpMetadataException` 同样按 `Kind` 和 `refresh` 上下文改变 HTTP 文案；不同业务文案需要不同业务码，OAuth 的 `details` 与协议元数据不属于待翻译正文。
- `DuplicateKnowledgeException` 的旧码 2400 / 2401 和 `details.existingKnowledgeId` 是前端跳转契约。迁移期保留旧响应码，B14 才切换新码；details 永久保留。
- 分块预览的 2402 / 2403 及相应 details 不得被通用 BAD_REQUEST 替代；应分配独立 knowledge 业务码并登记旧码映射。
- `LoginResult.message()`、`SessionNotFoundException.getMessage()`、`ResourceModeException.getMessage()` 等表达式不能简单变成一个通用码；要在源头引入明确 Reason / Kind，或让原异常直接携带业务码。
- `VectorStoreController` 等位置直接暴露 Jackson / 上游 `getMessage()`。用户侧应改为稳定的本地化业务文案，原始异常留日志；若原 details 已是对外契约，则逐项审查后保留。
- Agent 内部 `wireText` 与用户 SSE 错误不是同一场景：前者可保持英文诊断，后者必须按请求 Locale 渲染。

## 4. 已拍板的技术设计

### 4.1 业务码结构、归属与注册

采用 roadmap 3.3 的十位结构：

```text
1 + 系统号 001 + 模块号 3 位 + 序号 3 位
```

模块号按蓝图执行：

| 模块号 | 归属 | 模块号 | 归属 |
|---|---|---|---|
| 001 | framework | 013 | agent（当前 agentmanagement） |
| 002 | tenant | 014 | mcp |
| 003 | auth | 015 | memory |
| 004 | system（含 initialization / config） | 016 | favorite |
| 005 | storage | 017 | channel |
| 006 | model | 018 | session |
| 007 | vectorstore | 019 | agenttools |
| 008 | websearch | 020 | model-runtime |
| 009 | audit | 021 | retrieval-engine |
| 010 | knowledge | 022 | agent-engine |
| 011 | wiki | 030～033 | customer / moderation / lead / handoff |
| 012 | datasource | | |

规则：

1. 每个业务场景一个码；同场景多个抛出点复用。一个旧通用码可对应多个新业务码。
2. 参数不同但业务场景相同，仍复用同一码和同一文案模板。
3. 业务码在各域 `api` 包的 `<Domain>Code` 枚举中定义；framework 通用错误使用 `FrameworkCode`。
4. 各域配置类启动时调用 `CodeCache.register`；重复数字码、重复注册冲突、非法模块段必须启动失败。
5. 序号只增不复用。废弃码保留枚举并标记 deprecated / retired，防止后续新场景复用旧语义。
6. 业务码不得根据 Java 类名自动生成，也不得在 controller 中散落数字字面量。
7. HTTP 状态继续独立表达传输语义；业务码表达具体业务原因。

### 4.2 对外契约：迁移期旧码，切换期新码

内部异常必须能派生 `code_<业务码>`，但**不新增 messageKey 到对外响应**。

保持 `{code,message,data}`、`{error:{code,message,details}}` 及 SSE `ErrorData` 形状不变，不长期增加第二个码字段。

采用集中式响应码策略：

- **B1～B13：兼容期。** 异常内部携带新十位业务码，同时保留旧响应码映射；REST 和 SSE 继续输出旧码，现有客户端行为不变。
- **B14：统一切换。** 仓内前端分支、OpenAPI 示例、金片与文档一次性改用新码；响应仍只有原 `code` 字段，只是值变为十位业务码。
- **B15：清理。** 删除旧响应码映射和旧全局 ErrorCode，不保留双码运行时分支。

旧码映射是迁移设施，不是长期架构。响应码选择必须集中在 ErrorResponseCodeMapper / writer，不允许各 controller 自行决定输出新码还是旧码。

如 B0 识别出仓库外开放 API 消费者，必须在 B14 前排定通知和迁移窗口；本方案不擅自发明查询参数、请求头或第二公开码字段。需要跨版本长期兼容时，应另立 API 版本化决策，不能静默延后本任务收尾。

### 4.3 文案资源与物理归属

按 roadmap 3.4 分成两组 basename：

```text
backend/framework/src/main/resources/i18n/
  messages.properties                 # 默认英文，framework 通用错误
  messages_en_US.properties           # 继承默认英文，可为空覆盖文件
  messages_zh_CN.properties
  messages_zh_HK.properties
  messages_es_ES.properties
  messages_pt_BR.properties
  messages_ru_RU.properties
  messages_th_TH.properties

backend/app/src/main/resources/i18n/
  app-messages.properties             # 默认英文，全部业务域错误
  app-messages_en_US.properties       # 继承默认英文，可为空覆盖文件
  app-messages_zh_CN.properties
  app-messages_zh_HK.properties
  app-messages_es_ES.properties
  app-messages_pt_BR.properties
  app-messages_ru_RU.properties
  app-messages_th_TH.properties
```

这是「默认英文文件 + 七语种文件」的蓝图形态。默认文件是 en-US 的唯一手写英文来源；`*_en_US.properties` 只作显式 locale 的继承入口，不重复复制整份英文，避免双源漂移。其他六个非默认语种必须覆盖全部业务码。

如果实施环境已经接入 furnace，使用 `gac.furnace.multilang.basenames=i18n/messages,i18n/app-messages`。当前仓库若没有 furnace，不得添加无效配置充数；使用 Spring 等价 basename 配置，并在偏离表记录配置前缀差异。

共同要求：

- UTF-8，`fallbackToSystemLocale = false`。
- 禁止 `useCodeAsDefaultMessage = true`。
- 两个 basename 中不允许出现重复业务码 key；由全局 CodeCache 和资源测试共同防止冲突。
- 文案随 jar 发布，不接数据库、Redis、Nacos，不做运行期热更新。

### 4.4 Locale 解析规则

在 Web 边界配置错误响应专用 Locale 解析，不复用 `RequestLanguages.localeFromRequest`，因为后者的环境变量优先级服务 prompt。

按标准 `Accept-Language` language-range 与 q 权重选择，而不是简单取第一个逗号前的标签。结果只可能落到七种支持语言或 `en-US`：

| 输入示例 | 期望 |
|---|---|
| 无头、空白、无法解析 | `en-US` |
| `zh-CN,zh;q=0.9` | `zh-CN` |
| `zh-HK` / `zh-Hant` | `zh-HK` |
| `en-US,en;q=0.8` / `en-GB` | `en-US` |
| `es-ES` / `es` | `es-ES` |
| `pt-BR` / `pt` | `pt-BR` |
| `ru-RU` / `ru` | `ru-RU` |
| `th-TH` / `th` | `th-TH` |
| 不支持的 `fr-FR` | `en-US` |
| 系统默认 Locale 为中文、请求无头 | 仍为 `en-US` |

具体别名映射集中在一个 ErrorLocaleResolver，不要把语言码加入请求 VO。前端首次访问、URL locale、宿主 locale、localStorage 和未注册 i18n 后援也要对齐此默认，但不能覆盖用户明确选择的 zh-CN 等语言。

### 4.5 异常模型：业务码派生 key

最终模型不再同时保存语义 key 和数值码。业务码是唯一来源：

```java
int businessCode = KnowledgeCode.KNOWLEDGE_BASE_NOT_FOUND.code();
String messageKey = "code_" + businessCode;
```

目标 AppError 只保存：

```text
businessCode / messageArgs / details / httpCode
```

`messageKey()` 是派生方法，不是可随意传入的第二套标识。最终 BizException 只接受带业务码的 AppError / DomainCode，不再接受最终展示字符串。

为避免一次性改 1,172 处，迁移期可以保留旧纯文案 API，并新增带业务码的临时工厂，例如 `of(Code, httpStatus, args...)`。旧 API 保持原行为，新 API 同时携带旧响应码映射。

```java
// 迁移前
throw new BizException(AppError.notFound("Knowledge base not found"));
throw BizException.badRequest("invalid model type: " + type);

// 迁移后：具体枚举名以 B0 场景清单为准
throw new BizException(AppError.of(KnowledgeCode.KNOWLEDGE_BASE_NOT_FOUND, 404));
throw new BizException(AppError.of(ModelCode.MODEL_TYPE_INVALID, 400, type));
```

参数使用不可变 List 或等价防御复制，只允许展示所需的字符串、数字、枚举稳定标识；禁止传 Entity、VO、异常对象或敏感配置。

收尾时删除纯文案旧构造器、旧静态工厂和旧响应码映射。最终代码不再出现 `notFoundI18n("error.xxx")` 这类语义 key API。

### 4.6 渲染边界

新增单一 ErrorMessageRenderer 接口及一个 MessageSource 实现（名称可微调，职责不得分裂）：

1. `render(AppError, Locale)`：给 GlobalExceptionHandler 使用，根据 `code_<businessCode>` 取文案。
2. `wireText(Throwable, Locale)`：给用户侧 SSE 使用，沿 cause 链寻找最近的 BizException，保留 `error code: N, error message: M` 前缀，只本地化 M。
3. 内部 Agent 工具／非请求诊断使用同一接口并显式传 en-US，不读取系统 Locale，也不读取请求线程状态。
4. B14 前，既有用户侧与内部 wireText 前缀中的 N 都继续输出旧响应码，日志可以同时记录新业务码；B14 再统一切换，避免模型工具金片在域迁移期提前漂移。

业务层只构造业务码和参数，不注入 MessageSource，不预先翻译，禁止双重渲染。Agent 引擎通过既有执行上下文／配置对象注入 ErrorMessageRenderer，不新建静态 MessageSource 持有器；QaTurnExecutor 优先经现有 SSE 协作者取得渲染能力，不继续叠加构造参数。

资源归属必须与模块测试解耦：app-messages 只在应用集成测试中加载。agent-engine、model-runtime 等底层模块的独立单元测试使用确定性 fake renderer，不因测试 classpath 没有 app 而退回 key 或伪造第二份英文资源。静态 `BizException.wireText(Throwable)` 只在迁移期兼容旧文案，所有调用面迁走后于 B15 删除。

缺 key 防御：

- 测试和启动校验中：缺 key 直接失败。
- 生产防御分支：记录带业务码的错误日志与指标，尝试默认英文同 key；若仍缺失，使用同 HTTP 语义的通用英文文案，绝不把 key、堆栈或系统默认语言文本返回给用户。
- 防御分支不能替代完整性测试，也不能被用来放行缺失资源。

### 4.7 REST、SSE 与后台任务

REST：

- GlobalExceptionHandler 在响应前调用 renderer，并通过统一响应码策略决定兼容期旧码或 B14 后新码。
- 迁移期旧异常没有业务码时保持原文；新异常必须走资源。
- 400 / 401 / 403 / 404 / 405 / 409 / 429 / 500 / 503 等通用错误使用 FrameworkCode。
- Bean Validation 标准约束按约束类型和参数渲染；不得继续通过匹配整段英文 defaultMessage 作为长期机制。

SSE：

- 在启动虚拟线程之前捕获请求 Locale。
- 用带 `try/finally` 的 LocaleScope.run(...) 或等价封装，在虚拟线程内设置并清理；不得只依赖普通 ThreadLocal 的自然传播。
- QaTurnExecutor 的 ErrorData.error 通过 `wireText(serviceErr, requestLocale)` 生成。
- 保持原事件类型、stage、错误码前缀、落库和完成事件顺序；B14 前前缀中的 N 仍为旧响应码。
- 非 BizException 的用户侧兜底返回本地化通用内部错误；原始异常只进日志。
- 后台任务没有请求语言时使用 en-US，不得继承上一个任务的 Locale。未来第二阶段才叠加客户偏好。

### 4.8 key 与参数规范

key 只有以下形式：

```properties
code_1001001001=...
code_1001010001=...
```

规则：

- key 由已注册业务码派生，禁止手写一个不对应枚举的数字 key。
- 不使用 Java 类名、行号、HTTP URL、语义英文短语或整句英文作为 key。
- 相同业务场景复用业务码；不同文案或不同客户端分支不得强行共用码。
- 资源文件按 key 字典序排列，禁止重复 key。
- 使用 `{0}`、`{1}` 占位符；七语种逻辑输出的占位符集合必须一致。
- 注意 MessageFormat 对单引号的特殊语义，必须有实际格式化测试。
- 不在文案中拼接用户可控 HTML；前端仍按纯文本展示。
- 初版 en-US 尽量逐字保留原英文，以降低契约 diff。语法优化和文案改写另批。

## 5. 动态文案与非字面量审计规则

184 个表达式和 124 个拼接是本任务真正的风险点。每一处必须归入以下一类：

| 类别 | 处理 |
|---|---|
| A. 自有固定业务语义 | 分配或复用业务码，保留 HTTP 状态，登记旧响应码 |
| B. 自有带参数业务语义 | 业务码 + 最小展示参数，如类型、ID、上限 |
| C. 领域哨兵／Result.message | 在源头增加 Reason / Kind / DomainCode；外层按明确枚举映射，不比较英文文本 |
| D. 上游或框架任意诊断 | 用户 message 改稳定业务码文案；原始诊断进日志，details 仅在既有契约明确允许时保留 |
| E. 非用户侧模型／工具诊断 | 可保留英文 wireText，但若同一异常进入 REST / SSE，用户出口仍必须本地化 |
| F. 协议或框架底层文本 | 记录排除理由，不强行翻译；排除范围限于第 2 节 |

不得出现以下伪完成：

- `BizException.badRequest(e.getMessage())` 直接改成携带任意字符串 key 的调用。
- 给所有相同旧码的场景只建一个新码，再在 Java 中传不同最终文案。
- 为消除扫描告警而全部映射为一个通用内部错误码。
- 在 controller 中按 `message.contains(...)` 选择业务码。
- 把上游异常原文作为 `{0}` 传给所有语言，然后宣称该条已翻译。

每批提交说明必须给出非字面量分类数；无法确认来源的项目保留在审计表，不得静默略过。

## 6. 分批实施步骤

每一批都是独立提交、独立回滚点。批次内先跑定向测试，再跑全量闸门；不得把多个域压成一个无法审查的大提交。

### B0：冻结基线、登记默认语言偏离与建立双清单（无行为变化）

1. 重新生成异常创建点清单：文件、行、域、调用形式、原文／表达式、旧码、HTTP 状态、是否进入 REST / SSE / 内部工具。
2. 核对当前总数；若前置提交已改变 1,172 的基线，记录差值和原因。
3. 为表达式、拼接、常量建立 A～F 分类；纯字面量按业务场景去重。
4. 建立第二份「旧码消费清单」：前端数值分支、开放接口使用、SSE 文本码、金片、测试、文档。已知 2200 / 2201、2400～2403 等必须优先登记。
5. 盘点 BizException 之外的认证 Filter、路由门禁、直接响应、Validation、SSE 和后台任务错误出口。
6. 将默认 en-US 的决策同步到 roadmap 3.6、总蓝图 5.6，或按仓库流程登记 deviations 并更新受影响后续计划。
7. 记录全量测试、守卫、前端测试和 OpenAPI 基线。
8. 建立七语种术语表与资源测试骨架，本批不迁移业务文案、不刷新金片。

验收：创建点清单和旧码消费清单都完整，分类总数对账一致；不得 reset、checkout 或顺手提交其他未提交改动。

### B1：业务码注册、双 MessageSource 与异常模型

1. 建立 CodeCache、DomainCode 公共接口、FrameworkCode 和启动重复注册检测。
2. 建立 framework / app 两组 i18n 资源、UTF-8 配置、ErrorLocaleResolver、ErrorMessageRenderer。
3. 为 AppError / BizException 增加业务码 + args + 旧响应码映射能力，旧 API 保持原行为。
4. 实现语言别名、q 权重、默认 en-US、不支持语言回落和关闭系统 Locale 回落。
5. 增加资源完整性测试：注册码必有 key、默认英文、七语种逻辑覆盖、占位符、空文案和非法 key。
6. 用 FrameworkCode 的一条测试错误做纵向验证，不迁移动业务域。

### B2：旧码兼容设施与 customer 纵向试点

1. 建立集中 ErrorResponseCodeMapper：内部新码，对外暂输出旧码；响应 JSON 不增加字段。
2. 建立旧码映射表和兼容测试，证明 REST / SSE 的 code 在 B14 前不变。
3. 迁移 customer 的 2 个创建点，建立 CustomerCode、七语种文案和真实 REST 测试。
4. 对每个试点断言：无头为 en-US、zh-CN 为中文、其余五语种可取文案，旧响应码、HTTP 状态和 body shape 不变。
5. 给出后续各域使用的映射表模板：

| 旧码 | 旧业务场景 | 新 DomainCode | 新十位码 | HTTP | 仓内消费者 | 金片 | 兼容验证 | 状态 |
|---|---|---|---|---:|---|---|---|---|

一个旧通用码对应多个新场景时必须拆成多行，禁止只写 `1000 → 新 BAD_REQUEST` 就结束。

### B3：框架错误、Validation、SSE 与前端默认语言一致性

1. 迁移 framework 的 13 个创建点和 GlobalExceptionHandler 自有通用文案。
2. 标准校验约束覆盖 NotBlank / NotNull / NotEmpty / Size / Min / Max / Pattern / 类型错误；保留字段名、换行连接、字典序和分页语义。
3. 自定义注解文案建立显式清单，不能仍靠整段中文或英文原样返回而漏检。
4. 实现 SSE Locale 捕获、虚拟线程设置与 finally 清理；迁移 QaTurnExecutor 用户错误出口。
5. 保留 BizException.wireText 对 Agent 内部诊断的英文兼容。
6. 对齐前端无有效语言信号时的默认 en-US，包括共享 activeLocale、widget 未识别 locale 和空浏览器语言后援；用户显式语言选择不变。
7. 测试普通 REST、SSE 错误帧、包装异常、非 Biz 异常、连续不同语言请求和线程复用后的语言隔离。

本批只允许通用错误、默认语言和对应 SSE 金片发生审查后的差异，不得改 SSE 帧结构或旧响应码。

### B4：auth / tenant / system 相关错误（170）

建议再分 B4a / B4b：

- B4a：登录、注册、会话、OIDC、账户与核心用户路径。
- B4b：租户、成员、邀请、API Key、系统管理与 TenantRbacException。

要求：

- 按 roadmap 模块号区分 tenant 002、auth 003、system 004，不因当前包都在 auth 下就全塞入一个枚举。
- LoginResult 等结果对象用 Reason / Kind 表达失败原因。
- TenantRbacException.Kind 保留；同一 Kind 在不同端点有不同文案时分配不同业务码。
- 401 / 403 / 404 / 409 不变，旧响应码在 B14 前不变。
- 登录、邀请、owner 保护、API key 角色限制等金片逐条对拍。

### B5：knowledge 管理、访问与 FAQ

覆盖 service/management、service/access、support/access、service/faq、相关 controller 和 domain guard。

- knowledge 使用 010；wiki 专属场景使用 011，避免模块归属混淆。
- 优先处理 KnowledgeBaseService、访问 Guard、FAQ 导入／查重等高频错误。
- 相同业务场景复用码，不同客户端动作或不同文案不得强行复用。
- FAQ 导入的行号、上限、重复项等参数保持顺序和 details 结构。

### B6：knowledge 分块、Wiki、索引与存储

覆盖 service/chunk、wiki、enrichment、index、storage、其余 knowledge 创建点。

- DuplicateKnowledgeException 建立新码与 2400 / 2401 旧码映射，保留 existingKnowledgeId。
- 2402 / 2403 建立专用新码映射，保留预览行为。
- WikiErrorMapper 依据异常类型 / Kind 映射，不从英文正文反推。
- 文档解析、OCR、向量写入等上游错误区分用户可操作原因与内部诊断。
- 完成后 knowledge 348 个基线创建点必须全部有去向。

### B7：session 全域与 SSE 残口（154）

- SessionNotFoundException、ResourceModeException 等使用明确 Reason / 类型映射。
- 附件解析、data URL、图片落库等动态错误不得泄漏原始 Java 异常文本。
- 普通消息、临时文档、stop / steer、知识问答、Agent 问答均验证。
- 再次扫描 session 内 BizException.wireText 与直接 setError，确保没有绕过 renderer 的用户出口。
- 保持停止、取消、断连、落库、重连语义及 B14 前旧响应码不变。

### B8：model、vectorstore、retrieval-engine（85）

1. 分别使用模块号 006、007、021。
2. 模型连接测试和向量库连接测试保留原成功／失败判定与 details 形状。
3. 配置 JSON 解析失败使用稳定业务码；原始 Jackson 路径仅在 details 契约允许时保留。
4. 检索引擎专用错误和 SSRF 指引不能被通用文案覆盖。
5. 为 2200 / 2201 等前端专用旧码建立明确新码映射，但本批不切换响应值。

### B9：model-runtime 与 Agent 内部诊断（71 个创建点）

1. 按 Provider 公共校验、Remote API、流式读取、各厂商配置分组迁移，model-runtime 使用模块号 020。
2. 上游 HTTP 状态、provider code、request ID 继续用于日志；用户 message 使用自有稳定语义。
3. 不翻译 provider 协议字段，不把 API key、base URL 凭据、请求体放入参数。
4. 将 ToolRegistry、ToolBatchExecutor、ActPhase、AgentEngine 等内部 wireText 调用改为经既有执行上下文注入 ErrorMessageRenderer；确需新增 agent-engine 业务错误时使用模块号 022。
5. 应用集成测试对拍真实 en-US 资源与 REST / SSE 本地化；底层模块单测使用 fake renderer，不依赖 app-messages。
6. 厂商测试改为 DomainCode + 渲染断言，不再只用 getMessage() 判断业务身份。

### B10：mcp（110）

1. 使用模块号 014，处理 service、controller、repository、adapter 与 OAuth 流程。
2. McpMetadataException.Kind、refresh 上下文和 OAuth required 专用文案必须保留。
3. details 中的 OAuth 元数据、工具列表和协议字段不做翻译。
4. 审批、授权、连接变化、目录过大、无效工具等分别使用明确业务码。
5. 后台 OAuth 刷新无请求 Locale 时使用 en-US 或保持内部英文诊断；进入用户请求时按请求 Locale 渲染。

### B11：datasource、channel、storage、websearch（124）

1. datasource 52：模块号 012，连接、同步、标签、凭据和第三方连接器。
2. channel 27：模块号 017，Embed、IM、回调及交互；第三方平台 ACK 原文不动。
3. storage 29：模块号 005，存储配置、连接、文件与 Provider。
4. websearch 16：模块号 008，Provider 配置、连接与查询。
5. 对凭据和连接错误做敏感参数审查。
6. 外部回调不得向第三方平台返回平台不认识的本地化 ACK；只本地化本产品用户侧 API 响应。

### B12：其余域清零（95）

覆盖 agentmanagement 33、initialization 39、audit 7、memory 7、favorite 5、config 4。

- agentmanagement 使用 agent 013。
- initialization / config 按语义使用 system 004。
- audit、memory、favorite 分别使用 009、015、016。
- B2 已迁移 customer 2，此处不得重复。

完成后按域重新扫描，1,172 个基线创建点必须全部有「已迁移 / 明确排除」记录；真正排除项仅限第 2 节非业务范围。

### B13：非 BizException 用户出口补齐

1. 将 B0 发现的认证 Filter、路由门禁、直接响应、Bean Validation 自定义文案逐项本地化并分配业务码。
2. Filter 不能简单抛 BizException 期待 RestControllerAdvice 接管；应通过明确错误响应写出器复用 renderer 和响应码策略。
3. 不改变认证顺序、权限判断、HTTP 状态、旧响应码和 CORS／安全头行为。
4. 保持 Tomcat 协议错误和标准 reason phrase 排除，记录测试依据。
5. 对所有用户错误出口做英文残留扫描，按业务错误、内部诊断、协议排除三桶分类。

### B14：对外十位业务码统一切换

这是独立契约切换批，不与新域文案迁移混合。

1. 确认 B0 旧码消费清单全部有负责人和处置，仓内前端不再依赖旧数值。
2. 将前端 2200 / 2201、2400～2403 等所有专用分支改为新 DomainCode 对应数字；通用旧码分支按实际场景处理。
3. ErrorResponseCodeMapper 从「输出旧码」切换为「输出新十位码」，不增加响应字段。
4. REST、SSE、Agent 内部 wireText 的错误码前缀、OpenAPI 示例、金片、接口文档和调试工具同批切换。
5. 先运行 contract.refresh=false 收集差异：本批允许 code 值变化，但 HTTP 状态、details、事件结构和 message 不得借此变化。
6. 定向重录已审查金片，并逐文件检查 diff。
7. 对仓外开放 API 消费者按 B0 确定的迁移窗口发布映射表和变更说明；未解决外部兼容阻断时，不得宣称本批可发布。
8. 完整执行前后端闸门和真实 REST / SSE 冒烟。

回滚必须同时 revert 后端响应码策略和仓内前端分支，避免只回滚一端。

### B15：删除旧设施、翻译校对与最终验收

1. 删除迁移期纯文案 API、旧全局 ErrorCode 和旧响应码映射；编译器与守卫证明无旧调用残留。
2. 启动或测试时验证全部 DomainCode 已注册，全部业务码可取得默认英文和七语种逻辑文案。
3. 机器翻译只生成初稿。先校对默认英文与 zh-CN，再校对 zh-HK、es-ES、pt-BR、ru-RU、th-TH。
4. Agent 不得把机器翻译标记为人工校对完成：
   - **工程完成**：代码、资源、测试、七语种草稿、响应码切换齐全。
   - **发布完成**：人工校对和外部消费者迁移均完成。
5. 最终全量验证并更新 HANDOFF；如有尚未校对语种，只能交付工程完成状态。

## 7. 金片、OpenAPI 与测试纪律

### 7.1 金片不得全量盲刷

B1～B13：

1. 改前跑相关测试，记录原基线。
2. 改后在 contract.refresh=false 下运行，收集真实差异。
3. 逐文件确认只有预期的 message、字段级校验文案或 SSE 错误文本变化；旧响应 code、HTTP 状态、details、事件类型和事件顺序均不变。
4. 只对已审查的域测试定向启用 contract.refresh，禁止全量盲刷。
5. 审查每份金片 diff；提交说明列出重录文件数和代表性差异。
6. 用显式 en-US 请求锁住原英文，用无头请求锁住默认英文。

B14 额外允许 code 值按已审查映射表变化，其他字段仍遵守上述纪律。动态上游原文改为通用文案属于有意的错误语义收紧，必须单独记录。

### 7.2 必增测试

至少包括：

- CodeCache 重复码、非法模块段、重复注册和未注册码测试。
- 每个 DomainCode 都能派生唯一 `code_<码>`，且默认英文非空。
- 七语种逻辑文案覆盖和占位符一致性；en-US 默认文件与显式 en-US locale 结果一致。
- 七语种各一条真实 REST 错误响应，不只测试 properties 文件。
- 无头、非法头、q 权重、别名、不支持语言、系统 Locale 干扰。
- 参数含撇号、双引号、Unicode、数字和空值时的格式化。
- 缺 key 在测试中失败；生产防御分支不泄漏 key。
- B14 前旧响应码不变；B14 后新码与映射表完全一致。
- HTTP 状态、响应信封和 details 不变。
- SSE 虚拟线程 Locale 捕获、清理、连续请求隔离、包装异常、非 Biz 异常。
- Agent 内部英文诊断不受请求 Locale 影响。
- 后台任务默认 en-US，不继承前一任务语言。
- OpenAPI 响应结构不增加第二码字段；B14 的示例和文档变化须逐条说明。

### 7.3 每批闸门

```bash
mvn -B clean verify
bash scripts/run-guards.sh
```

前端至少在 B2、B3、B7、B13、B14、B15 以及任何触及请求层／码分支的批次执行：

```bash
cd frontend
npm test
npm run type-check
npm run check-i18n
npm run scan-i18n-gaps
```

记录真实命令、退出码、测试数和守卫数。不得复制历史 HANDOFF 的通过数字充当本批结果。

## 8. 防回流守卫

建议新增三类检查：

1. **业务码注册测试**：重复码、模块段、未注册码、retired 码复用、DomainCode 与资源 key 一一对应。
2. **Java 资源测试**：两组 basename、默认英文、七语种逻辑覆盖、占位符和真实 MessageSource 渲染。
3. **源码守卫**：检查旧纯文案异常 API、任意语义 key、未注册数字码、未登记英文错误出口和旧响应码映射残留。

守卫必须配红态探针：故意加入一处旧写法或未注册码时确实失败，还原后复绿。扫描排除注释和 testFixtures，但主码排除项必须有明确清单，不允许宽泛忽略整个域。

## 9. 回滚策略

- B0 纯清单和测试骨架可独立 revert。
- B1～B2 是增量能力，revert 后未迁移业务回到旧行为。
- B3～B13 每域或每出口一个提交；某域译文或码映射出错只 revert 该批。
- 单条译文错误优先只修资源文件，不改业务代码，不需要数据库回滚。
- B14 是独立前后端契约切换提交；回滚必须两端一起，恢复旧响应码和旧前端分支。
- B15 旧设施删除独立提交；若发现漏迁，revert B15 恢复兼容层，再补漏。
- 无数据库迁移、无历史数据重写、无缓存失效负担。历史已落库错误文本保持原样。

## 10. 风险与禁止事项

| 风险 | 防止方式 |
|---|---|
| 把 650 当当前真值 | 以 B0 重新扫描为准，当前基线是 1,172 |
| 1,172 处被机械变成 1,172 个码 | 按业务场景去重 |
| 多个文案仍共用一个业务码 | `code_<码>` 一对一文案检查，不同场景拆码 |
| 新旧码同时散落，客户端行为随机 | 响应码集中映射，B14 单独切换 |
| 只改后端码导致前端分支失效 | B0 消费清单 + B14 前后端同批 |
| `getMessage()` 同时承担业务身份 | 使用 Kind / Reason / DomainCode |
| 默认英文被前端 zh-CN 后援抵销 | B3 做端到端默认语言一致性测试 |
| 异步 SSE 串语言 | 显式捕获、设置、finally 清理和并发测试 |
| 缺 key 静默显示 key 或系统语言 | 关系统回落，完整性测试 + 英文安全兜底 |
| 金片盲刷掩盖非预期变化 | 先 diff、后定向重录、逐文件审查 |
| 翻译泄露 secret 或上游敏感正文 | 参数白名单和日志／用户文案分离 |
| Agent 把机器翻译称为人工完成 | 工程完成 / 发布完成双状态 |

此外禁止：

- 在本任务中顺带改 API URL、rawBody、Ops/Support 命名、租户隔离或前端目录。
- 修改与本任务无关的未提交文件，或用 git reset --hard、git checkout -- 清理他人工作。
- 为省事一次性重写所有异常并只保留一个泛化错误码。
- 在响应中永久保留两套码，或把内部 i18n key 暴露给前端作为新分支依据。
- 以测试通过替代译文人工校对或外部消费者迁移。

## 11. 执行记录要求

### 11.0 实施台账

#### B0（2026-11-27，commit cfd073324）

- 基线核销：1,172 创建点**零漂移**（`scripts/tools/error-i18n-inventory.py`，inventory.tsv + `--check` 守卫；按域对账与 §3.2 完全一致；形态 literal 831/concat 125/expression 191/constant 25，与 §3.2 的 860/124/184/4 属口径差异——constant 按引用点计、wrapper 递归内层形态）。
- 双清单：旧码消费清单（前端运行时分支仅 5 组语义：2005/2200/2201/2300/2400-2401；金片 676 文件含数值码；SSE 文本码 7 处）+ 非 BizException 出口清单（Filter 直写 26、SSE 14、后台落库 12、Validation 自定义 56、5 个独立 `{"error":}` 写出原语），见 `docs/internal/plans/error-i18n-baseline/`。
- 偏离：D1 en-US 已同步蓝图 5.6-3 与 roadmap 3.6-4；D2 furnace 缺席改 Spring basename（roadmap 3.4-1 加注）。
- 交付：七语种术语表（workspace 口径）、16 个空 properties、结构测试骨架（framework 3 + app 2）、闸门基线 verify 5375/0/0/2 · guards 55/55 · 前端 837/0 · OpenAPI 308 路径 sha d0c23dcbf2dc6bb6。
- 无金片重录、无 OpenAPI 变化、无行为变化。

#### B1（2026-11-27，commit cdfc26c5e）

- 新增（framework）：`DomainCode` 接口、`CodeCache`（重复码/非法模块段/序号 000 启动失败；模块段 001-022/030-033）、`FrameworkCode`（模块 001，序号 001-011 ↔ 旧 1000-1010）、`ErrorResponseCodeMapper`（集中映射，HTTP 语义回落）、`ErrorMessageRenderer` 接口（error 包，纯 JDK）、`MessageSourceErrorRenderer` + `ErrorI18nConfig`（web/error 包——`framework/error` 是契约段只许纯 JDK，Spring 类不得入内，契约纯度守卫拦截后调整）、`ErrorLocaleResolver`（q 权重 + 别名 + 默认 en-US + 关系统回落）。
- AppError：6 参 record（+businessCode/messageArgs，四参构造兼容存量）；`of(DomainCode, httpStatus, args...)` 的 `code()` 存映射后对外响应码——既有写出路径零改动保持响应码不变。
- BizException：新增 `of()`；wire 前缀 N 仍为对外码。
- 资源：framework `i18n/messages*.properties` 11 码 × 7 语种 + en_US 继承入口；app `app-messages*` 仍为空骨架。
- 装配点登记：`ErrorI18nConfig` → module-internal（wiring-points.baseline.json + overview.md，26→27）。
- 新增测试：CodeCacheTest 10、ErrorLocaleResolverTest 7（语言表全行 + 系统 Locale 干扰）、FrameworkCodeRenderTest 10（七语种渲染/显式 en-US=默认文件/UTF-8/wire 前缀/未注册 fail-fast/纯文案绕过渲染）、结构测试升格。
- 守卫教训（已修复并全绿）：内联全限定名棘轮、主码注释禁批次号/日期戳与迁移叙事（现在时改写）、装配点三处一致（类名须 `*Config`/`*Wiring` 后缀——`ErrorI18nConfiguration` 更名 `ErrorI18nConfig`）、契约段纯度（error 包不许 Spring）、模块/包映射重生成。
- 闸门：framework 190/0；app 定向绿。
- 待后续：占位符/撇号 MessageFormat 实测随首个带参业务码落地；业务域注册模式由 B2 试点定型。

#### B2（2026-11-27，commit b6e023696）

- GlobalExceptionHandler 注入 renderer+resolver：业务码错误在边界按请求语言渲染；对外 code 字段/HTTP 状态/信封形态零变化。ErrorCodeWiring 组合根集中注册全部业务域枚举（偏离 §4.1.4 的各域配置类，登记 composition-root）。
- CustomerCode（模块 030）2 码试点：REQUEST_BODY_INVALID(1001030001)/CUSTOMER_NOT_FOUND(1001030002)；controller 2 创建点迁移；app-messages 2 码 × 7 语种（en 逐字保留原文）。
- CustomerAdminErrorContractTest（standalone MockMvc + 真实 advice 链 + 真实资源）：无头 en-US/七语种/信封逐字节不变/wire 前缀 1003 不变/语言隔离。
- 映射账本 code-mapping.md（framework 11 行 + customer 2 行 + 无消费者码段备案）。
- 试点教训：十位码拼装=1+001+模块3位+序号3位（1001030001，非首行数字段拼接）；standalone 测试需显式 CodeCache.register；setMessageConverters 覆盖默认转换器会断错误体写出。
- 闸门：全量 verify 4744/0/0/0 · guards 55/55 · 前端四件套（test 837/0 · type-check · check-i18n · scan-i18n-gaps）全绿。

#### B3（2026-11-27）

- FrameworkCode 扩至 30 码（012-030：请求体/校验约束族/分页/URL 抓取/文件上限/JSON 体/API-Key scope 族）；VALIDATION 的对外映射修正为 1000（旧 handler 校验 headline 实为 1000，非 1010——1010 留给 AppError.validation() 存量抛点，B4+ 各域处置）。
- GlobalExceptionHandler 全分支迁移：missing-param/bind/method-validation/type-mismatch/not-readable/405/500 → FrameworkCode；标准约束按语言渲染，自定义注解 message 透传（56 处显式清单在 B0 出口清单 §4，随 B4-B12 域批次迁移）；LocalizedText details 边界展开（NonNullRequestBodyAdvice 等无请求上下文构造点）。
- framework 13 创建点全迁：UrlBytesFetcher 3（上游诊断进日志）、TenantAPIKeyScope 5→3 码、JsonBodies 3、NonNullRequestBodyAdvice 2（en-US 文案逐字保留金片钉住的原文，如 JSON_EMPTY_BODY="No content to map due to end-of-input"、405="Method Not Allowed"）。
- SSE Locale：QaSseOrchestrator 经 optional setter 注入 renderer+resolver（构造器保持 7 参——构造器预算棘轮禁新增 ≥8 参形态）；resolveErrorLocale 在请求线程捕获（RequestContextHolder），虚拟线程显式闭包捕获 Locale 传参，无 ThreadLocal 泄漏面（偏离 §4.7 的 LocaleScope 字面方案，等价封装）；QaTurnExecutor 用户错误出口切 sseOrchestrator.wireText。
- 前端默认语言对齐 en-US：widget normalizeEmbedLocale/resolveBrowserEmbedLocale 兜底、shared-utils activeLocale 后援、console 已是 BUILT_IN_DEFAULT=en-US；用户显式选择不受影响（embedLocale/embedLocalePersistence 测试同步）。
- 金片审查重录（§7.1 纪律）：81 个契约金片 message/handler 细节文案按新契约刷新，code=1000/HTTP/结构逐字节不变；**自定义注解文案（如 mode: 必须为 append 或 replace、ids: 不能为空）保持中文透传不迁移**（B5+ 域批次）；domain 自抛中文（faq-list-bigsize 的 分页参数不合法、system parser-check）保持原样（未迁移域的行为，B4-B6 处置）。教训：GoldenContract.refresh 走 surefire systemPropertyVariables 只对 GoldenContract 类生效，自有 assertGolden 类金片用脚本按「actual=活契约」收敛；内容匹配回写必须族内限定，否则内联断言的期望会污染同名金片（cprev/kg/ks 系列被回写过一次，已按具名 actual 修正）。
- 新增测试：GlobalExceptionHandlerLanguageTest 6（校验 headline/details 双语、LocalizedText 展开、405 金片钉住原文、连续请求语言隔离、存量错误绕过渲染）；ValidationContractTest 改为 en-US 默认 + 显式 zh-CN 对照；TenantAPIKeyDomainTest 4 处文本钉→业务码钉。
- 闸门：framework 190/0（+Language 6）；app 全量回归中金片收敛后全绿；前端 test 837/0 + type-check 绿。

#### B4a（进行中）

- AuthCode（模块 003）48 码落盘：登录 3 / 参数族 3 / 注册族 7 + 密码策略 4（按端点拆码：注册面旧码 1010、管理面 1000）/ auto-setup 3 / 邀请族 5（含 410）/ 认证头与令牌族 8 / 改密 4 / OIDC 3 / 管理员用户管理 4；app-messages 50 键 × 7 语种（en 逐字保留原英文 → **auth 面金片零漂移**）。
- 源头化：LoginResult.Reason（3 值）、UserService.RegistrationException.Kind（7 值 + args 支持）；controller 按 Kind/Reason 映射业务码，message 仅日志。AuthRequestValidator.invalidParams/parseBody 收 DomainCode（validator 单点在 inventory 遮蔽的 15 个端点级文案同步收编）。
- 创建点迁移 40 点（AuthController 23 / AuthSessionController 15 族 / AuthOidcController 3 / AuthAccountService 2 / AdminUserAdapter 5 / validator 1）。
- 清单口径升级：`BizException.of(` 纳入扫描（form=of，迁移标记）；对账 1172→1169：净 -3 = 密码策略/注册异常/用户上下文三组同场景双抛点收敛为共享助手（各 2→1），61 点已呈 of 形态。
- 教训：模块段拼装（1+001+**003**+序号）与 customer（030）同形键冲突由 CodeCache 启动重复注册兜住（fail-fast 按设计触发）；多语种批量写资源时字段索引错位（en 串进 zh 文件）被 AppMessagesStructureTest parity + AuthContractTest 实测拦截——七语种写入后必须跑结构测试+单语断言。
- 闸门：auth 面测试 64/64 绿（OIDC 4/Auth 10/Register 8/W5a 1/APIKey 22/System 19）；全量 verify/守卫见提交说明。

#### B4b（2026-11-27，commit 3c3f6b6cf）

- TenantCode（模块 002）74 码：RBAC Kind 码 10（as* 按 Kind 映射，未登记 Kind 旧文案直通）+ 成员/邀请/配置/建区/区管理端点族；SystemCode（模块 004）21 码（含管理员重置密码策略 2 码、settings/任务队列/DocReader 探测面）；AuthCode 追加 19 码（049-067：API-Key 管理 11 + API-Principal 8）。合计 114 新码 × 7 语种。
- 源头化：TenantRbacException.as* 按 Kind 映射；TenantRequestValidator.invalidParams/bindBody、TenantConfigurationService.updateFailed、TenantManagementService.loadTenantOr500 收 DomainCode。
- 迁移创建点 ~130（TenantMember 21/TenantConfiguration 21/TenantInvitation 14/TenantAPIPrincipal 14/TenantCreation 7/TenantManagement 5/apikey 12/TenantRbac as* 4/读服务 6/validators 等）。
- 金片：sys-reconnect 系 3 文件按新契约刷新（保持存量 error 信封形）；w5a-tenant 系经 mapper 补注册后零漂移；SystemContractTest 内联钉 4 处更新（addr/SSRF/parserCheck EN）。
- 教训：ErrorCodeWiring 注册枚举必须同时注册 ErrorResponseCodeMapper——漏注册时所有码回落 HTTP 语义码（TenantCode 全族 1007/1000 误码被金片当场拦下）；刷新金片前必须先看原文件信封形（error 外壳 vs code 外壳），shape 错改会被契约同步守卫拦下。
- pending：SystemAdminController settings 三处动态文案（unknown setting key 等）待 SystemSettingService 哨兵化。
- 清单：1174 行 / of:178；闸门：verify 4750/0/0/0 · guards 55/55 · 前端 837/0 + type-check。B4 全域收官（auth 170 点全清：AuthCode 67 + TenantCode 74 + SystemCode 21）。

#### B5（2026-11-27）

- KnowledgeCode（模块 010）140 码落盘：知识库/文档任务/文件夹/标签/批量守卫/FAQ 条目与重复校验/FAQ 导入/文件代理/字段级详情。app-messages 七语种各 +140 键（164→304 键，`code_1001010xxx`）。
- 迁移 206 个创建点：KnowledgeBaseService 19、KnowledgeTagService 17、FaqGuard 16、KnowledgeFolderService 13、KnowledgeRouteGuards 12、FaqEntryCommandService 12、KnowledgeFileService 10、KnowledgeCloneService 9（含 7 个原 `IllegalArgumentException` 兼容性校验改为 BizException）、FaqDuplicateChecker 9、KnowledgeController 8、FaqImportService 8、FaqController 7、FaqEntryQueryService 5、KnowledgeTagBatchService 4、KnowledgeService/KnowledgeParseService/KnowledgeBaseFileProxyController 各 3、KnowledgeAccessService/Faq* 各 2、KnowledgeTagController/KnowledgeAccessGuard 各 1、KnowledgeOperationsController 24、KnowledgeBaseController 20。
- 对外码保持：2200/2201 显式登记；`AppError.validation` 来源逐码登记 1010；「标签 {0} 不存在」批量面 400 与 FaqGuard 面 404 拆两码；`knowledge not found`（批量写面）与 `Knowledge not found`（守卫面）拆两码保字节。
- 源头化：`ResourceModeException`/`PublicModeForbiddenException` 按异常类型映射（不再读 message）；克隆/搬移兼容性四码直接抛 BizException，controller try/catch 删除；分页详情经 `LocalizedText` + 4 个详情码渲染。
- 坑位：`MessageFormat` 数字千分位再次命中（标签 id 960999→960,999，改 `String.valueOf`）；金片按族重录并逐文件语义 diff（message-only，信封/码/详情形状不变）。
- 闸门：verify **5415/0/0/2**（framework 196 · model-runtime 333〔跳 1〕· retrieval-engine 328〔跳 1〕· agent-engine 158 · app 4400）· guards **55/55** · 金片签名 1366 未动 · OpenAPI 无变化。B4 记录的 4750 系误记（B0 的 5375 + B1~B5 新增 40 = 5415，已在 HANDOFF 修正）。

#### B6（2026-11-27）

- **KnowledgeCode 追加 65 码（0141-0205）+ 新建 WikiCode 27 码（模块 011）**：分块读写/访问守卫/编辑与回滚/生成问题/向量索引/摘要/存储/配置解析/分块预览；wiki 页面与修订/文件夹/请求体/维护/图谱统计/KB 访问。合计 92 码 × 7 语种（app 资源 304→396 键）。
- 迁移 143 个基线创建点：`ChunkController` 21、`ChunkQuestionService` 26、`WikiPageController` 22、`ChunkController` 之外的分块访问 17、`KnowledgeSummaryService` 14、`ChunkVectorIndexer` 7、`ChunkEditService` 4、`WikiKbAccessGuard` 6、`WikiStatsController` 5、`WikiRequestBinder` 4、`WikiFolderController` 4、`WikiMaintenanceController` 3、`WikiErrorMapper` 3、`LocalStorageService` 3、`TenantFileStorage` 2、`KnowledgeBaseConfigCodec` 1、`ChunkerPreviewController` 5。knowledge 域 353 行基线 → 359 行且 **0 个非 `of`**（净 +6：编辑面 4 个 `IllegalStateException` 源头化、`WikiErrorMapper` 助手 +2、摘要上游异常收敛 +1、生成问题嵌套双抛点合一 -1）。
- 旧码映射：2400/2401 → `KNOWLEDGE_DUPLICATE_FILE/URL`（`DuplicateKnowledgeException` 改收 `DomainCode`，`details.existingKnowledgeId` 保留）；2402/2403 → `CHUNKER_PREVIEW_TOO_LARGE/TIMEOUT`（413/504 与 details 保持）；分页 1000 → `PAGINATION_INVALID` + `DETAIL_FIELD_*` 延迟渲染；编辑面 500/1007 四码。
- 源头化：`WikiErrorMapper.mapFolderError` 按异常类型映射、未知异常 500 稳定文案（诊断进日志）；`WikiRequestBinder` 解析失败不再回显 Jackson 正文；生成问题/摘要链路的上游 `BizException` 已带码则透传、未带码收敛为稳定码。
- 测试与金片：新增 `KnowledgeChunkErrorI18nContractTest` 4（七语种/2402 专用码/wire 前缀）与 `WikiErrorMapperTest` 3（类型映射/透传）；金片 message-only 重录 5 个（`chunk-list-badpage/badsize`、`chunk-q-delete{,-created,-none}`），信封/码/HTTP 逐字节不变；内联断言更新 8 个测试类（服务测试改业务码钉）。
- 闸门：verify **5422/0/0/2**（framework 196 · model-runtime 333〔跳 1〕· retrieval-engine 328〔跳 1〕· agent-engine 158 · app 4407）· guards **55/55** · inventory **TOTAL 1184 / of 529** · 前端未动。
- pending（留档）：`KnowledgeSummaryService` 的 "model not found" 仍按模型运行时诊断串分支，待 B9 提供 Reason 后改类型映射；`SystemAdminController` settings 三处动态文案仍待 `SystemSettingService` 哨兵化。

#### B7（2026-11-27）

- **SessionCode 101 码（模块 018）**：会话与消息、产物下载、续传流、停止、steer 队列、临时附件、QA 解析、标题生成、消息建议、资源 URL 模式、分页详情。资源 396→497 键 × 7 语种。
- 迁移 154 个基线创建点（源头化后 session 域清单 169 行 / `of` 167，余 2 行见分类备注）：`SessionController` 33、`SteerController` 26、`TemporaryDocumentController` 18、`QaRequestParser` 17、`SessionService` 12、`SessionStreamController` 10、`SessionStopService` 8、`MessageSuggestionRequestService` 7、`MessageHistoryService` 6、`QaTurnExecutor` 4、`QaRequestBinder` 4、`MessageController` 3、`KnowledgeQaController` 3、`SessionKnowledgeQaService`/`QaEntryRunner`/`EmbedSessionAdapter` 各 1。
- 源头化与去文本化：`SessionStopService` 的 8 处 `AppError.ofHttpStatus` 全部改业务码；`MessageSuggestionRequestService` 删除英文子串分派（建议服务 5 处 `IllegalArgumentException` 改业务码）；`TemporaryDocumentService` 5 处校验与建行失败改码/稳定文案；管线错误与 Jackson/data URL/模型运行时诊断只进日志；`MessageFormat` 单引号按 `''{0}''` 转义。
- 对外码保持：会话/消息 1003、产物 1003、steer 409/503、停止 400/401/403/404/500、附件 404/500 均不变；`session-list-viewer-api` 从嵌套前缀改为纯业务文案（500/1007 不变）。
- 金片 message-only 重录 9 个：`session-list-page-abc/neg/size-over/size-abc`、`session-list-viewer-api`、`msg-load-before-bad`、`st-post-bad-json`、`qa46d-kse-bad-json`、`qa46d-kse-unknown-kb`；信封/码/HTTP 不变。
- 新增 `SessionErrorI18nContractTest` 4（七语种会话 404/停止参数/分页详情/wire 前缀），并更新 5 个测试类的断言口径（服务/绑定测试改钉业务码）。
- 闸门：verify **5426/0/0/2**（framework 196 · model-runtime 333〔跳 1〕· retrieval-engine 328〔跳 1〕· agent-engine 158 · app 4411）· guards **55/55**。
- 分类备注：`SteerController` 的读事件助手以参数收业务码，清单按首参形态记 `expression` 2 行（均已带码）。`SessionStreamController` 的两处防御性 404 仍手写 `{"error":…}`（形状固定、正常流程不可达），留档不改形状。

#### B9（2026-11-27）

- **ModelRuntimeCode 18 码（模块 020）**：25 个厂商的配置校验按场景归一为 8 码（`API_KEY_REQUIRED` / `MODEL_NAME_REQUIRED` / `BASE_URL_REQUIRED` / Azure 两码 / `MODEL_NIL` / `CHAT_CONFIG_REQUIRED` / `CHAT_SOURCE_UNSUPPORTED`，厂商展示名作 `{0}`），Remote API 出站与响应读取 10 码。资源 497→515 键 × 7 语种。
- 迁移 71 个创建点：26 个 provider 文件 57 点、`RemoteApiChat` 7、`RemoteHttpOps` 5、`LlmChatClients` 2、`RemoteApiResponseOps` 1、`ModelRuntimeConfigs` 1；model-runtime 域清单 **71 行全 `of`**。
- 去文本化：`statusError`/provider 响应体只进日志，用户 message 用稳定码；多模态降级判定仍在内部使用原始响应；`ModelRuntimeAssembler` 对已带业务码的异常原样上抛（不再摊平成派生 key），未带码旧诊断保持原行为。
- **Agent 内部诊断**：`agent.tool.ErrorTexts` + `ErrorMessageRenderer` 注入 `ToolRegistry` / `AgentEngine` / `ActPhase` / `ToolBatchExecutor`（显式 `Locale.ENGLISH`），工具结果不再出现 `code_<业务码>`；`AgentEngineFactoryImpl` 经 `ObjectProvider` 接线，未注入时保留静态口径。
- 调试面：`ModelDebugController` 对业务码异常按英文渲染（不跟随请求语言），`md-chat-bad-source` 金片零漂移。
- 测试：新增 `AgentErrorRenderingTest` 3（注入/回退/英文渲染）与 `ModelRuntimeErrorI18nContractTest` 3（七语种/旧码/不含上游 body）；provider 与 Remote 测试改钉业务码。
- 闸门：verify **5432/0/0/2**（framework 196 · model-runtime 333〔跳 1〕· retrieval-engine 328〔跳 1〕· agent-engine 161 · app 4414）· guards **55/55**。
- pending：`ModelRuntimeAssembler` 的 `model not found` / `model ID cannot be empty` / `base URL SSRF check failed` 仍是普通 RuntimeException（不在创建点清单，B13 统一出口时处置）。

#### B8（2026-11-27）

- **三个域码枚举共 63 码**：`ModelCode`（006，41）· `VectorStoreCode`（007，14）· `RetrievalCode`（021，8）。资源 515→578 键 × 7 语种。
- 迁移 85 个基线创建点：model 59（CRUD/凭据/调试 21 态/Ollama 5）、vectorstore 18、retrieval-engine 8；model 与 retrieval 域清单全 `of`，vectorstore 余 3 个纯文案漏斗（配置字段校验与动态必填列表，登记待 B13/B15）。
- 对外码保持：`MODEL_IN_USE` 2300（details 原样）、向量库域校验 1010、2200/2201 专用码不动；连接测试只改创建期文案，`ConnectorFailure` 的固定诊断保留。
- SSRF：模型 Base URL 改七语种模板（保留 SSRF_WHITELIST_EXTRA 指引），上游原因进日志；`model-create-ssrf` 金片 message-only 重录。
- 金片 message-only 重录 5 个：`model-create-ssrf`、`w5b-ollama-models-down`、`w5b-ollama-check-down`、`w5b-ollama-download-down`、`w5b-progress-missing`。
- 测试：`HybridSearchServiceStoreGroupTest` 5 处改钉业务码并显式注册映射；新增 `ModelErrorI18nContractTest` 4（七语种/2300/1010/2200/SSRF 指引）。
- 闸门：verify **5436/0/0/2**（framework 196 · model-runtime 333〔跳 1〕· retrieval-engine 328〔跳 1〕· agent-engine 161 · app 4418）· guards **55/55**。

#### 顺带修正：TenantCode 模块段（2026-11-27）

- B4b 的 TenantCode 74 码误用 `100102xxxx`（模块段 020，与 model-runtime 预留段冲突）；按蓝图 002 改为 `1001002xxx`（001-074），资源键同步重命名，码语义与对外映射不变。

#### B14（2026-11-28，未提交）

- 映射切换：`ErrorResponseCodeMapper.legacyCodeOf(DomainCode,status)` 返回 `code.code()`；int 重载对已登记业务码返回自身，未登记纯文案仍按 HTTP 通用段回落。`AppError.of` / `BizException` wire 前缀随之切换，REST/SSE 同步生效。
- 直写点：`RoutePolicyInterceptor` 的 403 信封携带 `ConfigCode`（ROLE_INSUFFICIENT 1001004065 / SYSTEM_ADMIN_REQUIRED 1001004066 / NO_ROUTE_POLICY 1001004067）；`TenantCreationService` 的 2005 改为 `TenantCode.CREATION_DISABLED`。
- 前端：`api/tenant/index.ts` 2005→1001002061；`KnowledgeBaseEditorModal.vue` 2200/2201→1001010018/019；`KnowledgeBase.vue` 与 `useKnowledgeBase.ts` 2400/2401→1001010204/205；`api/model/modelUsage.ts` 2300→1001006013。
- 金片：`-Dcontract.refresh=all` 由真实响应重录 **1130 份**；`scripts/tools/audit-golden-refresh.py` 按语义 diff 审计（仅 code / 掩码动态值）；`sys-info.json` 去 `dbVersion` 经 `check-contract-sync --write` 签字。`qa46d-*` 信封结构断言与 `.bin/.bin.headers` 不参与重录。
- 内联断言：framework 4 类、retrieval 1 类、agent 1 类、app 15 类改为钉业务码；`epoch` 掩码排除 `code` 键（Faq/SearchMove）。
- 闸门：verify **5457/0/0/2** · guards **55/55** · 前端 **837/0 + type-check** · 金片审计 1130 通过。
- 未完成：仓外开放 API 消费者的迁移窗口与通知按 §4.2 单独立项。



- 批次、提交 hash、域和实际创建点数。
- 新增／复用 DomainCode 数、对应旧码映射数、累计迁移数与剩余数。
- A～F 动态文案分类数及待决策项目。
- 定向测试、全量测试、守卫、前端闸门的真实结果。
- 金片重录数量、OpenAPI 是否变化、SSE 是否实测。
- 回滚点、外部消费者状态和遗留问题。

最终报告必须分别给出：

1. 工程迁移覆盖率。
2. 业务码注册和旧码切换覆盖率。
3. 七语种资源完整性。
4. REST / SSE / Filter / Validation 出口覆盖情况。
5. 人工校对状态。
6. 仍有英文的清单及其属于默认文案、内部诊断、上游协议还是遗漏。

## 12. 最终验收清单

### 12.1 业务码与代码

- [ ] 所有业务异常都有已注册十位 DomainCode、必要不可变参数和派生 `code_<码>`。
- [ ] 每个业务码只对应一个业务文案模板；同场景抛出点正确复用。
- [ ] CodeCache 重复注册、非法模块段和未注册码会 fail-fast。
- [ ] 旧纯文案异常 API、旧全局 ErrorCode 和旧响应码映射已删除。
- [ ] 不存在把 e.getMessage() 当 key 或通过英文 message 判断业务类型的逻辑。
- [ ] 业务 Service / Provider 未注入请求 MessageSource，渲染集中在边界。

### 12.2 语言与资源

- [ ] framework / app 两组 basename 均可用，默认英文文件是唯一英文手写来源。
- [ ] 七个逻辑语种完整，无重复 key、空值、孤立 key 和未注册码 key。
- [ ] 七语种占位符集合一致，实际 MessageSource 格式化通过。
- [ ] 无请求头、非法头和不支持语言均回落 en-US，不受服务器默认 Locale 影响。
- [ ] 前端无有效语言信号时也默认 en-US，用户显式语言选择仍被尊重。
- [ ] 机器初稿与人工校对状态被如实区分。

### 12.3 行为与契约

- [ ] 响应只有原 code 字段，B14 后值为新十位业务码，无第二公开码字段。
- [ ] 仓内前端全部旧码分支已切换，专用业务动作回归通过。
- [ ] HTTP 状态、响应信封和 details 无非预期变化。
- [ ] REST 与 SSE 都按请求语言返回，SSE 事件结构、前缀和完成顺序不变。
- [ ] Agent 内部诊断保持英文确定性，不串用请求语言。
- [ ] 认证 Filter、Validation 等直接出口已覆盖或有协议级排除证据。
- [ ] OpenAPI 无结构漂移，B14 码值和示例差异均经审查。
- [ ] 全量 Maven、守卫和相关前端闸门真实通过，测试数无 unexplained 减少。

只有以上工程项、人工校对和必要的外部消费者迁移均完成，才能宣称蓝图「所有业务异常带错误码与 i18n key，messages 覆盖七语种，译文经人工校对」的验收项完成。
