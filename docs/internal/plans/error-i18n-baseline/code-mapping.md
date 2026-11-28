# 旧响应码 → 新业务码映射表（B2 起，逐批追加）

> **已退役（B15）**：运行时不再有旧码映射，`ErrorResponseCodeMapper` 与 `ErrorCode` 已删除；
> 本表保留为迁移期对账证据。

> 用途：业务码迁移的对账账本。一个旧通用码可对应多个新业务码——同旧码不同场景**必须拆多行**，
> 禁止只写 `1000 → 通用 BAD_REQUEST` 结束。金片/消费者列在 B14 切换时逐行处置。
> 状态：`mapped`（已迁移并兼容验证）/ `pending`（已定码未迁移）。

## 表头模板（各域批次沿用）

| 旧码 | 旧业务场景 | 新 DomainCode | 新十位码 | HTTP | 仓内消费者 | 金片 | 兼容验证 | 状态 |
|---|---|---|---|---|---|---|---|---|

## framework（B1，11 行）

| 旧码 | 旧业务场景 | 新 DomainCode | 新十位码 | HTTP | 仓内消费者 | 金片 | 兼容验证 | 状态 |
|---|---|---|---|---|---|---|---|---|
| 1000 | 通用请求不合法 | FrameworkCode.BAD_REQUEST | 1001001001 | 400 | 全站默认 400 | 多 | GlobalExceptionHandler 响应码=旧码直通（hasBusinessCode 仅换文案） | mapped |
| 1001 | 通用未认证 | FrameworkCode.UNAUTHORIZED | 1001001002 | 401 | 全站默认 401 | 多 | 同上 | mapped |
| 1002 | 通用无权限 | FrameworkCode.FORBIDDEN | 1001001003 | 403 | 全站默认 403 | 多 | 同上 | mapped |
| 1003 | 通用资源不存在 | FrameworkCode.NOT_FOUND | 1001001004 | 404 | 全站默认 404 | 多 | 同上 | mapped |
| 1004 | 方法不允许 | FrameworkCode.METHOD_NOT_ALLOWED | 1001001005 | 405 | 全站默认 405 | 1 | 同上 | mapped |
| 1005 | 通用冲突 | FrameworkCode.CONFLICT | 1001001006 | 409 | 全站默认 409 | 16 | 同上 | mapped |
| 1006 | 请求过多 | FrameworkCode.TOO_MANY_REQUESTS | 1001001007 | 429 | 限流面 | 1 | 同上 | mapped |
| 1007 | 内部错误 | FrameworkCode.INTERNAL_SERVER | 1001001008 | 500 | catch-all 500 | 45 | 同上 | mapped |
| 1008 | 服务不可用 | FrameworkCode.SERVICE_UNAVAILABLE | 1001001009 | 503 | 503 面 | — | 同上 | mapped |
| 1009 | 超时 | FrameworkCode.TIMEOUT | 1001001010 | — | — | — | 未迁移业务抛点（B8/B9 处置） | mapped |
| 1000（校验 headline 专用） | 通用参数校验失败 headline | FrameworkCode.VALIDATION | 1001001011 | 400 | Validation 面 | 76 | B3 迁移 Validation 时接线；对外码保持 1000 | mapped |
| 1010 | AppError.validation() 专用码（auth apikey 等存量抛点） | （待各域在 B4+ 分配自有码，旧 1010 保持直通） | — | 400 | auth apikey | 76 | 各域迁移时逐点处置 | pending |

注：B1-B2 的 framework 行是「码已注册 + 映射在册」；GlobalExceptionHandler 的通用分支（校验/400/405/500）
改为消费 FrameworkCode 在 B3 完成。B14 前所有对外响应码保持旧值。

## auth（B4a，48 行；模块 003，1+001+003+序号）

