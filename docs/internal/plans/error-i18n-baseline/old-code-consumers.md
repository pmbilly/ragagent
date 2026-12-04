# 旧业务错误码消费清单（B0）

> **已处置（B15）**：`ErrorCode` 与旧码映射已删除，仓内分支与金片已切换为十位业务码；
> 本清单保留为迁移期证据。

> 枚举基线：1000-1010 / 2000-2005 / 2100-2103 / 2200-2201 / 2300 / 2400-2403
> （`backend/framework/src/main/java/com/ragagent/framework/error/ErrorCode.java`）。
> 本清单是 B14（对外十位业务码统一切换）的输入：切换时逐条处置。
> 扫描日期 2026-11-27；排除 node_modules、target、build、dist。

## 1. 前端数值分支（13 条；运行时分支 10 处）

| 位置 | 码 | 用途 |
|---|---|---|
| `frontend/apps/console/src/api/tenant/index.ts:291` | 2005 | 自助建租户被关停 → 专用文案 `tenant.create.disabled` |
| `frontend/apps/console/src/hooks/useKnowledgeBase.ts:148`（:137 注释） | 2400 | 上传重复文件 → `knowledgeBase.fileExists` |
| `frontend/apps/console/src/views/knowledge/KnowledgeBaseEditorModal.vue:1410` | 2200 | 向量库绑定无效 → toast + 跳回 vectorStore 分区 |
| `frontend/apps/console/src/views/knowledge/KnowledgeBaseEditorModal.vue:1413` | 2201 | 向量库不可达 → 同上兜底 |
| `frontend/apps/console/src/views/knowledge/KnowledgeBase.vue:6` | 2400 | `KNOWLEDGE_DUPLICATE_FILE_CODE` 常量（:1754 分支） |
| `frontend/apps/console/src/views/knowledge/KnowledgeBase.vue:7` | 2401 | `KNOWLEDGE_DUPLICATE_URL_CODE` 常量（:1835 分支） |
| `frontend/apps/console/src/api/model/modelUsage.ts:1` | 2300 | `MODEL_IN_USE_ERROR_CODE` 常量 |
| `frontend/apps/console/src/api/model/modelUsage.ts:110` | 2300 | 「模型被引用」结构化用量弹窗门卫判断（B229 修正） |
| `frontend/apps/console/src/api/model/modelUsage.test.ts:67`（61/91/101 经常量） | 1000/2300 | 测试夹具用 1000 断言非 2300 返回 null |
| `frontend/apps/console/src/components/crossFaceKeyContract.test.ts:520-521` | 2300 | B149 回归钉：2300 details 键面守卫 |
| `frontend/apps/console/src/stores/auth.ts:58` | 403/2005 | 注释（canCreateTenant fail-closed 说明），无运行时分支 |

已甄别排除（非错误码数字）：z-index（doc-content.vue:1696=2000、:1743=2100、ChatAttachmentPreviewDrawer.vue:118、ProtectedResourcePreview.vue:24）；时长/轮询（AgentEditorModal.vue:1801=2400ms、CredentialResource.vue:202、App.vue:272、UserMenu.vue:427、knowledge-processing-timeline.vue:292、streamRecovery.ts:39、KnowledgeBase.vue:203）；尺寸/token 常量（contextWindow.ts、KBChunkingSettings.vue:268、MemoryWorkspaceSettings.vue、rateLimit 默认 10000 等）。`packages/request/src/http.ts:141` 只判 `code !== 0`，无旧码分支；**widget 全目录零命中**；chat-kit 的 `errorCode` 均为字符串工具码。

结论：真正按数值分支的前端消费只有 **5 组语义**（2005、2200、2201、2300、2400/2401），集中在 console 的 tenant/knowledge/model 三域；2100-2103 与 2403 无任何仓内前端/测试消费点。

## 2. 后端测试 / 金片

**契约金片 JSON**（`backend/app/src/testFixtures/resources/contracts/`，含数值码文件共 **676 个**）：
值分布 1000×318、1001×7、1002×73、1003×137、1004×1、1005×16、1006×1、1007×45、1010×76、2005×1、2402×1。域专用码金片：

- `ct-create-disabled.json:2` — `"code": 2005`（唯一 2000 段金片）
- `cprev-oversize.json:2` — `"code": 2402`（唯一 24xx 金片）

**显式断言旧码的测试类（约 45 处断言行，14 个类）**：

