# Agent 工作约定

本仓是 RagAgent（Java 21 / Spring Boot 3.5 / Vue 3）。所有自动化与 Agent 默认从本文读取构建/测试入口。

## 构建与测试

| 场景 | 命令 | 说明 |
|---|---|---|
| 日常迭代 | `bash scripts/dev/fast-check.sh` | 约 4 分钟；`-Pfast` 跳过 `@SpringBootTest` 与 `@Tag("slow")`，含 62 守卫 |
| PR / 发布 / 交付 | `mvn -B clean verify` | 全量 4,730 条 app 测试 + 62 守卫 + javadoc，约 8～9 分钟 |
| 定向测试 | `mvn -B -pl backend/app -Dtest=XxxTest test` | 先确保上游模块已 `install`，否则跨模块夹具解析不到 |
| 前端 | `cd frontend && npm run type-check && npm test` | 改 OpenAPI/契约时再加 `npm run check:api` |
| 真 PG IT | `RAGAGENT_PG_IT=true mvn -B -Pit -pl backend/app verify` | 需要 Docker 与 PG 镜像 |
| 冒烟 | `bash scripts/dev/ci-smoke.sh` | 真实 jar；`/health` 200，API 文档默认 404 |

- **不要用 `mvn test` 替代全量门**；fast 档只用于本地迭代，不能作为交付依据。
- `mvn clean verify` 末尾的 javadoc 分叉会删 `build/generated-migrations`；跑独立冒烟前先执行：
  `mkdir -p build/generated-migrations && cp migrations/versioned/V*.sql build/generated-migrations/`
- 改代码后需要重启 dev 后端：`bash scripts/dev/java-server-down.sh && bash scripts/dev/java-server-up.sh`。
- 未收到明确指令**不要推送、不要发版**；收尾只到本地 commit。

## 关键文档

- 批次交接与当前状态：`docs/internal/HANDOFF.md`
- 质量门禁与快慢分层：`docs/24-测试体系与质量门禁.md`（§24.9）
- 脚本目录索引：`scripts/README.md`
- 架构与边界：`docs/03-整体架构.md`

## 脚本位置

守卫在 `scripts/checks/`，生成器在 `scripts/generators/`，基线在 `scripts/baselines/`，开发/运维在 `scripts/dev/`，一次性工具在 `scripts/tools/`；统一入口仍是 `scripts/run-guards.sh`。