| 旧码 | 旧业务场景 | 新 AuthCode | 新十位码 | HTTP | 仓内消费者 | 金片 | 兼容验证 | 状态 |
|---|---|---|---|---|---|---|---|---|
| 1001 | 登录凭据错误（防枚举文案） | LOGIN_INVALID_CREDENTIALS | 1001003001 | 401 | 无前端分支 | AuthContractTest 内联 | en 逐字保留；Reason 源头化 | mapped |
| 1001 | 账号禁用 | LOGIN_ACCOUNT_DISABLED | 1001003002 | 401 | 无 | 同上 | 同上 | mapped |
| 1001 | 登录令牌签发失败 | LOGIN_TOKEN_GENERATION_FAILED | 1001003003 | 401 | 无 | 无 | Reason TOKEN_GENERATION_FAILED | mapped |
| 1010 | 登录参数不合法 | LOGIN_PARAMS_INVALID | 1001003004 | 400 | 无 | login binding 内联 | invalidParams 收码 | mapped |
| 1010 | 注册参数不合法 | REGISTER_PARAMS_INVALID | 1001003005 | 400 | 无 | reg binding | 同上 | mapped |
| 1002 | 注册仅限邀请 | REGISTER_INVITE_ONLY | 1001003006 | 403 | 无 | reg-invite-only | en 逐字 | mapped |
| 1000 | 注册缺字段 | REGISTER_MISSING_FIELDS | 1001003007 | 400 | 无 | 无 | RegistrationException.Kind 源头化 | mapped |
| 1000 | 邮箱已注册 | REGISTER_EMAIL_EXISTS | 1001003008 | 400 | 无 | reg-email-exists | Kind EMAIL_EXISTS | mapped |
| 1000 | 用户名已注册 | REGISTER_USERNAME_EXISTS | 1001003009 | 400 | 无 | 无 | Kind USERNAME_EXISTS | mapped |
| 1000 | 供应模式不合法（{0}=mode） | REGISTER_PROVISIONING_INVALID | 1001003010 | 400 | 无 | 无 | Kind+args(mode) | mapped |
| 1000 | 工作区创建失败 | REGISTER_WORKSPACE_CREATE_FAILED | 1001003011 | 400 | 无 | 无 | Kind | mapped |
| 1000 | 用户创建失败 | REGISTER_USER_CREATE_FAILED | 1001003012 | 400 | 无 | 无 | Kind | mapped |
| 1000 | 归属收尾失败 | REGISTER_FINALISE_OWNERSHIP_FAILED | 1001003013 | 400 | 无 | 无 | Kind | mapped |
| 1010 | 基础密码策略（注册/邀请面） | PASSWORD_POLICY_BASE | 1001003014 | 400 | 无 | 密码策略金片 | 按端点拆码：注册 1010 | mapped |
| 1010 | 复杂密码策略（注册/邀请面） | PASSWORD_POLICY_COMPLEX | 1001003015 | 400 | 无 | 同上 | 同上 | mapped |
| 1000 | 基础密码策略（管理员建号面） | ADMIN_PASSWORD_POLICY_BASE | 1001003016 | 400 | 无 | 无 | 同文案旧码 1000 → 独立码 | mapped |
| 1000 | 复杂密码策略（管理员建号面） | ADMIN_PASSWORD_POLICY_COMPLEX | 1001003017 | 400 | 无 | 无 | 同上 | mapped |
| 1002 | auto-setup 仅限 lite | AUTO_SETUP_NOT_LITE | 1001003018 | 403 | 无 | 无 | en 逐字 | mapped |
| 1007 | auto-setup 注册段失败 | AUTO_SETUP_FAILED | 1001003019 | 500 | 无 | 无 | details 保上游原文 | mapped |
| 1007 | auto-setup 用户缺失 | AUTO_SETUP_USER_MISSING | 1001003020 | 500 | 无 | 无 | en 逐字 | mapped |
| 1007 | 邀请注册令牌签发失败 | TOKEN_GENERATION_FAILED | 1001003021 | 500 | 无 | 无 | en 逐字 | mapped |
| 1010 | 邀请查询缺 token | INVITE_LOOKUP_TOKEN_REQUIRED | 1001003022 | 400 | 无 | reg-inv-lookup-empty | en 逐字 | mapped |
| 1010 | 邀请注册缺字段 | INVITE_REGISTER_FIELDS_REQUIRED | 1001003023 | 400 | 无 | 无 | en 逐字 | mapped |
| 1005 | 邀请注册邮箱已存在 | INVITE_EMAIL_ALREADY_EXISTS | 1001003024 | 409 | 无 | reg-byinvite-conflict? | en 逐字 | mapped |
| 1007 | 邀请账号收尾失败 | INVITE_FINALISE_FAILED | 1001003025 | 500 | 无 | 无 | details 保原文 | mapped |
| 1003(410) | 邀请链接失效 | INVITATION_GONE | 1001003026 | 410 | 无 | reg-inv-lookup-bad | HTTP 410 保持 | mapped |
| 1010 | 缺 Authorization 头（validate/logout 两处） | AUTH_HEADER_REQUIRED | 1001003027 | 400 | 无 | 无 | 复用码×2 点 | mapped |
| 1010 | Authorization 格式错（两处） | AUTH_HEADER_FORMAT_INVALID | 1001003028 | 400 | 无 | 无 | 复用码×2 点 | mapped |
| 1001 | 令牌校验失败 | TOKEN_VALIDATION_FAILED | 1001003029 | 401 | 无 | 无 | details 保原文 | mapped |
| 1001 | 上下文无用户（/me 与 currentUserIdOr401） | USER_CONTEXT_MISSING | 1001003030 | 401 | 无 | 无 | 复用码×2 点 | mapped |
| 1000 | 偏好更新失败 | PREFERENCES_UPDATE_FAILED | 1001003031 | 400 | 无 | 无 | details 保原文 | mapped |
| 1010 | 改密违反策略 | PASSWORD_CHANGE_POLICY_VIOLATION | 1001003032 | 400 | 无 | chpw 族 | details 令牌不变 | mapped |
| 1000 | 改密旧密码错 | PASSWORD_INVALID_OLD | 1001003033 | 400 | 无 | 同上 | 同上 | mapped |
| 1010 | 改密新旧相同 | PASSWORD_SAME_AS_OLD | 1001003034 | 400 | 无 | 同上 | 同上 | mapped |
| 1000 | 改密未归类失败 | PASSWORD_CHANGE_FAILED | 1001003035 | 400 | 无 | 无 | ChangePasswordException default | mapped |
| 1010 | 刷新令牌请求不合法（bind 族 5 点） | REFRESH_PARAMS_INVALID | 1001003036 | 400 | 无 | w5a-auth-refresh 族 | invalidParams 收码 | mapped |
| 1001 | 刷新令牌失败 | TOKEN_REFRESH_FAILED | 1001003037 | 401 | 无 | w5a-auth-refresh-bad | details 保原文 | mapped |
| 1007 | 登出失败 | LOGOUT_FAILED | 1001003038 | 500 | 无 | 无 | details 保原文 | mapped |
| 1001 | 未认证（switch 族） | NOT_AUTHENTICATED | 1001003039 | 401 | 无 | w5a-auth-switch 族 | en 逐字 | mapped |
| 1002 | 工作区切换失败 | WORKSPACE_SWITCH_FAILED | 1001003040 | 403 | 无 | 同上 | details 保原文 | mapped |
| 1010 | 切换请求不合法（bind 族 8 点） | WORKSPACE_SWITCH_PARAMS_INVALID | 1001003048 | 400 | 无 | w5a-auth-switch-missing-body 等 | 清单外扇出点（validator 单点遮蔽） | mapped |
| 1010 | OIDC 缺 redirect_uri | OIDC_REDIRECT_URI_REQUIRED | 1001003041 | 400 | 无 | oidc 族 | en 逐字 | mapped |
| 1007 | OIDC 回调路径不可用 | OIDC_CALLBACK_STATE_INVALID | 1001003042 | 500 | 无 | oidc 族 | en 逐字 | mapped |
| 1002 | OIDC 授权不可用 | OIDC_AUTHORIZATION_UNAVAILABLE | 1001003043 | 403 | 无 | oidc 族 | details 保原文 | mapped |
| 1000 | 撤销自己管理员权限 | ADMIN_SELF_REVOKE_DENIED | 1001003044 | 400 | 无 | adm 族 | en 逐字 | mapped |
| 1003 | 管理员面用户不存在 | ADMIN_USER_NOT_FOUND | 1001003045 | 404 | 无 | adm 族 | en 逐字 | mapped |
| 1000 | 撤销最后一名管理员 | ADMIN_LAST_ADMIN_REVOKE_DENIED | 1001003046 | 400 | 无 | adm 族 | en 逐字 | mapped |
| 1005 | 身份冲突（幂等回查后） | ADMIN_IDENTITY_CONFLICT | 1001003047 | 409 | 无 | adm 族 | AuthUserErrors 哨兵比对保留 | mapped |

源码头化：LoginResult.Reason（3 值）与 UserService.RegistrationException.Kind（7 值）为失败原因唯一定位点；
message 字段仅用于日志。auth 域创建点 40/40 迁移（inventory.tsv domain=auth 中 AuthController/AuthSessionController/
AuthOidcController/AuthAccountService/AuthRequestValidator/AdminUserAdapter）；TenantRbac/tenant 族与 system/controller
留 B4b。auth 面金片零漂移（en 模板逐字保留原文）。

## customer（B2 试点，2 行）

| 旧码 | 旧业务场景 | 新 DomainCode | 新十位码 | HTTP | 仓内消费者 | 金片 | 兼容验证 | 状态 |
|---|---|---|---|---|---|---|---|---|
| 1000 | 客户管理请求体不合法 | CustomerCode.REQUEST_BODY_INVALID | 1001030001 | 400 | 无前端分支 | 无金片 | CustomerAdminErrorContractTest：400+1000 信封逐字节不变，七语种渲染 | mapped |
| 1003 | 客户不存在 | CustomerCode.CUSTOMER_NOT_FOUND | 1001030002 | 404 | 无前端分支 | 无金片 | 同上：404+1003 不变 + wire 前缀 1003 | mapped |

## tenant/system/apikey（B4b，114 行）

**TenantCode（模块 002，74 码，1+001+002+序号）**：RBAC Kind 码 10（as* 助手按 Kind 映射：MEMBERSHIP_ALREADY_EXISTS/INVALID_TENANT_ROLE/API_KEY_CANNOT_ASSIGN_OWNER/LAST_OWNER/PENDING_INVITATION_EXISTS/ALREADY_MEMBER/INVITATION_NOT_FOUND/INVITATION_NOT_PENDING/INVITATION_EXPIRED/INVITATION_FORBIDDEN，legacy 各随旧家族 1005/1010/1002/1003）；成员族 12（ROLE_VALUE_INVALID/USER_ID_REQUIRED/MEMBERSHIP_NOT_FOUND/UPDATE/REMOVE/NOT_MEMBER/LEAVE/BIND/CALLER/ADD_FAILED/USER_ID/...）；邀请族 8（CREATE/REVOKE/TOKEN_REQUIRED/LINK_GONE 410/ACCEPT_FAILED/DEFAULT_WS×2/SHARE_LINK/USER_NOT_REGISTERED）；配置族 24（KEY_UNSUPPORTED/STORAGE_METHOD 405/ADMIN_REQUIRED/CONTEXT_EMPTY/MAX_RESULTS/SSRF {0}/CHAT_KB_FAILED/阈值 5/WRITE_MODE/MAX_ITEMS/EXTRACT_DELAY {0}/EXTRACT_INTERVAL {0}/EMBEDDING_MODEL_LONG/INTEREST {0}/INSTRUCTIONS {0}/UPDATE_FAILED×5 面）；建区族 6（AUTH_REQUIRED/CREATION_DISABLED legacy 2005/CREATE_FAILED/OWNERSHIP/DEFAULT_WS/QUOTA 429/CREATE_PARAMS）；区管理族 7（AUTH_REQUIRED/NAME_BLANK 1010/UPDATE/DELETE/RETRIEVE/MANAGE_LOAD/MANAGE_PARAMS 1010/BUCKET_NAME_CONFLICT {0}）。金片漂移：sys-reconnect 系 3 文件按新契约刷新（存量 error 信封形保持）；w5a-tenant-put 系经 mapper 修正后零漂移。