- `backend/app/src/test/java/com/ragagent/knowledge/KnowledgeContractTest.java:254,257` — `"code":2400`
- `backend/retrieval-engine/src/test/java/com/ragagent/retrieval/HybridSearchServiceStoreGroupTest.java:144,159,174,257` — `isEqualTo(2200/2201)` 工厂哨兵→码映射钉子
- `backend/agent-engine/src/test/java/com/ragagent/agent/tool/ToolRegistryRecordingTest.java:218,232` — `new AppError(2200/2201,…)`
- `backend/app/src/test/java/com/ragagent/knowledge/service/chunk/ChunkQuestionServiceTest.java:239` — `code()).isEqualTo(1003)`
- `backend/app/src/test/java/com/ragagent/auth/apikey/TenantAPIKeyValidatorTest.java:72,142` — `1010`
- `backend/app/src/test/java/com/ragagent/auth/apikey/TenantAPIKeyControllerTest.java:228,268,279` — `"code":1010/1002/1010`
- `backend/app/src/test/java/com/ragagent/auth/system/SystemContractTest.java:273,282,290,295,300,339,344,711,716` — `"code":1000/1002/1008`
- `backend/app/src/test/java/com/ragagent/memory/controller/MemoryHttpContractTest.java:561,567` — `"code":1000`
- `backend/app/src/test/java/com/ragagent/audit/AuditLogControllerTest.java:171,262,283,307` — `1010/1002/1003`
- `backend/app/src/test/java/com/ragagent/knowledge/wiki/controller/WikiHttpContractTest.java`（18 处）— `1000/1002/1003/1005`
- `backend/app/src/test/java/com/ragagent/knowledge/wiki/WikiContractTest.java:312` — `"code":1003`
- `backend/app/src/test/java/com/ragagent/mcp/McpContractTest.java:252` — `"code":1007`
- `backend/app/src/test/java/com/ragagent/session/KnowledgeQaContractTest.java:67,70,78,84,86,92,93` — `assertEnvelope(…, expectedCode)` 入参
- `backend/framework/src/test/java/com/ragagent/framework/web/error/GlobalExceptionHandlerMethodNotAllowedTest.java:34` — 经 `ErrorCode.METHOD_NOT_ALLOWED.value()` 间接
- 注释级：`SessionKnowledgeQaKbScopeTest.java:12`（2200）、`SessionHttpContractTest.java:55`（error code: 1002）、`KnowledgeProcessWorkerTenantScopeTest.java:38`（1003）、`TenantCatalogContractTest.java:198`（2005）

## 3. SSE 文本码（`error code: N, error message: M` 前缀）

- 断言：`backend/app/src/test/java/com/ragagent/session/rag/SearchGradingTest.java:83`（contains "error code: 2200"）；`backend/agent-engine/src/test/java/com/ragagent/agent/tool/ToolRegistryRecordingTest.java:223,233`
- 金片：`qa46d-kse-unknown-kb.json:1`（1003）、`mb-test-token-ctrl.json:4` / `mb-test-token-long.json:4` / `mb-test-token-empty.json:4`（1010，data 字段整体是文本码串）、`session-list-viewer-api.json:3`（1002）
- 主代码生产点（切换时同步）：`backend/app/src/main/java/com/ragagent/session/assembly/QaWiring.java:179,196`（1003）、`session/conversation/SessionService.java:273`（1002）、`auth/controller/TenantAPIPrincipalController.java:216`
- 前端：零依赖（无任何 `"error code:"` 文本解析）

## 4. 文档（对外契约的错误码记载，12 条）

- `docs/25-HTTP接口速查.md:5,135` — 外壳契约 + 「错误码分段定义在 `contract.error.ErrorCode`，通用段 `1000+`」
- `docs/07-检索引擎.md:41,96` — 跨租户→2200、不可用→2201 用户侧映射契约
- `docs/08-知识生产-文档入库管线.md:20` — `DuplicateKnowledgeException` → `KNOWLEDGE_DUPLICATE_FILE`
- `docs/README.md:25`、`docs/30-文档地图.md:20` — 指向 25 章错误码章节
- `README.md:78,221` — 统一外壳与「错误码约定」
- `docs/03-整体架构.md:9` — contract 模块职责含「错误码」
- `docs/blueprint/plans/2026-11-10-rebuild-03-base-domains.md:35,432,434,451,472` — 蓝图期十位码表与 MODEL_IN_USE 期望
- `docs/blueprint/plans/2026-11-10-rebuild-01-skeleton-and-safety-net.md:420,493,497,509` — wireText 前缀格式规范

## 5. OpenAPI / 契约基线（4 条）

- `scripts/baselines/api-envelope.baseline.json` — **不含错误码数值**（仅登记外壳例外）
- `scripts/*.baseline.json`、`endpoint-inventory.json`、`contract-shape.baseline.json`、`json-key-freeze.baseline.json` — 数值段 grep 零命中
- `scripts/tools/migrate-domain.py:18,57-58,219,236` — `CODE_BY_STATUS = {400:1000,…}` 与硬编码 `1002`（一次性迁移工具，硬编码旧码；B14 不影响其历史用途，留档即可）
- `backend/app/src/test/resources/contracts/openapi-snapshot.json` — 308 路径，sha256 前缀 `d0c23dcbf2dc6bb6`（B0 冻结值）

## 汇总

| 类别 | 条数 |
|---|---|
| 1 前端数值分支 | 13（运行时 10：2005×1、2200/2201×2、2300×2、2400/2401×4；测试/注释 3） |
| 2 后端测试/金片 | 金片 676 文件（域码金片 2）；断言测试类 14（约 45 处）；注释 4 |
| 3 SSE 文本码 | 7（断言 2、金片 5）+ 生产点 3；前端 0 |
| 4 文档 | 12 |
| 5 基线/脚本 | 4（仅 migrate-domain.py 含硬编码） |
