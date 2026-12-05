# scripts 目录索引

`run-guards.sh` 是唯一入口；CI 的 backend job 在 `process-test-classes` 调用它。
其余文件按职责分目录，新增脚本按下表放置。

## 1. 守卫规则 `checks/check-*.py`（55）

按检查对象分：

- **架构/模块边界**：`check-package-cycles`、`check-module-graph`、`check-domain-contracts`、`check-capability-kinds`、`check-package-dirs`、`check-package-size`、`check-duplicate-classes`、`check-wiring-points`、`check-contract-purity`、`check-contract-shape`、`check-port-budget`、`check-platform-shapes`、`check-customer-memory-isolation`、`check-controller-entity-imports`、`check-package-info-fields`。
- **接口/契约/前端**：`check-api-envelope`、`check-controller-purity`、`check-controller-contract-types`、`check-route-policy`、`check-api-route-groups`、`check-contract-sync`、`check-json-key-case`、`check-event-face-case`、`check-fe-*`、`check-version-consistency`。
- **持久化/租户**：`check-schema-parity`、`check-insert-id`、`check-tenant-scope`、`check-async-tenant-scope`、`check-tenant-table-classification`、`check-tenant-rls-policies`。
- **文档/生成物**：`check-doc-truth`、`check-reference-truth`、`check-known-gaps`、`check-qa-flow`、`check-ingest-flow`、`check-comment-*`、`check-internal-codes`、`check-log-*`。
- **规模/卫生**：`check-file-size`、`check-method-length`、`check-parameter-count`、`check-hygiene-budget`、`check-map-budget`、`check-dead-members`、`check-fully-qualified-names`、`check-stray-dirs`、`check-go-anchors`、`check-exception-semantics`、`check-tool-registry`。

新增规则：文件命名 `check-<area>.py`，写进 `run-guards.sh`，并配一条红态探针。

## 2. 生成器 `generators/`（12）

- 生成并校验：`gen-arch-index`、`gen-module-map`、`gen-domain-index`、`gen-pipeline-map`、`gen-port-map`、`gen-contract-consumers`；前六个带 `--check`，同时作为守卫。
- 其他生成器：`gen-rls-policies`、`gen-package-baseline`、`gen-jieba-hmm`、`generate-api-docs`、`build-api-route-migration`、`assemble-v1-baseline`。

生成物在 `docs/architecture/`、`migrations/versioned/` 等；生成器自身不是守卫入口，除 `--check` 项外不写进 `run-guards.sh`。

## 3. 基线/登记 JSON `baselines/`（38）

- `*.baseline.json`：棘轮基线，只许通过所属脚本的 `--write` 收紧，禁止手改。
- 其余是登记表：`bean-inventory`、`capability-kinds`、`sql-table-ownership`、`tenant-table-classification`、`schema-exceptions`、`api-route-migration` 等；由对应守卫读取。

## 4. 开发/运维脚本 `dev/`（12 个 sh + 3 个 py）

- 环境与起服：`dev-env.sh`（公共变量）、`dev-up.sh`、`java-server-up.sh`、`java-server-down.sh`、`db-reset-dev.sh`、`token.sh`。
- 质量/验收：`fast-check.sh`、`ci-smoke.sh`、`acceptance.sh`、`doctor.sh`、`dev-stale-check.sh`、`attachment-vision-check.sh`。
- CI 辅助：`ci-log-annotate.py`、`test-summary.py`、`verify-pg-tenant-isolation-reports.py`。

## 5. 一次性/分析工具 `tools/`（16）

`migrate-domain`、`normalize-blank-lines`、`restyle-embeds`、`pkg-audit`、`complexity-report`、`method-length-report`、`route-recon`、`ocr-server`、`stub-llm-server`、`stub-ollama-server`、`audit-golden-refresh`、`audit-contract-fixtures.sh`、`fix-javadoc-links`、`refactor-harness.sh`、`error-i18n-inventory.py`、`map-triage-report.py`。

这些不进 `run-guards.sh`；一次性任务完成后应删除或归档。

例外：`error-i18n-inventory` 的 `--allowlist --check` 模式是守卫入口（已登记 `run-guards.sh`，先例同 `generators/gen-*.py --check`，故不占上表计数）；plain 模式重录清单须人工审查 diff 后提交。

## 6. 自测与共享辅助

- `tests/`：守卫的负向自测（unittest），由 `run-guards.sh` 的两条入口调用。
- `checks/_source_roots.py`、`checks/_method_lengths.py`：只被检查脚本 import 的共享实现，不直接执行。

## 命名与放置约定

- 新守卫：`checks/check-*.py`；新生成器：`generators/gen-*.py` 或 `generators/<verb>-*.py`；守卫项都要在 `run-guards.sh` 登记。
- 新基线：`baselines/*.baseline.json`，只能由所属脚本 `--write` 更新。
- 新本地脚本：`dev/dev-*.sh` / `dev/java-server-*.sh`，统一 `source dev-env.sh`。
- 一次性脚本：放 `tools/`，用完删除；不要以 `tmp-`、`new-`、`old-` 前缀长期保留。
