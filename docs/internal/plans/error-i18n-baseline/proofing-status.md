# 错误文案翻译校对状态（B15 交付）

> 编制日期：2026-12-04
> 范围：`backend/framework/src/main/resources/i18n/messages*` 与
> `backend/app/src/main/resources/i18n/app-messages*`（默认英文 + 七语种）
> 口径：B15 第 3/4 条——“机器翻译只生成初稿；Agent 不得把机器翻译标记为人工校对完成”。

## 1. 状态定义

| 状态 | 含义 |
|---|---|
| 工程完成 | 业务码已注册、七语种 key 对称、占位符一致、缺少 key 能被测试抓住；代码/资源可交付 |
| 发布完成 | 在工程完成之上，默认英文与 zh-CN 已经**人工**校对，其余语种按发布要求完成校对 |
| 机器初稿、未人工校对 | 资源由迁移批次生成（含机器翻译），只经结构/占位符校验，未经过人工措辞审校 |

**当前结论：工程完成；发布完成**未达成**。** 本文件不把任何机器译文标记为人工校对完成。

## 2. 资源与语种状态

| 资源 | 默认英文 | 语种 | key 数 | 结构校验 | 翻译来源 | 人工校对 |
|---|---|---|---:|---|---|---|
| `messages`（framework 通用） | `messages.properties`（31） | `en_US`（继承，0） | 31 | `FrameworkMessagesStructureTest` 3/3 | 工程手写英文 + 迁移批次 | 未完成 |
| `messages` | 同上 | `zh_CN` / `zh_HK` / `es_ES` / `pt_BR` / `ru_RU` / `th_TH` | 各 31 | 同上 | 机器初稿 | 未完成 |
| `app-messages`（业务域） | `app-messages.properties`（919） | `en_US`（继承，0） | 919 | `AppMessagesStructureTest` 2/2；`DomainCodeMessagesTest` 全量渲染 | 工程手写英文 + 迁移批次 | 未完成 |
| `app-messages` | 同上 | `zh_CN` / `zh_HK` / `es_ES` / `pt_BR` / `ru_RU` / `th_TH` | 各 919 | 同上 | 机器初稿 | 未完成 |

说明：

- `*_en_US.properties` 只作显式 locale 的继承入口，0 个独立 key；断言“显式 en-US 与默认结果一致”由资源结构测试覆盖。
- 合计 950 个默认 key（31 + 919）；六个非默认语种各覆盖 950 个 key。
- 机器初稿不等于“可发布文案”：zh-HK 目前是繁体转换稿，es/pt/ru/th 是机器翻译稿，业务措辞、术语一致性与界面语气均待人工校对。

## 3. 逐域创建点对账（工程面）

下表是 `inventory.tsv` 的创建点分布（`BizException` 调用点，不是资源 key 数），用于确认“业务域均已接入 i18n 资源面”。每个域的资源覆盖由 `DomainCodeMessagesTest` 全量证明。

| 域 | 创建点 | 资源覆盖 | 人工校对 |
|---|---:|---|---|
| agentmanagement | 34 | 已注册码 × 七语种可渲染 | 未完成 |
| audit | 7 | 同上 | 未完成 |
| auth | 171 | 同上 | 未完成 |
| channel | 22 | 同上 | 未完成 |
| config | 4 | 同上 | 未完成 |
| customer | 1 | 同上 | 未完成 |
| datasource | 50 | 同上 | 未完成 |
| favorite | 4 | 同上 | 未完成 |
| framework | 14 | 同上 | 未完成 |
| initialization | 38 | 同上 | 未完成 |
| knowledge | 371 | 同上 | 未完成 |
| mcp | 108 | 同上 | 未完成 |
| memory | 7 | 同上 | 未完成 |
| model | 60 | 同上 | 未完成 |
| model-runtime | 71 | 同上 | 未完成 |
| retrieval-engine | 10 | 同上 | 未完成 |
| session | 166 | 同上 | 未完成 |
| storage | 25 | 同上 | 未完成 |
| vectorstore | 23 | 同上 | 未完成 |
| websearch | 10 | 同上 | 未完成 |