**SystemCode（模块 004，21 码）**：USER_LOOKUP_PARAMS/USER_NOT_FOUND/PW_RESET_PARAMS/PW_RESET_SELF/USER_CREATE_PARAMS/KEY_INVALID_ID/KEY_NOT_FOUND/KEY_CAPABILITIES_REQUIRED 1010/KEY_EXPIRY_FUTURE 1010/TASK_QUEUE_UNKNOWN/TASK_STATE_UNKNOWN/TASK_ID_INVALID/TASK_QUEUE_UNAVAILABLE 503/TASK_QUEUE_INVALID/BIND_INVALID(zh 旧文案→en)/ADDR_REQUIRED/ADDR_BLANK/DOCREADER_SSRF/DOCREADER_UNREACHABLE 503/PASSWORD_POLICY_BASE/PASSWORD_POLICY_COMPLEX（管理员重置密码面，legacy 1000）。金片漂移：sys-reconnect-missing/badjson（addr 文案 EN）、sys-reconnect-ssrf（SSRF 稳定文案，上游细节进日志）。

**AuthCode 追加（B4b，19 码 049-067）**：API-Key 管理族 11（EXPIRY_FUTURE/CREATE_FAILED/NOT_FOUND/INVALID_WORKSPACE/INVALID_ID/PARAMS_INVALID/NAME_REQUIRED/CAPABILITIES_REQUIRED/CAPABILITY_UNKNOWN/KB_UNKNOWN/KB_OUTSIDE 403）+ API-Principal 族 8（MODE_INVALID/HMAC_REQUIRED/MODE_REQUIRED/EXPIRY_RANGE/TEST_FAILED/EXT_USER_INVALID/WS_LOAD_FAILED/PARAMS_INVALID）。TenantAPIKeyValidatorTest 文本钉→业务码钉（5 处）。

**源码头化**：TenantRbacException.as* 四助手按 Kind 映射 TenantCode（未登记 Kind 走旧文案直通）；TenantRequestValidator.invalidParams/bindBody 收 DomainCode（MANAGE_PARAMS/CREATE_PARAMS）；TenantConfigurationService.updateFailed 与 TenantManagementService.loadTenantOr500 收码。

**pending（留档）**：SystemAdminController settings 三处 badRequest(e.getMessage())（unknown setting key/invalid value 动态文案）待 SystemSettingService 哨兵化后迁移；TenantConfigurationService:233 SSRF 上游原文（e.getMessage()）改日志+稳定文案已迁移（en 文案变化经契约同步守卫签字）。

## knowledge（B5，140 码；模块 010，1+001+010+序号）

**KnowledgeCode（140 码）**：知识库（ID 必填/不存在〔含 source/target 变体〕/访问与所有权 403 族/vector store 绑定 2200、不可用 2201、校验失败/索引策略/克隆与搬移任务/兼容性校验）+ 文档与任务（ID/任务 ID/任务不存在/检索 queryText/resource_urls 403-400/SSRF/分页/状态/文件上限/手工编辑族/图片信息/分块/段落/取消解析）+ 文件夹 + 标签（含「标签 {0} 不存在」按端点旧对外码拆 404/400 两码）+ 批量与路由守卫 + FAQ 条目与重复校验 + FAQ 导入 + 文件代理 + 字段级详情 4 码（`{0}: 类型不正确/必须为正整数/必须不大于 {1}/不能为空`，经 `LocalizedText` 在边界渲染）。

**对外码保持不变的关键行**：

| 旧码 | 场景 | 新 DomainCode | 新十位码 | HTTP | 兼容验证 |
|---|---|---|---|---|---|
| 2200 | KB 绑定 vector store 不存在/非本租户 | VECTOR_STORE_BINDING_INVALID | 1001010018 | 400 | 显式登记；前端分支值不变 |
| 2201 | KB 绑定 vector store 暂不可用 | VECTOR_STORE_UNAVAILABLE | 1001010019 | 400 | 同上 |
| 1010 | `AppError.validation` 存量抛点（手工内容/标题/状态/段落/分页上限/字段类型） | 各 `KnowledgeCode`（legacy 1010） | — | 400 | 逐码显式 1010 |
| 1000 | 「标签 {0} 不存在」在批量标签面 | TAG_NOT_FOUND_BATCH | 1001010133 | 400 | 与 FaqGuard 的 404 同文案按端点拆码 |
| 1000 | 「{0} cannot be empty」等批量字段 | BATCH_FIELD_REQUIRED | 1001010076 | 400 | 单参渲染 |
| 1000 | 「knowledge not found」（批量写面小写） | KNOWLEDGE_ROW_NOT_FOUND | 1001010140 | 404 | 与守卫面 `Knowledge not found` 分码保字节 |

源码头化：`ResourceModeException` / `PublicModeForbiddenException` 不再按 `getMessage()` 反推，controller 按异常类型映射两码（`RESOURCE_URL_MODE_*`）；`validateCloneCompatibility*` / `validateKBTransferCompatibility` 由 `IllegalArgumentException` 改为直接抛 `BizException`（兼容性四码），controller 的 try/catch 删除。金片：B5 定向重录 8 个内联/契约文件 + `W5aSundryRoutesContractTest` 4 个标签金片（仅 message 变化）。

## knowledge B6（65 码；模块 010 序号 0141-0205）

**覆盖**：分块读写/访问守卫/编辑与回滚/生成问题/向量索引/摘要/本地与 provider 存储/分块配置解析/分块预览，并把 `DuplicateKnowledgeException` 收进业务码。

**对外码保持不变的关键行**：

| 旧码 | 旧业务场景 | 新 DomainCode | 新十位码 | HTTP | 仓内消费者 | 金片 | 兼容验证 |
|---|---|---|---|---|---|---|---|
| 2400 | 上传内容重复（同库同哈希） | KNOWLEDGE_DUPLICATE_FILE | 1001010204 | 409 | console `KnowledgeBase.vue` / `useKnowledgeBase.ts` | `KnowledgeContractTest` 内联 | `details.existingKnowledgeId` 保留；码 2400 直通 |
| 2401 | URL 重复 | KNOWLEDGE_DUPLICATE_URL | 1001010205 | 409 | 同上 | 无 | 同上 |
| 2402 | 分块预览文本超上限 | CHUNKER_PREVIEW_TOO_LARGE | 1001010198 | 413 | 无前端分支 | `cprev-oversize.json` | 413/2402/`details.limit` 全部保持 |
| 2403 | 分块预览超时 | CHUNKER_PREVIEW_TIMEOUT | 1001010199 | 504 | 无前端分支 | 无 | 504/2403 保持 |
| 1000 | 分块列分页参数不合法（文案+details） | PAGINATION_INVALID + DETAIL_FIELD_* | 1001010202 | 400 | 无 | `chunk-list-badpage/badsize` | 码 1000；details 改由 `LocalizedText` 渲染 |
| 1007 | 分块编辑业务失败（内容空/非文本/超长/新增图片） | CHUNK_CONTENT_EMPTY / CHUNK_NOT_EDITABLE / CHUNK_CONTENT_TOO_LONG / CHUNK_IMAGE_ADD_FORBIDDEN | 1001010191-94 | 500 | 无 | `chunk-update-empty/image-chunk/add-image` | 源头由 `IllegalStateException` 改 `BizException`，500 面与文案保持 |

