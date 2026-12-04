#!/usr/bin/env python3
"""RLS 策略守卫：每张表都必须有 ENABLE + FORCE + 与分类匹配的策略，角色/函数/授权不缺。

为什么需要：策略全是 SQL 文本，漏一张表不会报错——它只是安静地没有隔离。
本守卫把 `scripts/baselines/tenant-table-classification.json` 的分类与 migrations 里的
DDL 对账：

  R1 角色：ragagent_owner/app/tool 必须存在且 NOBYPASSRLS；函数必须 SECURITY INVOKER
  R2 覆盖：A/B/C/D 每张表都有 ENABLE + FORCE ROW LEVEL SECURITY
  R3 策略：A=tenant_isolation；B=tenant_directory_{read,insert,update,delete}；
          C=tenant_isolation（键 id）；D=system_only
  R4 授权：app 有全表 DML + 序列；tool 只读 knowledge_bases/knowledges/chunks
  R5 收紧：5 张 V11 加列表必须有 SET NOT NULL 或建表内联 NOT NULL

红态探针（任一必须非零退出）：删一张表的 ENABLE / 删 tool 的 SELECT 授权 /
把函数改成 SECURITY DEFINER / 删掉某张 B 类表的 read 策略。

用法：python3 scripts/checks/check-tenant-rls-policies.py [--verbose]
"""

import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent.parent
CLASSIFICATION = ROOT / "scripts/baselines/tenant-table-classification.json"
MIGRATIONS = sorted((ROOT / "migrations/versioned").glob("V*.sql"))

POLICY_BY_CLASS = {
    "A": ["tenant_isolation"],
    "B": ["tenant_directory_read", "tenant_directory_insert",
          "tenant_directory_update", "tenant_directory_delete"],
    "C": ["tenant_isolation"],
    "D": ["system_only"],
    "S": [],
}
V11_TABLES = ["embeddings", "messages", "knowledge_processing_spans",
              "knowledge_tag_relations", "resource_access_grants"]
TOOL_TABLES = ["knowledge_bases", "knowledges", "chunks"]


def sql_text() -> str:
    return "\n".join(re.sub(r"--[^\n]*", "", p.read_text(encoding="utf-8")) for p in MIGRATIONS)


def main() -> int:
    verbose = "--verbose" in sys.argv
    problems: list[str] = []
    sql = sql_text()

    data = json.loads(CLASSIFICATION.read_text(encoding="utf-8"))
    tables = {t["table"]: t["class"] for t in data["tables"]}

    for role in ("ragagent_owner", "ragagent_app", "ragagent_tool"):
        if not re.search(rf"CREATE ROLE {role}\b", sql, re.IGNORECASE):
            problems.append(f"R1 缺少角色：{role}")
        if not re.search(rf"ALTER ROLE {role} [^;]*NOBYPASSRLS", sql, re.IGNORECASE):
            problems.append(f"R1 角色 {role} 未声明 NOBYPASSRLS")

    for fn in ("ragagent_system_scope", "ragagent_tenant_id"):
        if not re.search(rf"FUNCTION public\.{fn}\(", sql, re.IGNORECASE):
            problems.append(f"R1 缺少策略函数：{fn}")
        if re.search(rf"FUNCTION public\.{fn}\([^)]*\)[^$]*SECURITY DEFINER", sql, re.IGNORECASE):
            problems.append(f"R1 策略函数必须是 SECURITY INVOKER：{fn}")

    enabled = set(re.findall(r"ALTER TABLE public\.(\w+) ENABLE ROW LEVEL SECURITY", sql))
    forced = set(re.findall(r"ALTER TABLE public\.(\w+) FORCE ROW LEVEL SECURITY", sql))
    policies: dict[str, set[str]] = {}
    for name, table in re.findall(r"CREATE POLICY (\w+) ON public\.(\w+)", sql):
        policies.setdefault(name, set()).add(table)

    for table, klass in sorted(tables.items()):
        if klass == "S":
            continue
        if table not in enabled:
            problems.append(f"R2 缺 ENABLE ROW LEVEL SECURITY：{table}")
        if table not in forced:
            problems.append(f"R2 缺 FORCE ROW LEVEL SECURITY：{table}")
        for name in POLICY_BY_CLASS[klass]:
            if table not in policies.get(name, set()):
                problems.append(f"R3 {klass} 类 {table} 缺策略：{name}")

    if not re.search(
            r"GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO [^;]*\bragagent_app\b",
            sql, re.IGNORECASE):
        problems.append("R4 app 缺全表 DML 授权")
    if not re.search(
            r"GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO [^;]*\bragagent_app\b",
            sql, re.IGNORECASE):
        problems.append("R4 app 缺序列授权")
    for table in TOOL_TABLES:
        pattern = r"GRANT SELECT ON [^;]*\b" + table + r"\b[^;]*TO ragagent_tool"
        if not re.search(pattern, sql, re.IGNORECASE):
            problems.append(f"R4 tool 缺 {table} 的 SELECT 授权")

    for table in V11_TABLES:
        tightened = re.search(
            rf"ALTER TABLE public\.{table} ALTER COLUMN tenant_id SET NOT NULL", sql, re.IGNORECASE)
        inline = re.search(
            rf"CREATE TABLE (?:IF NOT EXISTS )?(?:public\.)?{table}\s*\([^;]*?tenant_id bigint NOT NULL",
            sql, re.IGNORECASE | re.DOTALL)
        if not tightened and not inline:
            problems.append(f"R5 缺 tenant_id NOT NULL：{table}")

    counts = {k: sum(1 for v in tables.values() if v == k) for k in POLICY_BY_CLASS}
    if verbose:
        print(f"  表 {len(tables)}（A {counts['A']} · B {counts['B']} · C {counts['C']} · D {counts['D']} · S {counts['S']}）")
        print(f"  ENABLE {len(enabled)} · FORCE {len(forced)} · 策略组 {len(policies)}")

    if problems:
        print("✗ RLS 策略守卫失败：")
        for p in problems:
            print("   " + p)
        return 1
    print(f"✓ RLS 策略：{len(tables)} 表（S 系统表 {counts['S']} 张不挂 RLS）ENABLE+FORCE 与策略一致；角色/函数/授权齐备")
    return 0


if __name__ == "__main__":
    sys.exit(main())
