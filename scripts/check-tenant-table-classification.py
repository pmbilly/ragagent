#!/usr/bin/env python3
"""租户表分类守卫：57 张表必须各有且只有一个分类，分类必须与迁移和探测注册表一致。

为什么需要：租户插件 + RLS 之后，隔离强度取决于「每张表属于 A/B/C/D 哪一类」。
分类只写在方案文档里时，新增一张表很容易被漏掉——它会以默认语义静默加入系统，
而不是在闸门里红。本守卫把分类变成三方可执行事实：

  F1 覆盖：`migrations/versioned/V*.sql` 里的每张表都在
     `scripts/tenant-table-classification.json` 有且只有一个条目；分类里不得有已不存在的表
  F2 列一致：A 类 `columnState=present` 必须有 `tenant_id`；`pending` 必须还没有该列
     （加列批次必须同步把状态改成 present，否则红）；B 类必须有 `tenant_id` 与内置信号；
     C 类租户键必须存在；带 `tenant_id` 的表只能是 A/B（`users` 是登记的 D 类例外）
  F3 注册表：`TenantFilterGuard.TENANT_TABLES` 必须等于分类里 `probeRegistry=true` 的集合

F3 是过渡期的双向棘轮：PR 0 把 `customers` 补进注册表；后续批次删表注册时，
两处必须一起改，不允许只改一边。

红态探针（任一必须非零退出）：
  ① 在 migrations/versioned 加一个未分类的 `CREATE TABLE`；
  ② 从分类 JSON 删掉 `customers`；
  ③ 从 `TenantFilterGuard.TENANT_TABLES` 删掉 `customers`；
  ④ 把某张 A 类 `pending` 表的 `columnState` 写成 `present`。

用法：python3 scripts/check-tenant-table-classification.py [--verbose]
"""

import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
CLASSIFICATION = ROOT / "scripts/tenant-table-classification.json"
MIGRATIONS = sorted((ROOT / "migrations/versioned").glob("V*.sql"))
TENANT_GUARD = ROOT / "backend/framework/src/main/java/com/ragagent/framework/persistence/TenantFilterGuard.java"

CONSTRAINT_HEADS = {"primary", "unique", "constraint", "foreign", "key", "index", "check"}
VALID_CLASSES = {"A", "B", "C", "D"}


def split_top_level(body: str) -> list[str]:
    parts, depth, current = [], 0, []
    for ch in body:
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
        if ch == "," and depth == 0:
            parts.append("".join(current))
            current = []
        else:
            current.append(ch)
    if current:
        parts.append("".join(current))
    return parts


def parse_create_table(sql: str):
    m = re.search(
        r"CREATE\s+TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?(?:\w+\.)?[\"`]?(\w+)[\"`]?\s*\(",
        sql,
        re.IGNORECASE,
    )
    if not m:
        return None
    name = m.group(1).lower()
    body = sql[m.end():]
    body = re.sub(r"'(?:[^']|'')*'", "''", body)
    depth, end = 1, None
    for i, ch in enumerate(body):
        if ch == "(":
            depth += 1
        elif ch == ")":
            depth -= 1
            if depth == 0:
                end = i
                break
    if end is None:
        return None
    cols = []
    for piece in split_top_level(body[:end]):
        piece = piece.strip()
        if not piece:
            continue
        head = re.split(r"\s+", piece)[0].strip("\"`").lower()
        if head in CONSTRAINT_HEADS:
            continue
        cols.append(head)
    return name, cols


def migration_tables() -> dict[str, list[str]]:
    tables: dict[str, list[str]] = {}
    for path in MIGRATIONS:
        text = re.sub(r"--[^\n]*", "", path.read_text(encoding="utf-8"))
        for stmt in text.split(";"):
            parsed = parse_create_table(stmt)
            if not parsed:
                continue
            name, cols = parsed
            tables[name] = list(dict.fromkeys(tables.get(name, []) + cols))
    for path in MIGRATIONS:
        text = re.sub(r"--[^\n]*", "", path.read_text(encoding="utf-8"))
        for m in re.finditer(
            r"ALTER\s+TABLE\s+(?:\w+\.)?[\"`]?(\w+)[\"`]?[^;]*?ADD\s+COLUMN\s+(?:IF\s+NOT\s+EXISTS\s+)?[\"`]?(\w+)",
            text,
            re.IGNORECASE,
        ):
            table, col = m.group(1).lower(), m.group(2).lower()
            if table in tables and col not in tables[table]:
                tables[table].append(col)
    return tables


def probe_registry() -> set[str]:
    text = TENANT_GUARD.read_text(encoding="utf-8")
    block = text.split("TENANT_TABLES = Set.of(", 1)[1].split(");", 1)[0]
    return set(re.findall(r'"([^"]+)"', block))


