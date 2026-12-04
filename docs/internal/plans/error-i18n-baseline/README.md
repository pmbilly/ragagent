# 错误码 i18n B0 基线台账（2026-11-27）

> 配套方案：`docs/internal/plans/error-message-i18n-implementation-2026-11-27.md`（v2）。
> 本目录是 B0 的冻结产物：基线清单、双清单、偏离登记、术语表、闸门基线。
> 守卫入口：`python3 scripts/tools/error-i18n-inventory.py --check`（清单漂移即失败）。

## 1. 基线核销：1,172 创建点，零漂移

以 `scripts/tools/error-i18n-inventory.py` 于 2026-11-27 重新扫描
（backend/*/src/main/java，排除 BizException.java 自身 7 处内部工厂、test、testFixtures）：

- **总数 1,172 = 方案 §3.2 基线，零漂移。**
- 按域对账（脚本输出，与方案 §3.2 表逐项一致）：
  knowledge 348、auth 170、session 154、mcp 110、model-runtime 71、model 59、
  datasource 52、initialization 39、agentmanagement 33、storage 29、channel 27、
  vectorstore 18、websearch 16、framework 13、retrieval-engine 8、memory 7、audit 7、
  favorite 5、config 4、customer 2。合计 1,172。
- 说明：方案撰写后并行会话做了域合并（model-runtime 拆为 `llm`/`modelruntime` 子包、
  各域并入 app 模块），但创建点总量未变，按域对账不受影响。

### 形态分布（inventory.tsv 第 5 列，机械分类口径）

| 形态 | 数量 | 方案 §3.2 口径 | 差异说明 |
|---|---:|---:|---|
| literal | 831 | 860 纯字面量 | 方案把 wrapper 内层字面量并入；本文按实参最内层形态分类 |
| concat | 125 | 124 拼接 | 含「拼接 + 全大写常量」条目（方案归常量） |
| expression | 191 | 184 表达式 | 文本块、三目、`String.valueOf` 等边界归类差异 |
| constant | 25 | 4 常量 | 本文按**引用点**计（JsonBodyErrors.EMPTY_BODY×13、STDIO_DISABLED_MESSAGE×2、RECORD_NOT_FOUND×2 等去重前）；方案按去重后常量数 |
| 合计 | 1,172 | 1,172 | 总数与按域分布完全一致 |

A～F 语义分类（方案 §5）不在 B0 一次性判定；各域批次迁移时逐条判定并在批次台账记录，
`inventory.tsv` 是对账锚点——任何批次迁移后重跑生成器，剩余数必须可解释。

## 2. 偏离登记

| # | 事项 | 处置 |
|---|---|---|
| D1 | 默认回落语言 en-US（原蓝图/roadmap 为 zh-CN） | 已直接同步：`architecture-blueprint.md` 5.6 第 3 条、`2026-11-10-rebuild-00-roadmap.md` 3.6 第 4 条，均注明 2026-11-27 产品决策出处 |
| D2 | furnace 不存在，无法配 `gac.furnace.multilang.basenames` | roadmap 3.4 第 1 条已注明：用 Spring `spring.messages.basename` 等价配置；B1 落地 |
| D3 | 常量/字面量形态计数口径 | 见 §1 表格；以 inventory.tsv 机械口径为准 |

## 3. 旧码消费清单（B14 切换的输入）

详见 [old-code-consumers.md](old-code-consumers.md)。要点：

- 前端运行时数值分支仅 5 组语义：**2005、2200、2201、2300、2400/2401**（console 的 tenant/knowledge/model 三域）；2100-2103、2403 无仓内消费点；widget 零命中；前端不解析 SSE 文本码前缀。
- 契约金片含数值码 **676 个文件**（1000×318、1003×137、1010×76、1002×73…；域码金片 2 个：2005、2402）——B14 量最大的迁移动作。
- SSE 文本码依赖：2 个测试断言类 + 5 份金片 + 3 个主代码生产点。
- OpenAPI/envelope 基线 JSON 全部不含旧码数值；`migrate-domain.py` 硬编码旧码为一次性迁移工具，留档不迁移。

## 4. 非 BizException 用户侧错误出口清单（B13 补齐的输入）

详见 [error-outlets.md](error-outlets.md)。要点：

- Filter/拦截器直写 26 条（AuthFilter、APIKeyAuthChannel、EmbedAuthFilter×14、RoutePolicyInterceptor、WsAuthService、file-serve 系、IM 回调 ACK、OAuth 浏览器重定向）。
- **5 个彼此独立的 `{"error":...}` 单键信封写出原语**（WsAuthService / APIKeyGateResponses / FileServeHttp / EmbedAuthFilter / WebSearch errorEnvelope）——B13 收敛为单一错误写出器。
- SSE 错误帧 14 条；口径不一致点：`SessionAgentQaService:299`、`AgentEngine:501` 裸 `getMessage()` vs `QaTurnExecutor:291` wireText 前缀契约。
- 后台落库错误文本 12 条（datasource sync_log、knowledge parse_status 等）——按「用户可见面本地化、落库诊断保英文」双轨处理。
- Bean Validation 自定义 message **56 处**（线格式「字段名: 中文」，约 4 处走默认英文）——B3 迁移面。
- 直接 `new AppError(...)` 不经 BizException：0 处。

## 5. 闸门基线（2026-11-27 真实执行）

| 闸门 | 命令 | 结果 |
|---|---|---|
| 后端全量 | `mvn -B clean verify` | BUILD SUCCESS，**5375 / 0 / 0 / 2 skipped**（5 个有测试的模块汇总），7:05 |
| 守卫 | `bash scripts/run-guards.sh` | **55/55 全绿** |
| 前端测试 | `cd frontend && npm test` | **837 pass / 0 fail** |
| OpenAPI 快照 | `backend/app/src/test/resources/contracts/openapi-snapshot.json` | 308 路径，sha256 前缀 `d0c23dcbf2dc6bb6` |
| 前端 type-check / check-i18n / scan-i18n-gaps | B0 未执行（B3/B14 必跑） | — |
| 新增资源结构测试 | `FrameworkMessagesStructureTest`（3 测试）、`AppMessagesStructureTest`（2 测试） | 全绿 |

## 6. B0 交付物索引

| 交付物 | 位置 |
|---|---|
| 创建点清单（1,172 行 TSV，含形态分类） | `inventory.tsv` |
| 清单生成器/守卫 | `scripts/tools/error-i18n-inventory.py`（`--check` 模式） |
| 七语种术语表 | `glossary.md` |
| 旧码消费清单 | `old-code-consumers.md` |
| 非 BizException 出口清单 | `error-outlets.md` |
| 资源测试骨架 | `FrameworkMessagesStructureTest`、`AppMessagesStructureTest` + 16 个空 properties |
| 偏离同步 | 蓝图 5.6-3、roadmap 3.4-1、3.6-4 |
| expression 白名单（B15） | `expression-allowlist.tsv`（28 实例 / 25 条稳定签名） |
| 翻译校对状态（B15） | `proofing-status.md`（工程完成 / 发布完成未达成） |

## 7. B15 收尾状态

- 旧设施清理已由 `79173b53c`（2026-11-28）完成，零残留；证据见 `proofing-status.md` §6。
- 28 处 `expression` 均为**内层已注册业务码透传**，已按 `file + snippet + 精确实例数` 白名单登记；
  门禁：`python3 scripts/tools/error-i18n-inventory.py --allowlist --check` → `expression:0`（白名单 28/28）。
- 全量渲染、资源对称、占位符、显式 en-US 等价断言均由现有测试覆盖。
- **发布完成未达成**：默认英文与 zh-CN 的人工校对尚未进行；其余语种为机器初稿，Agent 不作人工校对声明。
