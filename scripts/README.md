# scripts 目录索引

`run-guards.sh` 是唯一入口；CI 的 backend job 在 `process-test-classes` 调用它。
当前是扁平布局，按文件名前缀与职责分六类。

## 1. 守卫规则 `check-*.py`（54）

按检查对象分：

- **架构/模块边界**：`check-package-cycles`、`check-module-graph`、`check-domain-contracts`、`check-capability-kinds`、`check-package-dirs`、`check-package-size`、`check-duplicate-classes`、`check-wiring-points`、`check-contract-purity`、`check-contract-shape`、`check-port-budget`、`check-platform-shapes`、`check-customer-memory-isolation`、`check-controller-entity-imports`、`check-package-info-fields`。
- **接口/契约/前端**：`check-api-envelope`、`check-controller-purity`、`check-controller-contract-types`、`check-route-policy`、`check-api-route-groups`、`check-contract-sync`、`check-json-key-case`、`check-event-face-case`、`check-fe-*`、`check-version-consistency`。
- **持久化/租户**：`check-schema-parity`、`check-insert-id`、`check-tenant-scope`、`check-async-tenant-scope`、`check-tenant-table-classification`、`check-tenant-rls-policies`。
- **文档/生成物**：`check-doc-truth`、`check-reference-truth`、`check-known-gaps`、`check-qa-flow`、`check-ingest-flow`、`check-comment-*`、`check-internal-codes`、`check-log-*`。
- **规模/卫生**：`check-file-size`、`check-method-length`、`check-parameter-count`、`check-hygiene-budget`、`check-dead-members`、`check-fully-qualified-names`、`check-stray-dirs`、`check-go-anchors`、`check-exception-semantics`、`check-tool-registry`。

新增规则：文件命名 `check-<area>.py`，写进 `run-guards.sh`，并配一条红态探针。

## 2. 生成器 `gen-*.py`（9）

`gen-arch-index`、`gen-module-map`、`gen-domain-index`、`gen-pipeline-map`、`gen-port-map`、`gen-contract-consumers`、`gen-rls-policies`、`gen-package-baseline`、`gen-jieba-hmm`。

前六个带 `--check`，同时作为守卫；生成物在 `docs/architecture/`。

## 3. 基线/登记 JSON（37）

- `*.baseline.json`：棘轮基线，只许通过所属脚本的 `--write` 收紧，禁止手改。
- 其余是登记表：`bean-inventory`、`capability-kinds`、`sql-table-ownership`、`tenant-table-classification`、`schema-exceptions`、`api-route-migration` 等；由对应守卫读取。

## 4. 开发/运维脚本（14 个 sh + 3 个 py）

- 环境与起服：`dev-env.sh`（公共变量）、`dev-up.sh`、`java-server-up.sh`、`java-server-down.sh`、`db-reset-dev.sh`、`token.sh`。
- 质量/验收：`ci-smoke.sh`、`acceptance.sh`、`doctor.sh`、`dev-stale-check.sh`、`refactor-harness.sh`。
- 审计/检查：`audit-contract-fixtures.sh`、`attachment-vision-check.sh`。
- CI 辅助：`ci-log-annotate.py`、`test-summary.py`、`verify-pg-tenant-isolation-reports.py`。

## 5. 一次性/分析工具（其余 py）

`migrate-domain`、`normalize-blank-lines`、`restyle-embeds`、`pkg-audit`、`complexity-report`、`method-length-report`、`error-i18n-inventory`、`route-recon`、`ocr-server`、`stub-llm-server`、`stub-ollama-server`、`audit-golden-refresh`、`fix-javadoc-links`、`assemble-v1-baseline`。

这些不进 `run-guards.sh`；一次性任务完成后应删除或归档，不长期留在根目录。

## 6. 自测与共享辅助

- `tests/`：守卫的负向自测（unittest），由 `run-guards.sh` 的两条入口调用。
- `_source_roots.py`、`_method_lengths.py`：只被检查脚本 import 的共享实现，不直接执行。

## 命名与放置约定

- 新守卫：`check-*.py`；新生成器：`gen-*.py`；两者都要在 `run-guards.sh` 登记。
- 新基线：`*.baseline.json`，只能由所属脚本 `--write` 更新。
- 新本地脚本：`dev-*.sh` / `java-server-*.sh`，统一 `source dev-env.sh`。
- 一次性脚本：用完删除；不要以 `tmp-`、`new-`、`old-` 前缀长期留在根目录。
