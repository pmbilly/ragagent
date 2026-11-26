# 非 BizException 用户侧错误出口清单（B0）

> 扫描口径：backend/*/src/main/java（排除 test/testFixtures），2026-11-27。
> 本清单是 B13（非 BizException 出口补齐）与 B3（Validation/SSE）的输入。
> 每条标注出口机制与用户可见性。

## 1. Servlet Filter / 拦截器内的直接错误写出（26 条）

**认证/鉴权链（REST）**

- `backend/app/src/main/java/com/ragagent/auth/controller/filter/AuthFilter.java:100-104` — 路径穿越守卫直写 400 `{"error":"invalid request path"}` — REST
- `backend/app/src/main/java/com/ragagent/auth/controller/filter/AuthFilter.java:192` — API-Key 认证 Rejected 时 `writeJson(response, status, jsonBody)` 逐字写出（体见 APIKeyAuthChannel） — REST
- `backend/app/src/main/java/com/ragagent/auth/controller/filter/AuthFilter.java:198-200` — 三通道全未命中 401 `{"error":"Unauthorized: ..."}` — REST
- `backend/app/src/main/java/com/ragagent/auth/apikey/controller/filter/APIKeyAuthChannel.java:75,83,90,100,106,109,146,164` — 8 处 `new Rejected(status, "{\"error\":...}")` 手拼 JSON 契约原文（401 无效 Key / 409 TENANT_REQUIRED / 400 畸形 X-Tenant-ID / 403 scope 等） — REST
- `backend/app/src/main/java/com/ragagent/auth/apikey/controller/filter/APIKeyGateResponses.java:33-41` — `writeForbidden` 统一写 `{"error":"Forbidden: API key scope..."}` 纯字符串信封 — REST
- `backend/app/src/main/java/com/ragagent/auth/apikey/controller/filter/DenyAPIKeyPrincipalInterceptor.java:36` — API-Key 主禁面 403（复用 APIKeyGateResponses） — REST
- `backend/app/src/main/java/com/ragagent/auth/apikey/controller/filter/AllowFileServeAPIKeyInterceptor.java:41` — file-serve 面 403（复用 APIKeyGateResponses） — REST
- `backend/app/src/main/java/com/ragagent/config/route/RoutePolicyInterceptor.java:183-194` — RBAC 角色不足 403：@ApiResult 激活走 `forbiddenEnvelope`（code:1002），否则 `{"error":"Forbidden: insufficient workspace role"|"system administrator required"}` — REST
- `backend/app/src/main/java/com/ragagent/config/route/RoutePolicyInterceptor.java:225-234` — 未匹配路由 403 `{"error":"Forbidden: no route policy"}` — REST
- `backend/app/src/main/java/com/ragagent/auth/controller/filter/WsAuthService.java:108-110` — 无可用空间 409 `{"code":"TENANT_REQUIRED","error":"Workspace required"}` — REST
- `backend/app/src/main/java/com/ragagent/auth/controller/filter/WsAuthService.java:119,128,163,169,175` — 5 处 writePlainError/writeUnauthorized（401 invalid workspace、403 not a member、400/403 X-Tenant-ID 系列） — REST
- `backend/app/src/main/java/com/ragagent/auth/controller/filter/WsAuthService.java:267-280` — `writeUnauthorized`/`writePlainError`/`writeJson` 三个底层写出原语（沙箱终端等入口复用） — REST

**embed 公开面 / 文件服务（REST）**

- `backend/app/src/main/java/com/ragagent/channel/controller/filter/EmbedAuthFilter.java:85,90,96,109,128,136,138,160,166,185,191,195,206,210` — 14 处 `writePlain` 直写 `{"error":...}`（400/401/403/429/500：channel_id、token、visitor、origin、限流、workspace unavailable 等英文文案；实现 :335-341） — REST
- `backend/app/src/main/java/com/ragagent/storage/fileserve/FileServeHttp.java:73-78` — `writeErrorJson` 错误信封 `{"error":msg}`；另有 :33-38 `writeGinNoRoute`（404 page not found 纯文本）、:45-54 HEAD 404、:62-70 `plainStatus` 空体、:97-109 参数校验直写 — REST
- `backend/app/src/main/java/com/ragagent/storage/fileserve/FileProxyService.java:100,106,123,135,172,176,186,190,349,415,417` — 11 处 writeErrorJson（401/403/400 签名、路径、租户参数等） — REST
- `backend/app/src/main/java/com/ragagent/storage/controller/FileProxyController.java:87,92` — presigned-preview 缺租户 401 直写 — REST
- `backend/app/src/main/java/com/ragagent/storage/fileserve/FileTransport.java:133` — If-Match 412 空体；:225-233 `httpErrorOverride` 416 纯文本 `invalid range...`（文案源 :241-249） — REST
- `backend/app/src/main/java/com/ragagent/knowledge/controller/KnowledgeBaseFileProxyController.java:82`、`backend/app/src/main/java/com/ragagent/session/controller/MessageFileProxyController.java:57` — HEAD 落 writeGinNoRoute 404 文本 — REST

**SSE 起流前 JSON 退回（REST）**

- `backend/app/src/main/java/com/ragagent/session/controller/SessionStreamController.java:212,239`（实现 :363-371）— SSE 头未设前直写 `{"error":"Incomplete message not found"/"No stream events found"}` 404 — REST

**容器层 / 第三方回调 ACK**

- `backend/app/src/main/java/com/ragagent/channel/PlainTextErrorReportValve.java:26-53` — Tomcat ErrorReportValve 替身：应用未写体时输出 `<status> <message>` 纯文本 — REST(协议层)
- `backend/app/src/main/java/com/ragagent/channel/callback/ImCallbackHandler.java:39,43,47,55,67,76`（实现 :117-134）— IM 平台回调 404/503/403/400 `{"error":...}` 直写 — 第三方ACK
- `backend/app/src/main/java/com/ragagent/channel/runtime/CallbackExchange.java:94-104,106-117` — 适配器 `json()/plain()` servlet 实现层 setStatus+写体（全部 IM 平台回调共用） — 第三方ACK
- `backend/app/src/main/java/com/ragagent/channel/channel/wecom/WecomWebhookAdapter.java:164` — WeCom 回调解密失败 `plain(400,"decrypt failed")` — 第三方ACK
- `backend/app/src/main/java/com/ragagent/mcp/controller/McpOAuthController.java:106,109,127`、`backend/app/src/main/java/com/ragagent/auth/controller/AuthOidcController.java:110-115,121,128,135-136` — OAuth 回调错误以 `#mcp_oauth_error=`/`#oidc_error=` fragment 重定向给浏览器（含透传 provider 原文与 e.getMessage()） — 浏览器重定向

**控制器本地 @ExceptionHandler（绕过全局信封）**

- `backend/app/src/main/java/com/ragagent/websearch/controller/WebSearchProviderController.java:388-401` — 3 个本地 handler 用 `errorEnvelope`(:379-383) 返回 `{"error":msg}` 单键体（404/401/200-test） — REST
- （对照：`TemporaryDocumentController.java:148-153` 本地 handler 但仍抛 BizException → 落全局信封，非出口；`ImChannelController.java:378-380 plain()` 同理为抛 BizException，非出口）

## 2. SSE 错误帧出口（14 条）

- `backend/app/src/main/java/com/ragagent/session/qa/QaTurnExecutor.java:284-299` — 虚线程 QA runner 失败 → `EVENT_ERROR` + `ErrorData`，文案 `BizException.wireText(serviceErr)`（保 "error code: N, error message: M" 前缀） — SSE
- `backend/app/src/main/java/com/ragagent/session/service/SessionAgentQaService.java:293-302` — 引擎入口自身失败补发 `EVENT_ERROR`，文案为**裸 `e.getMessage()`**（未走 wireText） — SSE
- `backend/agent-engine/src/main/java/com/ragagent/agent/AgentEngine.java:499-503` — 引擎执行失败唯一上报点：`EVENT_ERROR` ErrorData（裸 e.getMessage()），并 :512 统一收编 `AgentEngineException(BizException.wireText(e))` — SSE
- `backend/app/src/main/java/com/ragagent/session/rag/plugin/PluginChatCompletionStream.java:177-190` — provider 流回 ERROR 响应 → `EVENT_ERROR`，文案为 provider 原始 `response.getContent()` — SSE
- `backend/app/src/main/java/com/ragagent/session/conversation/AgentStreamBridge.java:149,469-479` — `handleError` 把 ErrorData 转成 `ResponseType.ERROR` 帧写入事件环（metadata 带 stage/error） — SSE(经 StreamManager 轮询)
- `backend/app/src/main/java/com/ragagent/session/service/sse/StreamEventEmitter.java:53-54,115-123` — ERROR 为终态帧：先冲扣留缓冲再 `frameWriter.write`（`event:message\ndata:...` 字节契约） — SSE
- `backend/app/src/main/java/com/ragagent/session/controller/SessionStreamController.java:319-325` — 轮询读流遇 ERROR+done 终态即止（错误帧已写出） — SSE
- `backend/app/src/main/java/com/ragagent/session/controller/KnowledgeQaController.java:110,135` — 起流后异常 `sink.completeError(e)` → SseEmitter 异步错误派发落 JSON 信封 — SSE/REST
- `backend/framework/src/main/java/com/ragagent/framework/web/EmitterSseSink.java:53-55` — `completeError` = `emitter.completeWithError(t)`（最终由 GlobalExceptionHandler/Boot /error 渲染 JSON） — SSE/REST
- `backend/app/src/main/java/com/ragagent/channel/service/ImStreamPipeline.java:266-275,136-145` — 消费 `EVENT_ERROR` → `qaErr` → `ImFormat.imQAFailureReply` 兜底文案随流发 IM — 第三方IM
- `backend/app/src/main/java/com/ragagent/channel/service/ImQaRunner.java:196-205,259,283-287,108,140,166` — 同上消费链 + `QaOutcome.error` → imQAFailureReply — 第三方IM
- `backend/app/src/main/java/com/ragagent/channel/runtime/ImFormat.java:19-21,196-204` — IM 兜底文案常量（中文「抱歉，处理您的问题时出现了异常…」等，分类：无答案/已取消/异常） — 第三方IM
- `backend/app/src/main/java/com/ragagent/model/controller/ModelDebugController.java:243-245,253,263` — 调试流消费 `ResponseType.ERROR` → streamError 进调试 REST 响应体 — REST
- （工具错误文本注入模型上下文、非直接用户帧：`backend/agent-engine/src/main/java/com/ragagent/agent/ActPhase.java:459,463`、`ToolBatchExecutor.java:89`、`ToolRegistry.java:257`，均走 wireText；契约源 `backend/framework/src/main/java/com/ragagent/framework/error/BizException.java:59-77`）

## 3. 后台任务 / 异步线程错误落库或返回（12 条）

- `backend/app/src/main/java/com/ragagent/datasource/task/Scheduler.java:327,340` — TaskScheduler cron 入队失败/去重 → `syncLog.setErrorMessage("enqueue failed: ..."/"deduplicated: ...")` — 落库(同步日志 UI 可见)
- `backend/app/src/main/java/com/ragagent/datasource/service/DataSourceSyncExecutor.java:286,306,325,348,403,420`（伴 :330,353,408,425 回写 ds） — 后台同步执行器 6 类失败文案落 sync_log.error_message + data_source.error_message（"Connector not found: ..."、"Fetch failed: "+e.getMessage() 等） — 落库
- `backend/app/src/main/java/com/ragagent/datasource/service/DataSourceSyncResultService.java:61-63,80` — 同步结果收口 status/errorMessage 落库 — 落库
- `backend/app/src/main/java/com/ragagent/datasource/service/DataSourceService.java:463-464,578-585` — 测试/手动同步失败 `ds.setErrorMessage(e.getMessage())`、`"Failed to enqueue sync: "+e.getMessage()` — 落库
- `backend/app/src/main/java/com/ragagent/config/StartupTaskRecovery.java:67-71,131-141` — ApplicationRunner 启动复位：`sync_logs SET status='failed', error_message='Sync interrupted due to application restart'` — 落库
- `backend/app/src/main/java/com/ragagent/knowledge/recovery/KnowledgeStartupRecovery.java:35,100-121` — ApplicationRunner：`knowledges SET parse_status='failed', error_message='Task interrupted due to application restart'` — 落库
- `backend/app/src/main/java/com/ragagent/knowledge/task/KnowledgeProcessWorker.java:173-182` — 进程内知识处理 worker 失败 → span outcome=error + `failOrComplete(message)`（message=裸 e.getMessage()/toString） — 落库
- `backend/app/src/main/java/com/ragagent/knowledge/task/KnowledgeFinalizingStage.java:368-376` — `failIfProcessing(knowledgeId, parseAttempt, abbreviate(error))` 处理错误文本（截断 2000 字符）入库 — 落库
- `backend/app/src/main/java/com/ragagent/initialization/service/ModelConnectivityTestService.java:87-93,159,187,197-199` — 模型连通性测试（虚线程/@Endpoint 内同步）：中文文案拼裸异常（"重排测试失败: "+e.getMessage()、"认证失败，请检查API Key：…"）返回前端 — REST(测试面板)
- `backend/app/src/main/java/com/ragagent/model/service/OllamaManageService.java:53-58,195,230-238` — Ollama 状态/下载任务 `{available:false,error:e.getMessage()}`、下载进度 message — REST(轮询)
- `backend/app/src/main/java/com/ragagent/storage/service/StorageBackendReadService.java:110-123` — 存储连通性测试失败体 `{connected:false,error:sanitizeConnectivity(...)}` — REST
- （非用户可见，仅 trace：`backend/app/src/main/java/com/ragagent/memory/service/MemoryInsightService.java:83-89,370-375` span outcome=error）

## 4. Bean Validation 自定义文案（56 处）

- **总量：56 处**约束注解带自定义 `message=`（全仓约束注解共 60 处，仅约 4 处走默认英文文案；`@Valid/@Validated` 使用点 54 处）。自定义文案几乎全为「`字段名: 中文说明`」线格式，GlobalExceptionHandler :78-86 检测到该格式时原样透出，未命中正则才补字段名。
- 代表例：
  - `backend/app/src/main/java/com/ragagent/auth/dto/RegisterRequest.java:13-15` — `@NotBlank(message = "username: 不能为空")` 等 3 条 — REST(400 details)
  - `backend/framework/src/main/java/com/ragagent/framework/web/PageParams.java:11-15` — `@Min(message="必须为正整数")`、`@Max(message="超出上限"/"必须为 1-100 的整数")` — REST(400，含「分页参数不合法」专用 headline)
  - `backend/app/src/main/java/com/ragagent/knowledge/dto/faq/FaqBatchUpsertPayload.java:12-13` — `@Pattern(regexp="append|replace", message = "mode: 必须为 append 或 replace")` — REST(400 details)

## 5. 直接 new AppError(...) 不经 BizException（0 处；等价手拼错误体 4 条）

- backend 下所有 `new AppError(...)` / `AppError.ofHttpStatus(...)` / `AppError.validation(...)` 构造均包在 `throw new BizException(...)` 内（含 DataSourceController、SessionStopService、EmbedInteractionController、ImChannelController 等 50+ 控制器/服务），最终仍归 GlobalExceptionHandler 渲染。
- 等价「绕过全局信封的手拼错误体」（不经 AppError/BizException，B13 需一并接入）：
  - `backend/app/src/main/java/com/ragagent/knowledge/wiki/controller/WikiPageController.java:287-291` — 409 乐观锁 `{currentVersion, error:"Wiki page was modified by someone else"}` 直写 ResponseEntity — REST
  - `backend/app/src/main/java/com/ragagent/knowledge/wiki/controller/WikiErrorMapper.java:34-38` — `rawError` 单键 error 信封助手（当前无调用方，死代码但作为旁路面存在） — REST
  - `backend/app/src/main/java/com/ragagent/websearch/controller/WebSearchProviderController.java:379-401` — errorEnvelope + 3 个本地 @ExceptionHandler（见第 1 节） — REST
  - `backend/app/src/main/java/com/ragagent/storage/service/StorageBackendReadService.java:110-123`、`backend/app/src/main/java/com/ragagent/model/service/OllamaManageService.java:53-58` — 200-OK 诊断体里的 error 字段 — REST

## 汇总与横向发现

| 类别 | 条目数 |
|---|---|
| 1. Filter/拦截器/回调直写 | 26 条（其中第三方 ACK/浏览器重定向 5 条） |
| 2. SSE 错误帧出口 | 14 条（含 IM 消费链 3 条、工具错误文本注入 4 条归并 1 条） |
| 3. 后台任务错误落库/返回 | 12 条（落库 8、REST 返回 4） |
| 4. Bean Validation 自定义 message | 56 处（代表例 3） |
| 5. new AppError 不经 BizException | 0 处（等价手拼错误体旁路 4 条） |

关键横向发现（对 ErrorMessageRenderer 接入有价值）：

1. `WsAuthService.writePlainError/writeJson`、`APIKeyGateResponses.writeForbidden`、`FileServeHttp.writeErrorJson`、`EmbedAuthFilter.writePlain` 是 5 个彼此独立的「`{"error":...}` 单键信封」写出原语，形态相同但实现分散——B13 应收敛为单一错误响应写出器复用 renderer 与响应码策略。
2. SSE 错误文案两个口径不一致点：`SessionAgentQaService.java:299` 与 `AgentEngine.java:501` 用裸 `e.getMessage()`，`QaTurnExecutor.java:291` 走 `BizException.wireText`（带前缀契约）——B3/B7/B9 统一。
3. 后台落库错误文本大量直接拼 `e.getMessage()`（DataSourceService、DataSourceSyncExecutor、KnowledgeProcessWorker），语言与格式完全不受控——B11/B6 迁移时按「用户可见面本地化、落库诊断保英文」双轨处理，不把落库文本当翻译正文。
