# W5 前端类型生成——执行计划

> **2026-11-26 更新**：试点已撤。`packages/api-client` 与 `apps/console/src/api/generated.ts` 无真实消费方，漂移门也未接 CI，已整体删除；后端契约仍由 W2 OpenAPI 快照门守护。待有真实域迁移需求时按本方案重建。

- **日期**：2026-11-23　**状态**：执行中（包骨架/schema 生成已完成；typecheck 与单测待修绿）
- **上游**：蓝图计划1 Task 12（`docs/blueprint/plans/2026-11-10-rebuild-01-skeleton-and-safety-net.md` §Task 12）；W2 已产出的 OpenAPI 快照门（`OpenApiExportTest` + `openapi-snapshot.json`）
- **前置事实**：frontend 单包（name `knowledage-base`，**无 workspaces**）；`frontend/src/api` 31 文件 8072 行、266 个手写 `interface/type`；springdoc 已产 `backend/app/target/openapi.json`（300 路径 / 242 schema）

---

## 0. 与蓝图 Task 12 的三处偏差（执行基线）

| 蓝图假设 | 实际执行 | 依据 |
|---|---|---|
| pnpm workspace，主应用按名导入 `@ragagent/api-client` | **孤岛包自洽**：`frontend/packages/api-client` 四脚本独立可跑；主应用试点用相对路径导入 | frontend/package.json 未配 workspaces（实测）；蓝图"偏离与待定"第 1 条本就把 workspace 接入推迟给计划 03 |
| RestResponse{code,msg,success,timestamp,data,extension} 解包 | **ApiResponse{code,message,data} 解包**：code===0 取 data，否则抛 ApiError | 当前仓库信封是 framework/web 的 ApiResponse（蓝图 RestResponse 形状在 backend 已零命中） |
| 一次性接入全部端点 | **渐进替换**：本批交付流水线 + 一个域的试点；存量 266 个手写类型按域切（auth→knowledge→session），每域金片 + 前端 817 测试护航 | 蓝图 D23 一阶段界面零变化；一次性替换 8072 行风险不成比例 |

## 1. `packages/` 落点拍板（评审重点）

`frontend/packages/api-client` 逐字来自蓝图 Task 12；`packages/` 布局服务蓝图 D10（第二阶段 console/widget 双应用共享此包）；目录本身已存在（.gitkeep + xlsx tgz）。

**拍板 A（当前执行）**：孤岛包先自洽，workspace 化（frontend/package.json 加 `workspaces:["packages/*"]`）等真实按名导入需求（widget 消费 / 按域批量替换）出现时一次做——现在只有 1 个包，动 package-lock 收益/风险不成比例。
备选 B：现在就 workspace 化（按名导入立即可用，代价是重算锁文件）。

**双应用终态设计约束（D10：第二阶段 console/widget 双应用共享本包）**——本批虽不执行拆分，以下三条保证将来零改动接入：
1. `createApiClient` 不耦合单一应用特有逻辑：登录态（getToken）与语言（getLanguage）均由调用方注入，console 与 widget 各自提供实现即可；
2. `package.json` 的 `name`（@ragagent/api-client）与导出面按"将被两个应用按名导入"预留——workspace 化时无需改本包；
3. 主应用试点接入用**相对路径但集中一处**（api 层单一入口文件引用本包），将来 workspace 化后只改这一处 import。
拆分本身（入口/路由/构建/部署）独立立项为第二阶段预研方案，不并入本批——依赖方向是拆分依赖本包，本包不依赖拆分。

## 2. 交付物与结构

```
frontend/packages/api-client/
├── package.json          gen:api / check:api / typecheck / test 四脚本
├── tsconfig.json         strict + allowImportingTsExtensions（Node strip-types 要求 .ts 后缀导入）
├── scripts/generate.mjs  OPENAPI_FILE（默认 backend/app/target/openapi.json）→ src/schema.d.ts；输入缺失即红并提示先跑 OpenApiExportTest
├── scripts/check-drift.mjs  重生成后 git diff --exit-code——drift 即非 0
└── src/
    ├── schema.d.ts       生成产物（勿手改，入库；300 路径 / 242 schema，约 425KB）
    ├── client.ts         createApiClient（openapi-fetch + 中间件）
    └── client.test.ts    node:test 四用例（Node --experimental-strip-types）
```

## 3. createApiClient 设计

- `ApiClientOptions { baseUrl, getToken, getLanguage, fetch? }`——fetch 可注入（单测用伪造 fetch）。
- onRequest：`Authorization: Bearer <token>`（token 空则不加）+ `Accept-Language: <lang>`。
- onResponse：`content-type` 含 `text/event-stream` → **原样透传**（调用方按帧消费）；否则解析 `{code,message,data}`——`code===0` 返回只含 `data` 的新 Response，否则抛 `ApiError(code, message)`。
- `ApiError extends Error { code: number; msg: string }`——**显式字段声明，不用构造器参数属性**：Node 类型剥离模式（strip-types）不支持 parameter property（`ERR_UNSUPPORTED_TYPESCRIPT_SYNTAX` 实测坑）。
- openapi-fetch 的 `client.GET` 返回 `{data, error, response}`——解包后 `res.data` 即业务数据。

## 4. 验收

1. `npm run gen:api` 从 openapi.json 产出 schema.d.ts；
2. `npm run check:api` 漂移即非 0（损坏快照实测红）；
3. `npm run typecheck` 零错误；
4. `npm test` 四用例绿（Bearer/Locale 头、解包、ApiError、SSE 透传）；
5. W5d 试点：一个域的 API 调用走生成类型 + 相对路径导入，前端 `npm run type-check` 与既有测试绿。

## 5. 当前进度与遗留（执行台账）

- [x] 包骨架（package.json/tsconfig/两脚本）
- [x] client.ts + client.test.ts 初版
- [x] schema.d.ts 生成（425KB）
- [x] typecheck 清零：`res.data.data` 误改回 `res.data`；SSE 用真实模板路径 `/api/v1/knowledge-chat/{sessionId}` + `parseAs:'stream'`（实测该路径是 POST 不是 GET——问答推流）
- [x] test 清零：ApiError 去构造器参数属性后 5/5 绿（Node v26 strip-types 实测坑）
- [x] W5d 试点：`frontend/src/api/generated.ts` 单一入口锚点落地，主应用 type-check 0 错
- [x] 意外收尾（W3 遗留 21 处前端 id 类型错误，W3 当时只跑了后端 verify 未跑前端 type-check）：store/组件/API 三层统一为 string（localStorage 存取天然 string，原 number 标注是假装的）；后端数值协议字段（lastActiveTenantId 偏好等）保持 number + 调用点显式 `Number()` 转换；`user.tenantId`（home）保持 number，`isHomeTenantActive` 用 `String(home) === active` 统一
- [x] 前端 819 测试全绿

## Review Focus

1. `packages/` 落点拍板 A 是否认可（§1）？
2. 渐进替换的域顺序 auth→knowledge→session 是否认可（§0 第三行）？
3. 266 个手写类型的终态：全量替换 vs 只替换漂移高发面——本批不定，试点后再拍。
