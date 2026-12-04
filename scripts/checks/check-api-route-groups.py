#!/usr/bin/env python3
"""REST 三组路由迁移矩阵守卫。

口径（REST 三组 API 实施方案 WP1）：
  · 台账 `scripts/baselines/api-route-migration.json` 是迁移期唯一逐 operation 台账；
  · OpenAPI 快照里的每个 operation 必须在台账中有账面：pending 条目的 legacy，
    或 done 条目的 target（迁移完成后的新径）；台账 pending 条目的 legacy 必须仍
    在快照中，done 条目的 legacy 消失正是迁移完成的定义；
  · target 的 group 只允许 admin/visitor/open/infrastructure，且必须与前缀一致
    （admin→/api/admin/v1，visitor→/api/v1，open→/api/open/v1，infrastructure→三组之外）；
  · target 路径变量必须是 legacy 路径变量的子集；确实要把查询参数/请求体字段提升为
    路径变量的条目，须在条目上登记 `shapeOverride: true` 并写明理由；
  · `done` 条目：所有 target 必须已存在于快照；不在 targets 中的 legacy 路径必须已从
    快照消失（action=delete 的条目 targets 为空同样按此校验）；
  · `pending` 条目：任何 target 都不得提前出现在快照里（禁止新旧别名共存）；
  · 三组之外的 operation 只允许 infrastructure 条目覆盖，未登记即失败；
  · `--strict`：任何 pending 都判失败（最终验收用）。

快照固定读入库的 `backend/app/src/test/resources/contracts/openapi-snapshot.json`，
不依赖本机 `target/openapi.json`；运行时一致性由 `OpenApiExportTest` 保证。
"""

import argparse
import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent.parent
SNAPSHOT = ROOT / "backend/app/src/test/resources/contracts/openapi-snapshot.json"
MATRIX = ROOT / "scripts/baselines/api-route-migration.json"

HTTP_METHODS = {"get", "post", "put", "delete", "patch", "head", "options", "trace"}
GROUP_PREFIX = {
    "admin": "/api/admin/v1",
    "visitor": "/api/v1",
    "open": "/api/open/v1",
}
GROUPS = set(GROUP_PREFIX) | {"infrastructure"}
VAR = re.compile(r"\{([^{}]+)\}")


def path_vars(path: str) -> list[str]:
    return VAR.findall(path)


def is_out_of_group(path: str) -> bool:
    return not any(path == p or path.startswith(p + "/") for p in GROUP_PREFIX.values())


