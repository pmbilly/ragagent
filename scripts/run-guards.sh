#!/usr/bin/env bash
# 守卫的**单一入口**——CI 的 guards job 与本地都跑这一份，口径不可能漂移。
#
# 为什么要有它：B168 实测漏检一次真失败 ✗——本地手敲 `python3 scripts/checks/check-json-key-case.py`
# 少了 CI 的 `--strict`（该守卫默认只**报告**并退出 0，加了 --strict 才是闸门）⇒ 本地全绿、
# CI 全红。**教训固化**：凡是"本地怎么验证"，都必须能在这一份里找到同一行 —— 加守卫/改开关
# 只改这里，CI 与本地自动同频。
#
# 用法：bash scripts/run-guards.sh      （退出码非 0 = 有守卫失败；逐条都跑，不早退）
set -uo pipefail

cd "$(dirname "$0")/.." || exit 1

fail=0
ran=0
run() {
    local name="$1"
    shift
    ran=$((ran + 1))
    printf '\n▶ %s\n' "$name"
    if "$@"; then
        return 0
    fi
    printf '✗ 守卫失败：%s\n' "$name"
    fail=1
}

run '环与分层违例只许减不许增'        python3 scripts/checks/check-package-cycles.py
run 'Go 锚点注释只许减不许增（B9）'    python3 scripts/checks/check-go-anchors.py
run '前端契约键棘轮（前端 snake / 后端 camel）' python3 scripts/checks/check-fe-contract-keys.py
run '换锚棘轮 + 冻结覆盖快照（--strict：非冻结面不许新增 snake 键；冻结面不许静默失去覆盖）' python3 scripts/checks/check-json-key-case.py --strict
run '事件面/路由面命名口径（B93b）'    python3 scripts/checks/check-event-face-case.py
run '大文件棘轮（B121：不得新增 >600 行主源码）' python3 scripts/checks/check-file-size.py
run '方法长度棘轮（M1 起步，2026-11-23 收紧至 >80 行只许减，新增即红）' python3 scripts/checks/check-method-length.py
run '参数数量棘轮（WPQ2c：>7 参方法/构造器只许减，新增即红）' python3 scripts/checks/check-parameter-count.py
run '卫生预算计数（>100 行方法 / trim 副本 / ≥8 参构造器 只许减）' python3 scripts/checks/check-hygiene-budget.py
run 'Map 预算（模块上限只许降，新增必须同模块消化）' python3 scripts/checks/check-map-budget.py
run '目录卫生（B124：游离目录 / 死包目录）' python3 scripts/checks/check-stray-dirs.py
run '死成员守卫（B131）'             python3 scripts/checks/check-dead-members.py
run '内联全限定名棘轮（只许减：import 后用短名）' python3 scripts/checks/check-fully-qualified-names.py
run '统一响应外壳（B183：新控制器默认必须合规，清单只许减不许增）' python3 scripts/checks/check-api-envelope.py
run '异常语义（B217：检索引擎层不得在 catch 里清空条件——边界失败即抛）' python3 scripts/checks/check-exception-semantics.py
run '契约同步（B221：金片键签名变了必须签字，防"后端改契约前端不知情"）' python3 scripts/checks/check-contract-sync.py
run '路径/包对应（B263㉖：源码目录必须与 package 声明一致，防"改包不搬目录"）' python3 scripts/checks/check-package-dirs.py
run '域间只经契约（R10/A③：跨域只经 contract 或装配层，棘轮只许减）' python3 scripts/checks/check-domain-contracts.py
run '契约层纯度（C1/C2/C3：contract 只允许纯 JDK；导入根 · 构建依赖 · 框架形状）' python3 scripts/checks/check-contract-purity.py
run '模块图（R6：主码矩阵 · 主码无同包 · 测试边登记 · 测试无错位 · 夹具不占别模块包）' python3 scripts/checks/check-module-graph.py
run '装配点清单（W1~W4：@Configuration 必须登记；分类/理由/overview 三处一致）' python3 scripts/checks/check-wiring-points.py
run 'platform 业务形状（C8：业务词包/业务词文件/红旗命名三档；只许减不许增）' python3 scripts/checks/check-platform-shapes.py
run '契约形状预算（R1/R2：端口 ≤7 方法 / 行视图禁入 / 字段 ≤20）' python3 scripts/checks/check-contract-shape.py
run '契约消费者答案（每个 public 契约类型至少有一个消费者）' python3 scripts/generators/gen-contract-consumers.py --check
run '端口准入（R1：域内端口 / 无实现端口必须为 0）' python3 scripts/checks/check-port-budget.py
run '架构索引（docs/architecture/packages.md 必须与 package-info 同步）' python3 scripts/generators/gen-arch-index.py --check
run '文档事实（README 的模块数/控制器数/package-info 覆盖率必须与代码一致）' python3 scripts/checks/check-doc-truth.py
run '租户作用域（跨线程身份必须走 TenantScope；禁止裸 capture/replay）' python3 scripts/checks/check-tenant-scope.py
run '异步任务租户作用域（提交点必须带 TenantScope/TenantContext.set）' python3 scripts/checks/check-async-tenant-scope.py
run '日志异常（log 里禁止 Throwable.toString()/getMessage()）' python3 scripts/checks/check-log-exceptions.py
run '已知缺口（类注释声明缺口必须指向 docs/known-gaps.md）' python3 scripts/checks/check-known-gaps.py
run '日志级别（warn 不用于 404 / 跳过语义）' python3 scripts/checks/check-log-level.py
run '控制器纯度（HTTP 面只编排：禁直连 Mapper；裸转发 catch 只许减）' python3 scripts/checks/check-controller-purity.py
run '控制器请求/响应类型（新端点硬零：rawBody / 通配返回 / 手工 JSON / 固定 Map）' python3 scripts/checks/check-controller-contract-types.py
run '工具注册一致性（工具名常量 ↔ agenttools 实现 ↔ 分发 switch）' python3 scripts/checks/check-tool-registry.py
run '管线事件表（docs/architecture/pipeline-map.md 必须与插件代码同步）' python3 scripts/generators/gen-pipeline-map.py --check
run 'Port 对照表（docs/architecture/port-map.md 必须与接口/实现/调用方同步）' python3 scripts/generators/gen-port-map.py --check
run '链路文档（docs/architecture/qa-flow.md 引用的类必须存在）' python3 scripts/checks/check-qa-flow.py
run '跨模块同名类（同一简单类名不得出现在多个模块主码）' python3 scripts/checks/check-duplicate-classes.py
run '迁移代号（主码注释禁止批次号/日期戳；旧夹具名不得回流）' python3 scripts/checks/check-internal-codes.py
run '迁移叙事棘轮（v0.5.0 L1：注释只讲现在，不写迁移史）' python3 scripts/checks/check-comment-narrative.py
run '注释装饰（禁止整行横线分隔，统一 // ── 段名 ──）' python3 scripts/checks/check-comment-decor.py
run '模块/包映射（docs/architecture/module-package-map.md 必须与源码同步）' python3 scripts/generators/gen-module-map.py --check
run '业务域索引（docs/architecture/domain-index.md 必须与分类/源码同步）' python3 scripts/generators/gen-domain-index.py --check
run '业务域 package-info 四要素（种类/入口/契约面/依赖）' python3 scripts/checks/check-package-info-fields.py
run '能力种类边界（跨 kind 直连禁止；同 kind 允许）' python3 scripts/checks/check-capability-kinds.py
run '客户/记忆隔离（两域零互相引用）' python3 scripts/checks/check-customer-memory-isolation.py
run '前端包边界（共享包不得反向依赖应用）' python3 scripts/checks/check-fe-package-boundary.py
run '前端 API 路径对账（字面量 vs OpenAPI 快照形状；批量迁径后必跑）' python3 scripts/checks/check-fe-api-paths.py
run '前端 API 类型收敛（请求/响应只许引用生成类型；动态叶子逐条登记）' python3 scripts/checks/check-api-type-aliases.py
run '业务域包规模（>30 只许降；26-30 报警）' python3 scripts/checks/check-package-size.py
run '引用真实性（package-info/公开文档不得断链、旧包名、死路径）' python3 scripts/checks/check-reference-truth.py
run '路由权限覆盖（未登记公开路由/幽灵规则/对照表过期）' python3 scripts/checks/check-route-policy.py
run 'REST 三组路由迁移台账（快照↔台账双向对账；组外只许显式 infrastructure；--strict 留给 WP10 总验收）' python3 scripts/checks/check-api-route-groups.py
run '守卫自测：路由组台账守卫负向探针' python3 -m unittest discover -s scripts/tests -p 'test_api_route_groups.py'
run '守卫自测：控制器类型守卫负向探针' python3 -m unittest discover -s scripts/tests -p 'test_controller_contract_types.py'
run '控制器实体导入（C10：只许降）' python3 scripts/checks/check-controller-entity-imports.py
run '入库链路文档（ingest-flow.md 引用的类必须存在）' python3 scripts/checks/check-ingest-flow.py
run '版本一致性（Boot / springdoc / MyBatis-Plus jsqlparser / wrapper / Dockerfile）' python3 scripts/checks/check-version-consistency.py
run 'schema 对账（TestSchema 建表 vs migrations/versioned）' python3 scripts/checks/check-schema-parity.py
run '主键写入（INSERT/MERGE 显式带 id；无 IdType.AUTO 依赖 DB 默认）' python3 scripts/checks/check-insert-id.py
run '租户表分类（62 表 A/B/C/D/S 全覆盖，与迁移和探测注册表三方对账）' python3 scripts/checks/check-tenant-table-classification.py
run 'RLS 策略（每表 ENABLE+FORCE+分类策略；角色/函数/授权/收紧）' python3 scripts/checks/check-tenant-rls-policies.py
run 'i18n 错误清单（inventory.tsv 与源码扫描一致；expression 只许 allowlist 内）' python3 scripts/tools/error-i18n-inventory.py --allowlist --check

echo
# 汇总行**自计数**（B267 结项实测的漂移）：加第 12 个守卫时头注释/README/CI 都改了，唯独这里
# 的硬编码「十一守卫全绿」没人看（绿行的文案没人读）⇒ 数字漂了一个批次。此后 count 由 run()
# 自增，加守卫只需在下面加一行 run 调用，文案不用动。
if [ "$fail" -ne 0 ]; then
    echo '✗ 守卫未全绿（逐条结果见上）'
    exit 1
fi
echo "✓ ${ran} 守卫全绿"