**按端点拆码（同文案不同形态，禁止强行复用）**：

- `chunk not found`：读面 404 `CHUNK_NOT_FOUND_READ`、写守卫 404 `CHUNK_NOT_FOUND_WRITE`、生成问题重生 400 `CHUNK_NOT_FOUND_REGENERATE`；B5 的 `CHUNK_NOT_FOUND`(0049, 500) 继续服务文件代理 500 面。
- `record not found`：404 `RECORD_NOT_FOUND`（B5）与回滚修订 400 `RECORD_NOT_FOUND_BAD_REQUEST`。
- `Chunk not found` 与 `chunk not found` 的大小写差异按端点保留。

**上游诊断去文本化**：Jackson/provider/模型运行时的 `e.getMessage()` 不再拼进用户文案（`QUESTION_*` / `SUMMARY_*` / `EMBEDDING_GENERATION_FAILED`），原始异常进日志；知识库配置损坏仍以 `invalid chunkingConfig` 指认字段。生成问题/摘要链路里上游 `BizException` 若已带业务码则透传，否则收敛为稳定码。

**知识库访问守卫复用**：wiki 与 chunk 守卫沿用 B5 的 `KB_NOT_FOUND` / `KB_ACCESS_DENIED` / `KB_OWNERSHIP_REQUIRED`（同一场景，不另造码）。

## wiki（27 码；模块 011，1+001+011+序号）

**WikiCode（1001011001-1001011028）**：页面与修订 9（page_type/status/slug/not found/conflict/version/revision/revert-current）、文件夹 5（ID 必填/not found/页面 not found 小写面/名称冲突/非空）、请求体 2（带详情/上游解析失败）、维护 2、图谱与检索 5、KB 访问与内部错误 4。

**映射规则**：`WikiErrorMapper` 按异常类型给码（`WikiFolderNotFoundException`→FOLDER_NOT_FOUND 404/1003、`WikiPageNotFoundException`→PAGE_NOT_FOUND_LOWER 404/1003、`WikiFolderConflictException`→FOLDER_CONFLICT 409/1005、`WikiFolderNotEmptyException`→FOLDER_NOT_EMPTY 409/1005），其余 RuntimeException → `INTERNAL_ERROR` 500/1007 且原始诊断只进日志；已带业务码的异常原样上抛。

**文案变更**：KB 未启用 wiki 的 400 由嵌套前缀 `error code: 400, error message: …` 改为纯业务文案（`WikiHttpContractTest` 同步）；其余英文文案逐字保留。

## session（101 码；模块 018，1+001+018+序号）

**覆盖**：会话与消息、产物下载、续传流、停止、steer 队列、临时附件上传/预览、QA 请求解析、标题生成、消息建议、资源 URL 模式、分页详情。

**关键行**：

| 旧码 | 旧业务场景 | 新 DomainCode | 新十位码 | HTTP | 仓内消费者 | 金片 | 兼容验证 |
|---|---|---|---|---|---|---|---|
| 1000 | 分页参数（会话列表） | PAGINATION_INVALID + DETAIL_FIELD_* | 1001018096-98 | 400 | 无 | `session-list-page-abc/neg/size-over/size-abc` | 码 1000；details 改由 `LocalizedText` 渲染 |
| 1003 | 会话不可见（大小写两种面） | SESSION_NOT_FOUND / SESSION_NOT_FOUND_UPPER | 1001018003/04 | 404 | 无 | `session-*`、`g6-*` | 与既有文字逐字一致 |
| 1007 | 渠道会话列表需管理员（旧文案带嵌套前缀） | CHANNEL_LIST_ADMIN_REQUIRED | 1001018025 | 500 | 无 | `session-list-viewer-api` | 去嵌套前缀，500/1007 不变 |
| 1000 | 停止参数/归属校验 8 点（原 `AppError.ofHttpStatus`） | SESSION_ID_REQUIRED / MESSAGE_ID_REQUIRED / UNAUTHORIZED / MESSAGE_NOT_FOUND_UPPER / MESSAGE_NOT_IN_SESSION / SESSION_NOT_FOUND_UPPER / ACCESS_DENIED / STOP_EVENT_WRITE_FAILED | 1001018008-13 | 400/401/403/404/500 | 无 | `g6-stop-*` | 文案逐字保留，`ofHttpStatus` 退役 |
| 1000 | steer 队列与冲突 | STEER_* 15 码 | 1001018061-75 | 400/404/409/500/503 | 无 | `st-*` | 状态码与文案保持 |
| 1000 | 临时附件校验/读取 | TEMP_* 14 码 | 1001018076-90 | 400/404/500 | 无 | `att-*` | `file size must be between 1 byte and 50MB` / `unsupported file type: .exe` 逐字保持 |
| 1000 | QA 附件批量校验 | QA_ATTACHMENT_COUNT_EXCEEDED / TOO_LARGE / TOTAL_TOO_LARGE | 1001018099-101 | 400 | 无 | 无 | 原 `IllegalArgumentException` 源头化 |
| 1000 | 资源 URL 模式（会话面） | RESOURCE_MODE_FORBIDDEN / RESOURCE_MODE_INVALID | 1001018092/93 | 403/400 | 无 | `msg-load-urls-bogus` | 参数 `{0}` 回显原值，逐字保持 |

**源头化与去文本化**：

- `MessageSuggestionRequestService.writeError` 删除英文子串分派，改类型/业务码分派；建议服务 5 处 `IllegalArgumentException` 改为直接抛业务码。
- `TemporaryDocumentService` 的 5 处输入校验由 `IllegalArgumentException` 改为业务码；建行失败改 500 稳定码（原 DB 诊断回显 400 已消除）。
- `SessionKnowledgeQaService` 管线错误 → `QA_PIPELINE_FAILED`（原嵌套 `error code: 1003…` 文案只进日志）。
- `MessageHistoryService`/`QaRequestParser`/`QaRequestBinder` 的 Jackson、data URL、模型运行时诊断只进日志。
- 两处 `MessageFormat` 单引号（`field ''{0}'' is required`）已转义。

**分类备注**：`SteerController` 的 `steerEventsOr503/500` 助手以参数收业务码（`BizException.of(code, …)`），清单生成器按首参形态记为 `expression` 2 行——两点均已带业务码。

## model-runtime（18 码；模块 020，1+001+020+序号）

**覆盖**：25 个厂商的配置校验（71 个创建点按场景归一为 8 码，厂商展示名作为 `{0}` 参数）+ Remote API 出站/响应读取 10 码。