def check(snapshot: dict, matrix: dict) -> list[str]:
    """返回全部违例描述；空列表 = 通过。"""
    errors: list[str] = []

    snapshot_ops: set[tuple[str, str]] = set()
    for path, methods in snapshot.get("paths", {}).items():
        for method in methods:
            if method.lower() in HTTP_METHODS:
                snapshot_ops.add((method.upper(), path))

    entries = matrix.get("entries")
    if not isinstance(entries, list):
        return ["台账缺少 entries 数组"]

    legacy_seen: set[tuple[str, str]] = set()
    for i, entry in enumerate(entries):
        where = f"entries[{i}]"
        legacy = entry.get("legacy") or {}
        method = str(legacy.get("method", "")).upper()
        path = legacy.get("path", "")
        key = (method, path)
        label = f"{where}({method} {path})"

        if not method or not path:
            errors.append(f"{label}: legacy 缺少 method/path")
            continue
        if key in legacy_seen:
            errors.append(f"{label}: legacy 重复登记（同一 method+path 不得多行）")
        legacy_seen.add(key)

        if entry.get("status") not in ("pending", "done"):
            errors.append(f"{label}: status 必须是 pending/done，实际 {entry.get('status')!r}")
        for field in ("domain", "controller"):
            if not entry.get(field):
                errors.append(f"{label}: 缺少 {field}")
        if entry.get("action") not in ("migrate", "delete"):
            errors.append(f"{label}: action 必须是 migrate/delete，实际 {entry.get('action')!r}")

        targets = entry.get("targets") or []
        infra = bool(entry.get("infrastructure"))
        if not targets and entry.get("action") != "delete" and not infra:
            errors.append(f"{label}: action=migrate 的条目必须有 targets（找不到目标即停止，不得留空）")
        if entry.get("action") == "delete" and targets:
            errors.append(f"{label}: action=delete 的条目不得有 targets")
        if infra and not is_out_of_group(path):
            errors.append(f"{label}: infrastructure:true 只允许三组之外的 legacy 登记")

        legacy_vars = set(path_vars(path))
        for t in targets:
            t_method = str(t.get("method", "")).lower()
            t_path = t.get("path", "")
            t_group = t.get("group", "")
            if t_method not in HTTP_METHODS:
                errors.append(f"{label}: target 方法非法 {t.get('method')!r}")
            if t_group not in GROUPS:
                errors.append(f"{label}: target group 非法 {t_group!r}")
                continue
            prefix = GROUP_PREFIX.get(t_group)
            if prefix is None:
                if not is_out_of_group(t_path):
                    errors.append(
                        f"{label}: target group=infrastructure 但路径 {t_path} 在三组之内")
            elif not (t_path == prefix or t_path.startswith(prefix + "/")):
                errors.append(f"{label}: target 前缀与 group={t_group} 不一致：{t_path}")

            if t_path and not entry.get("shapeOverride"):
                extra = set(path_vars(t_path)) - legacy_vars
                if extra:
                    errors.append(
                        f"{label}: target 引入 legacy 没有的路径变量 {sorted(extra)}"
                        "（确需提升变量请登记 shapeOverride:true 并写明理由）")

        legacy_out = is_out_of_group(path)
        if legacy_out and not infra:
            errors.append(f"{label}: 三组之外的 legacy 必须登记 infrastructure:true")
        if infra and targets and any(t.get("group") != "infrastructure" for t in targets):
            errors.append(f"{label}: infrastructure 条目的 target 只能是 infrastructure")
        if not legacy_out and targets and any(t.get("group") == "infrastructure" for t in targets):
            errors.append(f"{label}: 三组之内的 legacy 不得登记为 infrastructure")

    # 快照与台账双向对账：快照 op 必须要么是某 pending 条目的 legacy，
    # 要么是某 done 条目的 target（迁移完成后的账面）；矩阵 legacy 只对
    # pending 条目要求存在于快照（done 条目的 legacy 消失正是迁移完成的定义）。
    accounted: set[tuple[str, str]] = set()
    for entry in entries:
        legacy = entry.get("legacy") or {}
        method = str(legacy.get("method", "")).upper()
        path = legacy.get("path", "")
        if entry.get("status") != "done" and (method, path):
            accounted.add((method, path))
        elif entry.get("status") == "done" and entry.get("infrastructure") and not entry.get("targets"):
            # 基础设施保留态：legacy 本身即最终路径，计入快照账面。
            if method and path:
                accounted.add((method, path))
        for t in entry.get("targets") or []:
            t_method = str(t.get("method", "")).upper()
            t_path = t.get("path", "")
            if t_method and t_path:
                accounted.add((t_method, t_path))
    for op in sorted(snapshot_ops):
        if op not in accounted:
            errors.append(f"快照 operation 未登记台账：{op[0]} {op[1]}")
            continue
    for entry in entries:
        legacy = entry.get("legacy") or {}
        method = str(legacy.get("method", "")).upper()
        path = legacy.get("path", "")
        if not method or not path:
            continue
        label = f"{method} {path}"
        if entry.get("status") != "done" and (method, path) not in snapshot_ops:
            errors.append(f"台账幽灵条目（快照中不存在）：{label}")

        status = entry.get("status")
        targets = entry.get("targets") or []
        target_ops = {(str(t.get("method", "")).upper(), t.get("path", "")) for t in targets}
        if status == "done":
            if entry.get("infrastructure") and not targets:
                # 组外基础设施的最终态就是保留：不需要 target，也不要求 legacy 消失。
                continue
            missing = [t for t in target_ops if t not in snapshot_ops]
            for m, p in missing:
                errors.append(f"done 条目 target 不存在于快照：{m.upper()} {p}（{label}）")
            legacy_in_targets = (method, path) in target_ops
            if not legacy_in_targets and (method, path) in snapshot_ops:
                errors.append(f"done 条目 legacy 仍在快照且未作为 target 保留：{label}")
        elif status == "pending":
            for m, p in target_ops:
                if (m, p) == (method, path):
                    continue  # 访客路径不变：legacy 与 target 相同是合法登记
                if (m, p) in snapshot_ops:
                    errors.append(f"pending 条目的 target 已出现在快照（新旧别名共存）：{m.upper()} {p}（{label}）")

    pending = sum(1 for e in entries if e.get("status") == "pending")
    return errors, {"entries": len(entries), "pending": pending}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--snapshot", type=pathlib.Path, default=SNAPSHOT)
    parser.add_argument("--matrix", type=pathlib.Path, default=MATRIX)
    parser.add_argument("--strict", action="store_true", help="任何 pending 都判失败")
    parser.add_argument("--report", action="store_true", help="输出分组统计")
    args = parser.parse_args()

    snapshot = json.loads(args.snapshot.read_text(encoding="utf-8"))
    matrix = json.loads(args.matrix.read_text(encoding="utf-8"))
    result = check(snapshot, matrix)
    errors, stats = result if isinstance(result, tuple) else (result, {})
    if args.report:
        groups: dict[str, int] = {}
        for entry in matrix.get("entries", []):
            for t in entry.get("targets") or []:
                groups[t.get("group", "?")] = groups.get(t.get("group", "?"), 0) + 1
        print(f"条目 {stats.get('entries')} · pending {stats.get('pending')} · "
              f"targets 分组 {dict(sorted(groups.items()))}")
    if errors:
        for e in errors:
            print(f"✗ {e}")
        print(f"✗ 路由组守卫失败：{len(errors)} 处违例")
        return 1
    msg = f"✓ 路由组守卫通过：{stats.get('entries')} 条目，pending {stats.get('pending')}"
    if args.strict and stats.get("pending"):
        print(f"✗ --strict：仍有 {stats.get('pending')} 条 pending")
        return 1
    print(msg)
    return 0


if __name__ == "__main__":
    sys.exit(main())