## 4. 抽样对照（实际渲染值）

抽样码：`1001001001`（通用请求不合法，framework）、`1001001004`（资源不存在，framework）、
`1001003001`（登录凭据错误，auth）。

| 语种 | `1001001001` | `1001001004` | `1001003001` | 状态 |
|---|---|---|---|---|
| 默认 en | Invalid request | Resource not found | Invalid email or password | 工程英文，待人工审校 |
| zh-CN | 请求不合法 | 资源不存在 | 邮箱或密码错误 | 机器初稿，待人工校对 |
| zh-HK | 請求不合法 | 資源不存在 | 郵箱或密碼錯誤 | 机器初稿（繁体转换），待人工校对 |
| es-ES | Solicitud no válida | Recurso no encontrado | Correo o contraseña incorrectos | 机器初稿，待人工校对 |
| pt-BR | Solicitação inválida | Recurso não encontrado | E-mail ou senha incorretos | 机器初稿，待人工校对 |
| ru-RU | Неверный запрос | Ресурс не найден | Неверный e-mail или пароль | 机器初稿，待人工校对 |
| th-TH | คำขอไม่ถูกต้อง | ไม่พบทรัพยากร | อีเมลหรือรหัสผ่านไม่ถูกต้อง | 机器初稿，待人工校对 |

## 5. 工程证明

| 证明 | 命令 / 测试 | 结果 |
|---|---|---|
| 全部注册码 × 七语种可渲染（缺 key 即红） | `DomainCodeMessagesTest` | 全绿 |
| 资源 key 对称 / 占位符一致 / 显式 en-US 一致 | `AppMessagesStructureTest`、`FrameworkMessagesStructureTest` | 全绿 |
| 重复码 / 未注册码 / 非法模块段 | `CodeCacheTest` | 全绿 |
| expression 形态仅剩内层已注册码透传 | `python3 scripts/tools/error-i18n-inventory.py --allowlist --check` | `FORMS=expression:0 of:1168`（白名单 28/28） |
| 全量闸门 | `mvn -B clean verify` + 守卫 | 见 P0-3 提交记录 |

## 6. B15-1 旧设施清理核对

B15 的“删除迁移期纯文案 API、旧全局 ErrorCode、旧响应码映射”已于 2026-11-28 由提交
`79173b53c`（refactor(error-i18n): B15 删旧响应码设施）完成；本批执行时复核为**零残留**，
不存在可再删除的目标：

| 设施 | 复核命令 | 结果 |
|---|---|---|
| `ErrorResponseCodeMapper` | `rg 'ErrorResponseCodeMapper' backend --type java` | 0 命中 |
| 旧全局 `ErrorCode` | `rg 'class ErrorCode\\b' backend --type java` | 0 命中 |
| 域枚举 `legacyResponseCode` 字段 | `rg 'legacyResponseCode' backend --type java` | 0 命中 |
| `BizException` 纯文案工厂 | 复核类内工厂 | 只剩 `of(DomainCode, int, Object...)` |
| 旧语义 key 工厂（`badRequestI18n` 等） | `rg 'badRequestI18n\|notFoundI18n\|ofText\\(' backend --type java` | 0 命中（仅测试方法名误匹配 1 处） |

`ErrorCodeWiring` 是当前业务码集中注册点（启动期 `CodeCache.register`），不是被删除的旧设施。

## 7. 发布前待办（人工）

1. 先校对默认英文（业务措辞、术语、语气），再校对 zh-CN。
2. 以 zh-CN 的术语表为基准校对 zh-HK（繁体用词）、es-ES、pt-BR、ru-RU、th-TH。
3. 校对时逐条检查撇号（MessageFormat 单引号需写成 `''`）与 `{0}` 等占位符。
4. 本文件只能由实际完成人工校对的人把对应行的“人工校对”改为“已完成”，Agent 不代填。