| 旧码 | 旧业务场景 | 新 DomainCode | 新十位码 | HTTP | 仓内消费者 | 金片 | 兼容验证 |
|---|---|---|---|---|---|---|---|
| 1000 | 厂商 API 密钥缺失（25 处） | API_KEY_REQUIRED | 1001020001 | 400 | 模型保存/连接测试 | `md-chat-bad-source`（source 面） | 模板 `API key is required for {0}` 逐字保留 |
| 1000 | 厂商模型名缺失（20 处） | MODEL_NAME_REQUIRED | 1001020002 | 400 | 同上 | — | 逐字 |
| 1000 | 厂商 base URL 缺失（10 处） | BASE_URL_REQUIRED | 1001020003 | 400 | 同上 | — | 逐字 |
| 1000 | Azure 部署名/终结点缺失 | DEPLOYMENT_NAME_REQUIRED / AZURE_ENDPOINT_REQUIRED | 1001020004/05 | 400 | 同上 | — | 逐字 |
| 1000 | 空模型/空配置/未知 source | MODEL_NIL / CHAT_CONFIG_REQUIRED / CHAT_SOURCE_UNSUPPORTED | 1001020006/07/08 | 400 | 模型调试 | `md-chat-bad-source` | `unsupported chat model source: {0}` 逐字 |
| 1000 | baseURL SSRF 校验（构造期） | BASE_URL_SSRF_FAILED | 1001020009 | 400 | 模型保存/连接测试 | — | 逐字 |
| 1007 | endpoint SSRF / 序列化 / 建请求 / 发送 / 中断 / 读响应 / 解析响应 / 空响应 | ENDPOINT_SSRF_FAILED / REQUEST_* / RESPONSE_* | 1001020010-17 | 500 | 调试/问答链路 | — | 上游 body 与状态码只进日志 |
| 1007 | provider 返回非 200（含多模态降级后仍失败） | PROVIDER_REQUEST_FAILED | 1001020018 | 500 | 调试/问答链路 | — | 响应体不再进用户文案 |

**源头化与去文本化**：`statusError` 仍用于日志与多模态重试判定，不再作为用户 message；`RemoteApiChatTest` 改钉业务码。`ModelRuntimeAssembler` 对**已带业务码**的异常改为原样上抛（不再用 `appError().message()` 摊平成派生 key），未带码的旧诊断保持原行为。

**Agent 内部诊断**：新增 `agent.tool.ErrorTexts`，经 `ToolRegistry` / `AgentEngine` / `ActPhase` / `ToolBatchExecutor` 注入 `ErrorMessageRenderer`，按 `Locale.ENGLISH` 渲染；未注入时保留静态 `wireText` 口径。`AgentEngineFactoryImpl` 经 `ObjectProvider<ErrorMessageRenderer>` 接线，工具结果不再出现 `code_<业务码>`。

**调试面**：`ModelDebugController` 对业务码异常按英文渲染（诊断面不随请求语言），其余异常原文透出；`md-chat-bad-source` 金片零漂移。

## model / vectorstore / retrieval-engine（B8，63 码）

**ModelCode（模块 006，41 码）**：模型 CRUD（工作区/模型 ID 必填、not found、状态闸门三码、内置模型四道权限/删除守卫、凭据字段两码、`MODEL_IN_USE` legacy 2300、SSRF 指引）+ 调试端点 21 态（输入/文档/文件/模型类型/图片/音频/options 类型与范围/documents 格式/`field ''{0}'' is required`）+ Ollama 管理 5 码。

**VectorStoreCode（模块 007，14 码）**：请求体/未认证/env 只读/not found/重复两码（409/1005）/连接测试/仍被绑定/配置解析/字段必填/名称与 tenant/引擎类型/测试不支持。域名下的 `validation(name/tenant/engine/test)` 四码 legacy **1010**（沿用 `AppError.validation`），其余 1000。

**RetrievalCode（模块 021，8 码）**：多知识库嵌入模型不一致、2200 两态（绑定不可用/上下文缺工作区）、2201 两态（库不可用/组检索失败）、内部失败、连接测试两码。**2200/2201 旧值保持不变**。

**关键行**：

| 旧码 | 旧业务场景 | 新 DomainCode | 新十位码 | HTTP | 金片/消费者 |
|---|---|---|---|---|---|
| 2300 | 模型被 KB/Agent/长期记忆引用 | ModelCode.MODEL_IN_USE | 1001006013 | 400 | `details` 原样保留 |
| 1010 | 向量库域校验（名称/tenant/引擎/测试不支持） | VectorStoreCode 四码 | 1001007011-14 | 400 | `vs-create-sqlite` 等 |
| 2200 | 知识库绑定的向量库不可用 / 上下文缺工作区 | RetrievalCode.STORE_BINDING_UNAVAILABLE / TENANT_CONTEXT_MISSING | 1001021002/03 | 400 | `HybridSearchServiceStoreGroupTest` |
| 2201 | 向量库不可用 / 组检索失败 | RetrievalCode.STORE_UNAVAILABLE / STORE_RETRIEVAL_FAILED | 1001021004/05 | 400 | 同上 |
| 1000 | 模型 Base URL SSRF | ModelCode.SSRF_BLOCKED | 1001006014 | 400 | `model-create-ssrf`（文案改七语种模板，白名单指引保留） |
| 1007 | Ollama 列表/状态/不可用 | ModelCode.OLLAMA_* | 1001006037/38/41 | 500 | `w5b-ollama-*-down`（上游诊断只进日志） |

**保留与排除**：
- 向量库连接器（`ConnectorFailure`）给的是面向管理员的固定诊断（如 `failed to connect to elasticsearch: …`），**原样保留**，不按原始 Java 异常处理。
- 向量库创建期的连接测试失败改为稳定文案（`connection test failed. Ensure the server is reachable before saving.`），上游原因进日志。
- 两个 `validation(message)` 漏斗（`VectorStore.validate` 的配置字段校验、`VectorStoreConfigService` 的索引/HNSW 校验）仍是纯文案出口，登记待 B13/B15 统一。
- `VectorStoreController.validator(String...)` 的必填字段列表仍是纯文案漏斗（字段集合动态），同上。

## mcp（B10，77 码；模块 014，1+001+014+序号）

**覆盖**：MCP 服务 CRUD/连接测试/工具与资源读取、目录快照（含 refresh 与 OAuth 信号）、OAuth 授权流程（发起/状态/决议/撤销）、工具审批决议（HTTP 与 embed 委托两入口）、逐工具审批策略、出站 URL SSRF、embed 请求体解析。110 个创建点全部收敛：108 行 `of` 字面形态 + 1 行参数化 `of`（`McpMetadataService.refreshFailure(McpCode, …)` 按步骤传码，同 B7 steer 助手先例）。

**关键行**：