def main() -> int:
    verbose = "--verbose" in sys.argv
    problems: list[str] = []

    data = json.loads(CLASSIFICATION.read_text(encoding="utf-8"))
    entries = data["tables"]
    classified: dict[str, dict] = {}
    for entry in entries:
        table = entry.get("table", "")
        if table in classified:
            problems.append(f"F1 分类重复：{table} 出现多次")
        classified[table] = entry
        if entry.get("class") not in VALID_CLASSES:
            problems.append(f"F1 分类非法：{table} → {entry.get('class')!r}（只允许 A/B/C/D）")

    tables = migration_tables()
    for table in sorted(set(tables) - set(classified)):
        problems.append(f"F1 未分类的新表：{table}（在 migrations 里存在，但分类 JSON 没有条目）")
    for table in sorted(set(classified) - set(tables)):
        problems.append(f"F1 过期分类：{table}（分类 JSON 有，但 migrations 里已不存在）")

    with_tenant_column = {t for t, cols in tables.items() if "tenant_id" in cols}
    for table, entry in sorted(classified.items()):
        if table not in tables:
            continue
        cols = set(tables[table])
        klass = entry.get("class")
        if klass == "A":
            column = entry.get("tenantColumn")
            state = entry.get("columnState")
            if column != "tenant_id":
                problems.append(f"F2 A 类租户列必须是 tenant_id：{table} → {column!r}")
            if state == "present" and "tenant_id" not in cols:
                problems.append(f"F2 A 类声明已有租户列，但迁移里没有 tenant_id：{table}")
            if state == "pending" and "tenant_id" in cols:
                problems.append(
                    f"F2 A 类已加上 tenant_id，请把 columnState 改为 present 并评估 probeRegistry：{table}")
            if state not in {"present", "pending"}:
                problems.append(f"F2 A 类 columnState 非法：{table} → {state!r}")
        elif klass == "B":
            if "tenant_id" not in cols:
                problems.append(f"F2 B 类必须有 tenant_id：{table}")
            builtin_column = entry.get("builtinColumn")
            builtin_condition = entry.get("builtinCondition")
            if not builtin_column and not builtin_condition:
                problems.append(f"F2 B 类必须声明 builtinColumn 或 builtinCondition：{table}")
            if builtin_column and builtin_column not in cols:
                problems.append(f"F2 B 类内置信号列不存在：{table}.{builtin_column}")
            if builtin_column and builtin_column != "is_builtin":
                problems.append(f"F2 B 类内置信号列只认 is_builtin：{table} → {builtin_column}")
        elif klass == "C":
            column = entry.get("tenantColumn")
            if not column or column not in cols:
                problems.append(f"F2 C 类租户键不存在：{table}.{column}")
        elif klass == "D":
            if "tenant_id" in cols and "home" not in entry.get("note", ""):
                problems.append(
                    f"F2 D 类带 tenant_id 必须在 note 写明它是 home 元数据：{table}")

        if "tenant_id" in cols and klass not in {"A", "B", "D"}:
            problems.append(f"F2 带 tenant_id 的表只能是 A/B/D：{table} → {klass}")

    expected_probe = {t for t, e in classified.items() if e.get("probeRegistry")}
    actual_probe = probe_registry()
    for table in sorted(expected_probe - actual_probe):
        problems.append(f"F3 分类要求探测但 TenantFilterGuard.TENANT_TABLES 未登记：{table}")
    for table in sorted(actual_probe - expected_probe):
        problems.append(f"F3 TenantFilterGuard.TENANT_TABLES 多登记（分类未要求）：{table}")

    if verbose:
        counts = {k: sum(1 for e in entries if e.get("class") == k) for k in sorted(VALID_CLASSES)}
        pending = sorted(t for t, e in classified.items() if e.get("columnState") == "pending")
        print(f"  迁移表 {len(tables)} / 分类条目 {len(entries)}")
        print(f"  A {counts['A']} · B {counts['B']} · C {counts['C']} · D {counts['D']}")
        print(f"  探测注册表 {len(actual_probe)} 张；待加列 {len(pending)} 张：{', '.join(pending)}")

    if problems:
        print("✗ 租户表分类守卫失败：")
        for p in problems:
            print("   " + p)
        print("  新增/删除表先改 scripts/tenant-table-classification.json，再同步探测注册表。")
        return 1

    counts = {k: sum(1 for e in entries if e.get("class") == k) for k in sorted(VALID_CLASSES)}
    print(
        f"✓ 租户表分类：{len(tables)} 张表 = A {counts['A']} + B {counts['B']} + C {counts['C']} + D {counts['D']}"
        f"；探测注册表 {len(actual_probe)} 张与分类一致")
    return 0


if __name__ == "__main__":
    sys.exit(main())
