# 旧响应码 → 新业务码映射表（B2 起，逐批追加）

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

## customer（B2 试点，2 行）

| 旧码 | 旧业务场景 | 新 DomainCode | 新十位码 | HTTP | 仓内消费者 | 金片 | 兼容验证 | 状态 |
|---|---|---|---|---|---|---|---|---|
| 1000 | 客户管理请求体不合法 | CustomerCode.REQUEST_BODY_INVALID | 1001030001 | 400 | 无前端分支 | 无金片 | CustomerAdminErrorContractTest：400+1000 信封逐字节不变，七语种渲染 | mapped |
| 1003 | 客户不存在 | CustomerCode.CUSTOMER_NOT_FOUND | 1001030002 | 404 | 无前端分支 | 无金片 | 同上：404+1003 不变 + wire 前缀 1003 | mapped |

## 尚无消费者证据的旧码段

- 2100-2103（Agent 校验族）：B4 处置；B0 清单证实前端无分支、金片无引用。
- 2403（分块预览超时）：B6 处置；前端无分支；金片 `cprev-oversize.json` 只含 2402。
- 2000-2004（tenant 族）：B4b 处置；唯一金片 2005（ct-create-disabled.json）+ 前端 2005 分支（tenant/index.ts:291）。
