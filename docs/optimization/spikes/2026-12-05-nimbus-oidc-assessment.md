# Nimbus OIDC 收编评估（M-4）

> 日期：2026-12-05
> 依据：`blueprint-p0-p1-execution-plan-2026-12-04.md` §9.5（D27）
> 结论：**当前无手写 JOSE/JWT 验证流程可收编，不引入 `oauth2-oidc-sdk`；M-4 登记为不适用。**

## 1. 证据

| 流程 | 现状 | Nimbus 可替换面 |
|---|---|---|
| auth 域 OIDC 后台登录 | `OidcService` 只做配置校验 + 授权 URL 构造；`loginWithOidc` 明确抛 `OIDC code exchange is not available in this deployment`，discovery 抓取同样未实现（`OidcService:65/134`） | 无（code exchange/JWKS/ID Token 校验不存在） |
| mcp 域 OAuth 客户端 | `AuthServerMetadata` 解析 `jwks_uri`，但**只作为元数据字段**；access/refresh token 按不透明字符串存取；`rg 'SignedJWT\|JWKSet\|IDToken\|JWTProcessor'` 在 mcp 域零命中 | 无（没有 JWT 验证/解析） |
| 会话 JWS | `jjwt`（L3 产物）+ `CustomerIdentityToken`（HS256，widget 身份断言） | 不在 M-4 范围（D27 明确“会话 JWS 与本项无关”） |

Nimbus 最新 11.39.1 存在，但引入后没有调用点；为“收编”而新增依赖属于无效重写。

## 2. 决策

- 不添加 `com.nimbusds:oauth2-oidc-sdk`；M-4 不适用（不是“暂缓”，是**没有可替换代码**）。
- 重评条件：auth OIDC 实现真实 discovery + code exchange + ID Token 校验，或 MCP OAuth 开始校验 JWT/JWKS；届时按 D27 收编，`OidcContractTest` 金片零漂移为前提。

## 3. 影响

- P1-3 交付：M-0（SDK 退回自研）、M-1（cancelled）、M-2（fail-close）已完成；M-3 自研缺口小批（cancelled 已含）；M-4 不适用。
- 14.3 不登记 Nimbus 依赖。