| 旧码 | 旧业务场景 | 新 McpCode | 新十位码 | HTTP | 金片/消费者 | 兼容验证 |
|---|---|---|---|---|---|---|
| 1003 | 服务不存在（读/refresh/usage/credentials 四面） | SERVICE_NOT_FOUND | 1001014002 | 404 | `mcp-not-found.json`、`McpHttpContractTest`×2、`McpOAuthControllerTest` | en 逐字保留 |
| 1007 | 服务不存在（update/delete 内部面） | SERVICE_LOOKUP_FAILED | 1001014003 | 500 | 无 | 与 404 面同文案拆码 |
| 1007 | 工具读取三层拼接链 | TOOLS_FETCH_FAILED {0} + CLIENT_CREATE_FAILED {0} | 1001014020/12 | 500 | `mcp-tools.json` | 底层 `McpException`（协议诊断，动态服务名）无码原文作参数，en 渲染链逐字节一致 |
| 1000 | 连接测试失败信息 | （McpTestResult 载荷，非错误信封） | — | 200 | `mcp-test.json` | `Test failed: {0}` 保持英文直出；`McpClientManager` 的 `McpException` 原样；rawMessage 升级为 en 渲染保字节 |
| 1000 | 凭据字段白名单 | UNKNOWN_CREDENTIAL_FIELD {0} | 1001014011 | 400 | `mcp-credentials-bad-field.json` | controller 面参数经 LogSanitizer，service 面原始值 |
| 1000 | 出站 URL SSRF 用户面 | SSRF_BLOCKED {0}（B8 同款白名单指引模板） | 1001014022 | 400 | `mcp-create-ssrf-rejected.json`（message-only 重录） | 中文拼接文案退役，拒绝细节进日志；`McpHttpContractTest` 两处断言同步改英文 |
| 1007 | catch-all 兜底（create/list/update/fetch/delete/tools/resources/credentials×2/policy-list 10 点） | *_FAILED {0} 10 码 | 1001014015-25 | 500 | — | {0} 参数 = 上游异常按 en-US 渲染（`McpControllerSupport.rawMessage(e, renderer)`） |
| 1001/1002/1005/1008 | OAuth 元数据/共享刷新门禁/连接变更/存储不可用 | METADATA_* 4 码 | 1001014036-38/37 | 401/403/409/503 | `McpHttpContractTest`（403/404 面） | en 逐字；`McpMetadataException` 工厂直接收码，kind 保留供 handler 重映射 |
| 400 | 目录无效或超限 | METADATA_INVALID_OR_TOO_LARGE | 1001014039 | 400 | 无 | Kind.TOO_LARGE/INVALID_TOOLS 共码 |
| 400 | OAuth required 专用可操作文案 | METADATA_OAUTH_REQUIRED | 1001014040 | 400 | `McpMetadataOAuthSignalTest`/`ErrorMappingTest`（改钉码） | detail = RFC 9728 广告，协议字段不翻译 |
| 400 | 刷新通用兜底 | METADATA_REFRESH_FAILED | 1001014041 | 400 | 无 | handler OTHER 分支；refreshFailure 的连接/列目录两码（1001014045/46）是内部链路追踪，用户面被本行覆盖 |
| 1001 | authentication required（OAuth 流 5 点） | OAUTH_AUTH_REQUIRED | 1001014047 | 401 | `McpOAuthControllerTest` | en 逐字 |
| 1010 | redirect_uri/service_id 必填、非 OAuth 服务（AppError.validation 三处） | OAUTH_REDIRECT_URI_REQUIRED / OAUTH_SERVICE_ID_REQUIRED / OAUTH_NOT_CONFIGURED | 1001014048/52/49 | 400 | `McpOAuthControllerTest` | legacy 1010 显式登记 |
| 400 | 授权未完成 / decision 取值 / workspace mismatch | OAUTH_NOT_COMPLETED(409/1005) / OAUTH_DECISION_INVALID / WORKSPACE_MISMATCH（OAuth 与审批决议共码） | 1001014055/53/60 | 409/400/400 | 无 | en 逐字 |
| 1003/400 | pending 授权/审批的 not found 与 already resolved | OAUTH_PENDING_NOT_FOUND / OAUTH_ALREADY_RESOLVED / APPROVAL_PENDING_NOT_FOUND / APPROVAL_ALREADY_RESOLVED | 1001014058/59/65/66 | 404/400 | `AgentToolApprovalControllerTest`（改钉码） | authorization（OAuth 面）与 approval（审批面）同结构文案拆四码；user mismatch 的 prompt/approval 尾词拆两码 |
| 1007 | OAuth gate / 审批 gate 未配置 | OAUTH_GATE_NOT_CONFIGURED / APPROVAL_GATE_NOT_CONFIGURED | 1001014057/63 | 500 | `McpOAuthControllerTest` | 文案不同拆码 |
| 1000 | require_approval or enabled（service/repo/controller 三点） | TOOL_POLICY_FIELD_REQUIRED | 1001014072 | 400 | `McpHttpContractTest` | en 逐字 |
| 1003 | mcp service not found（审批策略面小写 m） | TOOL_POLICY_SERVICE_NOT_FOUND | 1001014073 | 404 | `McpHttpContractTest`（contains "not found"） | 与大写面拆码；catch 透传已带码异常 |
| 1010 | authType 取值不认识 | AUTH_TYPE_INVALID | 1001014077 | 400 | 无 | 原文含动态值收敛为无参稳定文案（raw 进日志）；legacy 1010 对齐域校验族 |
| — | 空 body（JSON 解析） | FrameworkCode.JSON_EMPTY_BODY（复用，不另造码） | 1001001026 | 400 | — | 与 vectorstore 同构；`JsonBodyErrors.EMPTY_BODY` 常量引用退役 |

**rawMessage 升级（本批机制改动）**：`McpControllerSupport.rawMessage(e, renderer)` 对带业务码异常按 en-US 渲染（兜底文案的 {0} 参数不得透出派生 key），无码异常保持原文；`McpServiceAdminController`/`McpServiceController`/`McpCredentialsController`/`McpUsageInstructionsGenerator` 构造注入 `ErrorMessageRenderer`（B9 ModelDebugController 先例）。

**保留与排除**：
- `McpTestResult.message`（连接测试业务结果载荷，200 响应 data 内）不走错误信封渲染面：`Test failed: {0}`、`Connection failed`、`Initialization failed`、OAuth required 提示保持英文直出（金片 `mcp-test.json` 钉动态 DNS 诊断）。
- `McpServiceUrls` 的固定文案（`MCP service is required` / `MCP service URL failed SSRF validation: …`）是协议层契约，原样保留；admin controller 两个 `badRequest(e.getMessage())` 收敛为 `OUTBOUND_URL_INVALID` 稳定文案，上游诊断进日志。
- `McpClientManager` 的 `MCP service {name} is not enabled`（协议诊断，动态服务名）保持原文，作为模板参数透出。
- `JsonBodyErrors.EMPTY_BODY` 常量在 mcp 域的 7 处引用全部改指 `FrameworkCode.JSON_EMPTY_BODY`（framework en 文案与之逐字一致）。
- `MSG_*` 哨兵常量（McpMetadataException）保留（注释定位为诊断/日志用，无运行时消费者）。

**新增**：`McpErrorI18nContractTest` 5 条（七语种渲染 / mcp-tools 三层拼接链字节 / legacy 家族对账 / SSRF 指引 / OAuth detail 协议字段）。

## datasource（B11，33 码；模块 012）

**覆盖**：数据源 CRUD、连接/裸凭据试连、资源与祖先、同步控制与日志、知识库归属守卫、凭据子资源、自动标签入口。52 个基线创建点全部收敛（含 11 处 `e.getMessage()`）。

**关键行**：

| 旧码 | 旧业务场景 | 新 DataSourceCode | 新十位码 | HTTP | 金片/消费者 | 兼容验证 |
|---|---|---|---|---|---|---|
| 1001 | 工作区上下文缺失 / unauthorized | WORKSPACE_CONTEXT_MISSING / UNAUTHORIZED | 1001012002/01 | 401 | `ds-*` 认证面 | 两段文案分码 |
| 1000 | 请求体与参数校验 | INVALID_REQUEST / VALIDATE_CREDENTIALS_REQUIRED / LIST_LIMIT_RANGE / KB_ID_REQUIRED | 1001012007/08/09/10 | 400 | `ds-create-no-body`、`ds-logs-bad-limit` | `{0}` 数字走 String.valueOf |
| 1003 | 数据源/知识库/同步日志不存在 | DATA_SOURCE_NOT_FOUND / KB_NOT_FOUND / SYNC_LOG_NOT_FOUND | 1001012004/05/06 | 404 | `ds-unknown-id`、`ds-create-bad-kb`、`ds-log-unknown` | en 逐字 |
| 1002 | 归属不符 / API-Key 白名单拒绝 | ACCESS_DENIED（白名单拒绝改为原样上抛已带码异常） | 1001012003 | 403 | `ds-create-forbidden` | 白名单面不再包装派生 key |
| 1007 | 列表/删除/查询失败 | LIST_FAILED / DELETE_FAILED / LOOKUP_FAILED | 1001012016/17/18 | 500 | — | 兜底文案稳定，原始异常进日志 |
| 1000 | 连接器类型未注册 / 配置非法 / 凭据无效 / 资源不存在 | CONNECTOR_* 6 码 | 1001012026-31 | 400 | `ds-create-bad-connector`、`ds-create-bad-creds` | 按 `ConnectorException` 子类归一；细节字段作 `{0}` |
| 1000 | 未知上游异常 | OPERATION_FAILED | 1001012024 | 400 | — | 原文只进日志（连接/凭据敏感审查） |

