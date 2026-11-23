# 前端拆分预研（console / widget 双应用）——侦察与设计方案

- **日期**：2026-11-23　**状态**：预研完成，待评审（评审通过才进入实施）
- **上游**：蓝图 D10（第二阶段 console/widget 双应用）；W5 已交付的 api-client（双应用公共底座）
- **性质**：**侦察 + 设计**（本文件不含实施代码，实施按拍板后另行立项）

---

## 1. 现状侦察（实测）

### 1.1 单包双入口：widget 在构建期已是独立应用

| 事实 | 证据 |
|---|---|
| 单包 `knowledage-base`，**无 workspaces** | frontend/package.json |
| **vite 多入口**：`index.html`（console SPA）+ `embed.html`（widget） | vite.config.ts:97 `rollupOptions.input: { main, embed }` |
| widget 独立入口文件 | `embed.html` + `src/embed-main.ts`（独立 Vue app、独立 router `/embed/:channelId`） |
| dev 期 embed 专用 fallback | vite.config.ts:32-43（`/embed/:channelId` → embed.html，不走主 SPA） |
| router 明确排除 | `src/router/index.ts:60` "Embed chat is a separate entry (embed.html + embed-main.ts), **not this SPA**" |
| widget 按需引入 TDesign | embed-main.ts 只注册 Button/Dialog/Drawer/Icon/ImageViewer/Loading/Textarea/Tooltip——**首屏体积优化是独立入口的既有动因**（弱网首帧省 1MB+） |

**结论**：拆分的实质**不是**"把 embed 从主 SPA 拆出来"（构建期已独立），而是**包管理层拆分**——单包双入口 → 双包双应用，共享面抽成 `packages/*`。

### 1.2 console 与 widget 的共享面（拆分时必须抽包的依赖）

| 共享面 | 位置 | 拆分去向 |
|---|---|---|
| **axios 封装**（拦截器/token 注入/解包） | `src/utils/request.ts`（含 Embed token 通道：Embed token 优先于本地 JWT） | `packages/request`（两应用共用；token 来源由调用方注入） |
| **OpenAPI 生成客户端** | `frontend/packages/api-client`（W5 已建） | 已在 packages，按名导入即可 |
| 共享组件 | `src/components/ProtectedResourcePreview.vue`（embed-main.ts 引用）等 | `packages/shared-ui` |
| 工具集 | `activeI18n`、`storageKeys`、`api-base`、`embedBaseUrl`、`tdesign-icon-offline` 等 | `packages/shared-utils` |
| **双套 i18n** | console `src/i18n/index.ts` + **embed 独立包** `src/i18n/embed.ts`（locales/embed/ 全量手写，embedLocale.test.ts 守卫） | `packages/shared-i18n`（console 与 embed 两套文案共存，键集合守卫随迁） |
| auth store / 登录态 | `src/stores/auth.ts`（console JWT + localStorage）；widget 用 Embed token（embed session） | `packages/shared-stores`——**登录态来源按应用注入**（console JWT getter / widget Embed token getter），createApiClient 的 getToken 注入正好适配 |
| API 层 | `src/api/*`（console 各域）+ `src/api/embed`（复用 request.ts） | console 域 API 留 console 包；embed API 留 widget 包；共用底座走 packages/request 与 packages/api-client |

### 1.3 部署现状

- `deploy/docker-compose.prod.yml:95` `frontend:` 服务（`RagAgent-frontend`）——**同一 frontend 服务**同时 serve console SPA 与 embed.html。
- 拆包后的部署选项：① 同一 nginx 服务两个静态目录（`console/dist` + `widget/dist`，改动最小）；② 独立两个 frontend 服务（widget 是外部访客入口，可独立 CDN/缓存策略）——**建议先 ① 后 ②**（先包拆分，部署形态二期再议）。

## 2. 拆分目标结构

```
frontend/                              （现 frontend/ 整体迁移为 workspace 根）
├── package.json                       workspaces: ["apps/*", "packages/*"]
├── apps/
│   ├── console/                       现 frontend/ 主体（package.json、vite.config、src 大部分）
│   └── widget/                        embed.html + embed-main.ts + views/embed + api/embed + i18n/embed
└── packages/
    ├── api-client/                    已有（W5）
    ├── request/                       axios 封装 + 拦截器 + token 注入 + 解包（两应用共用）
    ├── shared-ui/                     共享组件（ProtectedResourcePreview 等）
    ├── shared-utils/                  activeI18n / storageKeys / api-base / embedBaseUrl / …
    ├── shared-i18n/                   console 与 embed 两套文案 + embedLocale 守卫
    └── shared-stores/                 auth store（登录态来源按应用注入）
```

## 3. 迁移顺序（每步可独立验证、可回滚）

