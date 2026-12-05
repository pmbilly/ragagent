<!-- 由 scripts/generators/gen-module-map.py 生成；不要手改。 -->
# 模块与包映射

这张表回答"类/包属于哪个模块"，包内职责见 [`packages.md`](packages.md)，
整体分层与设计原则见 [`overview.md`](overview.md)。

## 5 个模块

| 模块 | 主码包根 | 包数 | Java 文件 | 控制器 |
|---|---|---:|---:|---:|
| `:framework` | `framework` | 23 | 211 | 1 |
| `:model-runtime` | `modelruntime` | 24 | 239 | 0 |
| `:retrieval-engine` | `retrieval` | 20 | 149 | 0 |
| `:agent-engine` | `agentengine` | 13 | 142 | 0 |
| `:app` | `(根包)`、`agentmanagement`、`agenttools`、`audit`、`auth`、`channel`、`config`、`customer`、`datasource`、`favorite`、`initialization`、`knowledge`、`mcp`、`memory`、`model`、`session`、`storage`、`vectorstore`、`websearch` | 350 | 2354 | 72 |

## 17 个业务域（:app）

| 域 | 主码包 | 文件 | 控制器 |
|---|---|---:|---:|
| `agentmanagement` | `com.ragagent.agentmanagement` | 53 | 2 |
| `agenttools` | `com.ragagent.agenttools` | 68 | 0 |
| `audit` | `com.ragagent.audit` | 36 | 1 |
| `auth` | `com.ragagent.auth` | 209 | 13 |
| `channel` | `com.ragagent.channel` | 190 | 6 |
| `customer` | `com.ragagent.customer` | 43 | 3 |
| `datasource` | `com.ragagent.datasource` | 173 | 2 |
| `favorite` | `com.ragagent.favorite` | 20 | 1 |
| `initialization` | `com.ragagent.initialization` | 22 | 1 |
| `knowledge` | `com.ragagent.knowledge` | 647 | 18 |
| `mcp` | `com.ragagent.mcp` | 184 | 5 |
| `memory` | `com.ragagent.memory` | 121 | 1 |
| `model` | `com.ragagent.model` | 59 | 4 |
| `session` | `com.ragagent.session` | 260 | 8 |
| `storage` | `com.ragagent.storage` | 114 | 3 |
| `vectorstore` | `com.ragagent.vectorstore` | 31 | 1 |
| `websearch` | `com.ragagent.websearch` | 77 | 3 |

## 查找规则

1. **先看包根**：`framework` → `:framework`；`agentengine` → `:agent-engine`；
   `retrieval` → `:retrieval-engine`；
   `embedding` / `llm` / `modelcontext` / `modelruntime` / `rerank` → `:model-runtime`；
   `com.ragagent` 根包、`config` 与其余 17 个业务包根 → `:app`。
2. **HTTP 路由**在 `backend/app/src/main/java/com/ragagent/<域>/controller/`；
   跨模块公开类型在各模块 `api/` 包，端口实现与全局 Bean 在 `backend/app/src/main/java/com/ragagent/config/`。
3. **测试**：业务域测试与 HTTP 集成测试都在 `backend/app/src/test/`；
   共享录制/桩夹具在 `backend/framework/src/testFixtures/` 与各模块 `testFixtures`。

## 刻意例外

- `:model-runtime` 有 5 个主码包根（`embedding` / `llm` / `modelcontext` / `modelruntime` / `rerank`），
  按能力族拆分，不与模块同名。
- `:app` 的测试树有 16 个业务包根：HTTP 集成测试只能从组合根进。
- `:app` 测试树仍有 14 个跨模块测试，依赖 app 载荷，迁走会形成反向边；
  登记在 `scripts/checks/check-module-graph.py` 的 `MISPLACED_TEST_ALLOW`（带理由，只许减）。
- 测试夹具包为 `com.ragagent.fixtures`；旧包名 `common` / `support`
  已解散，守卫禁止回流。

## 相关

- [`packages.md`](packages.md)：430 份 `package-info` 的包级职责索引。
- [`overview.md`](overview.md)：模块依赖图、设计原则、代码在哪。