**源头化**：`DataSourceException` 增加可选 `DataSourceCode`（服务哨兵与仓储 NotFound 携带码），控制器经 `DataSourceErrors.failure` 统一映射；连接器 `InvalidConfig`/`InvalidCredentials`/`ResourceNotFound` 增加 `detail()`/`path()` 访问器。

**保留与排除**：连接器固定诊断（如 `data source is nil`）仍是内部哨兵文本，只随日志出现；`ConnectorException` 的未知子类收敛为 `data source connection failed`。

## channel（B11，54 码；模块 017）

**覆盖**：embed 渠道管理面/公开面、访客会话门、换票拒绝、IM 渠道 CRUD 与微信扫码。27 个基线创建点全部收敛，并把三个纯文案漏斗（`plainError`/`plain`/`EmbedError`）改为携带业务码。

**关键行**：

| 旧码 | 旧业务场景 | 新 ChannelCode | 新十位码 | HTTP | 金片/消费者 | 兼容验证 |
|---|---|---|---|---|---|---|
| 1003 | embed 渠道不存在 / 访客会话不存在 / 分块不存在 | EMBED_CHANNEL_NOT_FOUND / SESSION_NOT_FOUND / CHUNK_NOT_FOUND | 1001017005/15/25 | 404 | `emb-mgmt-*-404`、`emb-pub-load-404`、`emb-pub-chunk-404` | en 逐字 |
| 1002 | 渠道禁用 / 会话越界 / 签名无效 / 分块越权 / 客户停用 | EMBED_CHANNEL_DISABLED 等 6 码 | 1001017006/16/17/26/27 | 403 | `emb-mgmt-preview-disabled`、`emb-pub-load-badsig`、`emb-pub-chunk-forbidden` | 按端点拆码 |
| 1000 | 请求体/事件/访客 id/渠道配置校验 | INVALID_JSON / INVALID_REQUEST_BODY / UNSUPPORTED_EVENT_TYPE / INVALID_VISITOR_ID / ALLOWED_ORIGIN_* / WEBHOOK_URL_INVALID / LAUNCHER_ICON_INVALID | 1001017002/03/19/18/08-13 | 400 | `emb-mgmt-create-bad-icon`、`emb-mgmt-create-bad-origin`、`emb-mgmt-update-bad-webhook` | 校验细节作 `{0}`；渠道校验文案从 service 迁到码 |
| 1002 | 换票 required 无断言 | TICKET_CUSTOMER_TOKEN_REQUIRED | 1001017033 | 403 | `emb-pub-exchange-req-nobody` | 与访客会话门的 401 拆码 |
| 1001 | 换票断言无效 | TICKET_CUSTOMER_TOKEN_INVALID | 1001017034 | 401 | — | — |
| 1007 | 公开面/管理面兜底 | OPERATION_FAILED / SESSION_*_FAILED / SUGGESTED_QUESTIONS_FAILED | 1001017007/22/23/28-32 | 500 | — | 兜底文案稳定 |
| 1005 | 重复 bot | DUPLICATE_BOT `{0}` `{1}` | 1001017038 | 409 | `ImContractTest` | 渠道名（已带引号）与 id 作参数 |
| 1007 | 微信扫码接缝/出站失败 | QRCODE_GENERATE_UNWIRED / QRCODE_GENERATE_FAILED `{0}` | 1001017049/50 | 500 | `ImChannelWechatQrcodeTest`（改钉码） | 上游诊断作参数 |

**保留与排除**：`EmbedAuthFilter` 的纯字符串 `{"error":…}` 写出（publish token/origin/customer token）属于非 BizException 出口，留 B13；第三方 IM ACK 原文不动。

## storage（B11，24 码；模块 005）

**覆盖**：存储后端 CRUD/连接测试/SSRF/引用守卫、字段校验、存储引擎能力面。29 个基线创建点全部收敛。

| 旧码 | 旧业务场景 | 新 StorageCode | 新十位码 | HTTP | 金片 | 兼容验证 |
|---|---|---|---|---|---|---|
| 1010 | tenant/name/provider/status/path_prefix/字段必填 | 7 码 | 1001005001-07 | 400 | `sb-create-badprovider`、`sb-create-badstatus`、`sb-create-minio-missing`、`sb-create-path-traversal` | legacy 1010 显式登记 |
| 1000 | endpoint SSRF / 连接测试失败 | ENDPOINT_SSRF_BLOCKED / CONNECTION_TEST_FAILED | 1001005008/09 | 400 | `sb-create-oss-ssrf`、`sb-test-raw-ssrf` | details 保留清洗后诊断（对外契约） |
| 1005 | 同名冲突 | NAME_CONFLICT | 1001005010 | 409 | `sb-create-dupname` | — |
| 1003 | 存储后端不存在 | NOT_FOUND | 1001005011 | 404 | `sb-get-404`、`sb-test-byid-404` | — |
| 1000 | env 只读/不可变/禁用与删除守卫 | ENV_READONLY / LOCATION_IMMUTABLE / CANNOT_DISABLE / CANNOT_DELETE_DEFAULT / HAS_KB_BINDINGS / HAS_ACTIVE_RESOURCES / LEGACY_CANNOT_DELETE / ONLY_ACTIVE_DEFAULT | 1001005012-19 | 400 | `sb-update-readonly-env`、`sb-update-immutable`、`sb-delete-default`、`sb-setdefault-disabled` | 计数参数 `{0}` 走 String.valueOf |
| 1000 | 请求体缺 name/provider | NAME/PROVIDER/BOTH 三码 | 1001005020-22 | 400 | `sb-create-empty` | 多字段换行模板 |
| 1000/1002 | 引擎检查坏请求体/禁用引擎 | ENGINE_CHECK_BODY_INVALID / ENGINE_DISABLED | 1001005023/24 | 400/403 | `sys-storage-check-badjson`（message+details 重录）、`sys-storage-check-bogus`（message 重录） | 原中文文案转英文默认 |

**机制**：`StorageBackendReadService` 注入 `ErrorMessageRenderer`，连通性 200 结果载荷显式 en-US 渲染（带码异常不再输出派生 key）。

## websearch（B11，25 码；模块 008）

**覆盖**：provider 配置校验、凭据管理、连通性测试入口。16 个基线创建点全部收敛。

| 旧码 | 旧业务场景 | 新 WebSearchCode | 新十位码 | HTTP | 金片/消费者 | 兼容验证 |
|---|---|---|---|---|---|---|
| 1007 | provider 类型/参数校验 | INVALID_PROVIDER_TYPE / API_KEY_REQUIRED `{0}` / ENGINE_ID_REQUIRED / ZHIPU_* / METASO_SCOPE_INVALID / BOCHA_FRESHNESS_INVALID / SEARXNG_* | 1001008002-11 | 500 | `wsp-create-bad-type`、`wsp-create-brave-nokey`、`wsp-create-zhipu-badengine`、`wsp-create-searxng-nourl/ssrf` | `ProviderConfigException` 携带码+参数，`getMessage()` 保留英文供 200 测试载荷 |
| 1007 | 代理 SSRF | PROXY_URL_BLOCKED `{0}` | 1001008025 | 500 | `wsp-create-badproxy` | 原因取自 cause |
| 1007 | 服务层 provider 不存在/凭据字段 | SERVICE_PROVIDER_NOT_FOUND / SERVICE_UNKNOWN_CREDENTIAL_FIELD | 1001008012/13 | 500 | — | 与请求面拆码 |
| 1007 | 创建/更新/删除兜底 | CREATE_FAILED / UPDATE_FAILED / DELETE_FAILED | 1001008014-16 | 500 | `wsp-create-empty` | — |
| 1000 | 凭据面 Workspace/未知字段/请求体 | WORKSPACE_ID_REQUIRED / UNKNOWN_CREDENTIAL_FIELD / NAME+PROVIDER 三码 | 1001008017-24 | 400 | `wsp-cred-delete-badfield`、`wsp-cred-put-badjson` | — |
| 1003 | 凭据面 provider 不存在 | NOT_FOUND | 1001008018 | 404 | `wsp-cred-put-404` | — |
| 1007 | 凭据更新/清空失败 | CREDENTIALS_UPDATE_FAILED `{0}` / CREDENTIALS_CLEAR_FAILED `{0}` | 1001008020/21 | 500 | — | 上游原文作参数（管理面诊断） |