| 步 | 内容 | 验收 |
|---|---|---|
| **S0** | 根 package.json 加 `workspaces: ["apps/*", "packages/*"]`，`npm install` 重算锁文件 | 锁文件重算后构建 + 819 测试全绿（依赖版本无漂移） |
| **S1** | 抽 `packages/request`（axios 封装 + Embed token 通道保留），console 与 widget 的 `src/utils/request` 改为包名导入 | 两应用 type-check + 构建 + 测试绿 |
| **S2** | 抽 `packages/shared-utils`（activeI18n/storageKeys/api-base/embedBaseUrl 等） | 同上 |
| **S3** | 抽 `packages/shared-i18n`（console 与 embed 两套文案 + embedLocale 守卫随迁） | 同上 + embedLocale.test.ts 绿 |
| **S4** | 抽 `packages/shared-ui`（ProtectedResourcePreview 等共享组件） | 同上 |
| **S5** | 抽 `packages/shared-stores`（auth store，登录态来源按应用注入） | 同上 + 两应用登录态冒烟 |
| **S6** | 建 `apps/console`（现 frontend/ 主体移入）与 `apps/widget`（embed 族移入） | 两应用独立构建产物 + 部署冒烟 |
| **S7** | 部署切换：nginx 同服务两静态目录（console/dist + widget/dist） | 生产冒烟（console 主界面 + `/embed/:channelId` 挂件） |

**原则**：**先抽 packages（S1~S5）再建 apps（S6）**——共享面先就位，apps 的 import 迁移只是换包名；每步独立提交、独立验证，任何一步失败只回滚该步。

## 4. 风险与回滚

| 风险 | 处置 |
|---|---|
| **锁文件重算漂移**（S0 workspace 化必须 npm install 重算） | S0 先跑构建 + 819 测试，有版本漂移先钉版本再往下走；S0 不绿不进入 S1 |
| 共享面抽包遗漏（某组件/工具被 console 与 widget 同时 import 但未抽） | 每步用「两应用 type-check + 构建」双锚验证，遗漏会编译红 |
| **Embed token 通道断裂**（widget 的 Embed token 被 console JWT 覆盖 → 调试页 401） | request 封装保留 `isEmbedAuth` 优先逻辑（request.ts:78-87 原样迁）；widget 冒烟必须含 `/embed/:channelId` 实访 |
| embedLocale 键集合守卫漂移 | `packages/shared-i18n` 的 embedLocale.test.ts 随迁，键集合必须 zh-CN 一致 |
| 部署切换窗口期 | nginx 同服务两目录（不改服务数量），配置更新只 reload 不重建，窗口 < 秒级 |

**回滚**：每步独立提交，单步 `git revert` 即可；S0 的锁文件改动单独成提交，便于整体放弃时一步回退。

## 5. 拍板项（评审用）

| # | 议题 | 推荐 | 备选 |
|---|---|---|---|
| P1 | 迁移顺序 | **先抽 packages 再建 apps**（共享面先就位，apps 迁移只换包名） | 先建 apps 再抽 packages（两应用 import 反复改两轮，返工大） |
| P2 | 部署形态 | **先同 nginx 两目录**（改动最小），独立双服务二期再议 | 直接独立双服务（widget 独立 CDN/缓存，但部署改动大） |
| P3 | workspace 化时机 | **S0 单独成提交**（锁文件重算独立可回滚） | 与 S1 合并（锁文件漂移与抽包混在一起，回滚粒度粗） |
| P4 | 登录态处理 | **按应用注入**（console JWT getter / widget Embed token getter），createApiClient 的 getToken 注入天然适配 | 统一 token 抽象层（过度设计，两通道语义不同不宜硬合） |

## 6. 验收（实施后）

1. `apps/console` 与 `apps/widget` 独立构建产物生成且体积达标（widget 首屏 chunk 不大于现状）；
2. 两应用 `type-check` 与 `npm run test`（819+ 测试）全绿；
3. 生产冒烟：console 主界面（登录/知识库/问答/设置）+ `/embed/:channelId` 挂件（Embed token 聊天、历史抽屉、语言切换）全通；
4. `packages/api-client` 被两应用按名导入（`@ragagent/api-client`），schema 漂移门（check:api）在 workspace 下可跑。

## 7. 明确不做（本预研边界）

- 不做 C 端客户登录（customer 域）——属第二阶段另一立项，widget 拆分只为它铺路；
- 不做部署双服务拆分（P2 已选先同 nginx 两目录）；
- 不动后端 API（拆分纯前端包管理与构建层工作，后端无感知）；
- 不替换存量 266 个手写类型（那是另一条渐进线，与本拆分正交——api-client 生成类型消费在拆分后按域推进）。