**保留与排除**：`PureNotFound` / `TenantMissing` / `TestFailure` 是本控制器私有的非 BizException 出口（纯字符串 404/401 与 200 测试失败体），留 B13；连通性测试的 200 载荷保持英文直出。

## agentmanagement / initialization / memory / favorite / audit / config（B12，95 点）

**覆盖**：智能体 CRUD 与建议问题配置校验、技能目录；初始化配置读写、模型连通性测试、文本关系提取；记忆条目/主题/文档/设置；收藏增删查；审计流与知识库活动；路由策略的工作区上下文校验。95 个基线创建点全部收敛。

| 域 | 模块 | 码数 | 关键点 |
|---|---|---:|---|
| agentmanagement | 013 | 29 | `AgentManagementCode`：建议问题 9 条校验改为 `SuggestionError(code,args)`（`AgentConfigJson.validateSuggestions` 返回码而非字符串）；技能异常按类型映射（校验/重名/平台只读/引用中），slug/name 冲突细节进 details |
| initialization | 004 | 30 | `InitializationCode`（1001004022-051，接 SystemCode 021 之后）：中文存量文案转英文默认，9 份金片 message-only 重录；`requireModel(id, code)`；SSRF 指引改为七语种模板（label/reason/host 三段参数） |
| memory | 015 | 22 | `fail(err, MemoryCode fallback)` 漏斗：16 个端点兜底码 + 冲突/敏感内容/禁用/无主体；原始异常进 details 与日志 |
| favorite | 016 | 5 | 请求体 details 保留解析器原文；两个 401 防御位拆码 |
| audit | 009 | 6 | `workspace id` 校验保持 legacy 1010；服务异常 message 稳定化、原始诊断进 details |
| config | 004 | 4 | `ConfigCode`（1001004061-064）：路由拦截器的 workspace 校验四态 |

**金片**：`init-put-config-{embedding-change,llm-missing}`、`w5b-{mm-missing-vlm,mm-minio-incomplete,mm-cos-incomplete,mm-badstorage,mm-badtype,extract-badbody,extract-toolong,extract-model-missing,fabritext-model-missing,rerank-missing,asr-missing,embedding-ssrf,remote-check-ssrf}` 共 15 份 message/details-only 重录（码与 HTTP 状态不变，逐文件核对）。

**保留与排除**：`memory-settings-required` 的 details（`enabled: 不能为空`）来自设置项绑定器，属字段级校验文案，随 B13 Validation 批次统一；`w5b-asr-modelmissing` 的中文位于 200 业务载荷（上游 ASR 诊断），按非信封出口保留。

## B13a：过滤器直写面（EmbedAuthFilter，6 码；模块 017）

**覆盖**：`EmbedAuthFilter` 的 14 处 `{"error":...}` 直写（channel_id/发布令牌/visitor/origin/token/渠道禁用/换票/限流/日限额/工作区不可用）。新增 `framework/web/error/StaticErrorRenderer` 供无 Handler 出口复用 renderer 与请求 Locale；复用 `ChannelCode` 既有 4 码。金片 `emb-pub-*` 逐字节未变；新增 `EmbedContractTest.filterErrorsRenderRequestLocale` 钉住中文头渲染与默认英文回落。

**未迁移（B13b/c/d）**：`AuthFilter`/`WsAuthService`/`APIKeyAuthChannel`/`APIKeyGateResponses`（认证链）、`RoutePolicyInterceptor` 直写、`FileServeHttp`/`FileProxyService`（文件服务）、SSE 14 条、后台落库 12 条、Validation 自定义 56 处。

## B13b/c/d：非 BizException 出口收官

**B13b 认证/路由/文件服务**：`AuthCode` 追加 18 码（1001003068-085：路径穿越/认证头/API Key 五态/工作区必填与切换/外部用户三态），`ConfigCode` 追加 3 码（角色不足/系统管理员/无路由策略），`StorageCode` 追加 9 码（1001005025-033：文件参数/路径/租户/签名/上下文/资源与文件越权）。`WsAuthService` 与 `AuthFilter` 统一为「请求 Locale + 业务码」写出（单键 `{"error":…}`、`{"code":"TENANT_REQUIRED","error":…}` 双键形态不变）；`ApiKeyAuthResult.Rejected` 改携带码与参数；`APIKeyGateResponses`、`RoutePolicyInterceptor`、`FileServeHttp`/`FileProxyService`/`FileProxyController` 同步。`FileTransport` 412/416 与 `404 page not found` 属 HTTP 协议面，保持原文。

**B13c SSE**：`AgentEngine` 的 EVENT_ERROR 与终态 extra.error 改为「链上有带码异常才 wireText（前缀+渲染），否则保留最外层 message」；`SessionAgentQaService` 的起流前失败用 `StaticErrorRenderer.wireTextEnglish`（该回退无请求 Locale，主链 QaTurnExecutor 仍按请求 Locale）。IM 兜底文案（`ImFormat`）、平台 ACK、OAuth fragment 重定向、provider 原始 ERROR 文本按第三方/协议面排除。

**B13d Validation 与残留扫描**：56 处自定义 `message=` 中文统一为英文固定句式（`不能为空`→`must not be blank`、`必须为正整数`→`must be a positive integer`、枚举型 `必须为 X 或 Y`→`must be X or Y`），`PageParams` 的上下限文案同步；受影响 34 份金片仅替换 details 文本。`KnowledgeParseService` 三处「用户已取消解析」→ `parse cancelled by user`（2 份金片重录）。扫描结果：错误创建上下文（BizException/AppError/错误写出）中文 **0**；剩余中文分桶为内部日志/启动提示、连接器内容模板、IM 兜底、200 测试面板结果载荷（ModelConnectivity/StorageConnectivity/Ollama），均非错误信封出口。

## B14 预研（未完成，已回退）

**改动落点**：`ErrorResponseCodeMapper` 身份切换（已登记码直接输出十位）；前端 2005/2200/2201/2300/2400/2401 五处分支；`RoutePolicyInterceptor` 的 `forbiddenEnvelope` 需从写死 1002 改为按 `ConfigCode` 输出；`FaqContractTest`/`KnowledgeSearchMoveContractTest` 的 epoch 掩码需排除 `code` 键。

**关键教训**：不能用「旧码 + 文案」反推新码——同一文案在不同端点对应不同码（`Invalid request parameters` 1001001011/1001004015/1001013004；`password must be 8-32…` 1001003014/1001003016；`session not found` 1001017015/1001018003；`knowledge base not found` 1001004023/1001010002/1001012005/1001009001）。正确路径是 B14-0：把全部契约测试接到单一 `contract.refresh` 开关，一次由真实响应重写金片，再做「仅 code 变化」的机械审计。

## 尚无消费者证据的旧码段

- 2100-2103（Agent 校验族）：B4 处置；B0 清单证实前端无分支、金片无引用。
- 2403（分块预览超时）：已处置（B6）；前端无分支；金片 `cprev-oversize.json` 只含 2402。
- 2000-2004（tenant 族）：B4b 处置；唯一金片 2005（ct-create-disabled.json）+ 前端 2005 分支（tenant/index.ts:291）。
