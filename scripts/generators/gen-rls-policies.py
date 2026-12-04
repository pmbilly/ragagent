#!/usr/bin/env python3
"""从 scripts/baselines/tenant-table-classification.json 生成 90_rls.sql。

生成内容与 V12 语义一致：三角色、策略辅助函数、57 表 ENABLE/FORCE RLS、
A/B/C/D 四类策略、app/owner/tool 授权。分类 JSON 是唯一事实源——新增表却忘记
登记，生成物里就不会有那张表的策略，守卫会立刻报红。

用法：
  python3 scripts/generators/gen-rls-policies.py          # 生成/更新 migrations/schema/90_rls.sql
  python3 scripts/generators/gen-rls-policies.py --check  # 校验生成物与分类 JSON 一致
"""

import argparse
import difflib
import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent.parent
DEFAULT_CLASSIFICATION = ROOT / "scripts" / "baselines" / "tenant-table-classification.json"
DEFAULT_OUTPUT = ROOT / "migrations" / "schema" / "90_rls.sql"

IDENT = re.compile(r"^[a-z_][a-z0-9_]*$")
CLASS_ORDER = ("A", "B", "C", "D")
CLASS_TITLES = {
    "A": "A 类：普通直接租户表（tenant_id = 当前租户 OR 合法 system）",
    "B": "B 类：平台内置目录共享读表（读含内置；写只允许本租户非内置）",
    "C": "C 类：租户主体表（键是 id）",
    "D": "D 类：全局身份/安全元数据（system-only）",
}

# 头部保留历史脚本路径：90_rls.sql 已进入 Flyway checksum，改头会让已有库校验失败。
HEADER = """-- =============================================================================
-- 90_rls.sql —— 由 scripts/gen-rls-policies.py 从
-- scripts/tenant-table-classification.json 生成；不要手改。
-- 57 表 FORCE RLS + A/B/C/D 策略 + ragagent_owner/app/tool 授权。
-- ============================================================================="""

ROLES_AND_FUNCTIONS = """-- ── 角色（幂等：不存在才创建；已存在只收紧危险属性，不动 LOGIN/密码） ──
DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ragagent_owner') THEN
    CREATE ROLE ragagent_owner NOLOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ragagent_app') THEN
    CREATE ROLE ragagent_app NOLOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ragagent_tool') THEN
    CREATE ROLE ragagent_tool NOLOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE;
  END IF;
END $$;

ALTER ROLE ragagent_owner NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE;
ALTER ROLE ragagent_app NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE;
ALTER ROLE ragagent_tool NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE;

DO $$
BEGIN
  EXECUTE format('GRANT CONNECT ON DATABASE %I TO ragagent_owner, ragagent_app, ragagent_tool', current_database());
END $$;
GRANT USAGE ON SCHEMA public TO ragagent_owner, ragagent_app, ragagent_tool;

-- ── 策略辅助函数（SECURITY INVOKER；tool 不在 system 名单内） ──
CREATE OR REPLACE FUNCTION public.ragagent_system_scope() RETURNS boolean
LANGUAGE sql STABLE SECURITY INVOKER AS $$
  SELECT coalesce(current_setting('app.tenant_id', true), '') = 'system'
     AND current_user IN ('ragagent_app', 'ragagent_owner')
$$;

CREATE OR REPLACE FUNCTION public.ragagent_tenant_id() RETURNS bigint
LANGUAGE sql STABLE SECURITY INVOKER AS $$
  SELECT CASE
    WHEN coalesce(current_setting('app.tenant_id', true), '') IN ('', 'system') THEN NULL
    ELSE current_setting('app.tenant_id', true)::bigint
  END
$$;

REVOKE ALL ON FUNCTION public.ragagent_system_scope() FROM PUBLIC;
REVOKE ALL ON FUNCTION public.ragagent_tenant_id() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.ragagent_system_scope() TO ragagent_owner, ragagent_app, ragagent_tool;
GRANT EXECUTE ON FUNCTION public.ragagent_tenant_id() TO ragagent_owner, ragagent_app, ragagent_tool;"""

TOOL_TABLES = ("knowledge_bases", "knowledges", "chunks")


def grants(table_names: set[str]) -> str:
    tool_tables = ", ".join(f"public.{table}" for table in TOOL_TABLES if table in table_names)
    return f"""-- ── 授权：app 全表 DML + 序列；tool 只读三表 ──
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO ragagent_owner, ragagent_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO ragagent_owner, ragagent_app;
GRANT SELECT ON {tool_tables} TO ragagent_tool;
DO $$
BEGIN
  IF to_regclass('public.flyway_schema_history') IS NOT NULL THEN
    REVOKE INSERT, UPDATE, DELETE ON public.flyway_schema_history FROM ragagent_app;
  END IF;
END $$;"""


def load_classification(path: pathlib.Path = DEFAULT_CLASSIFICATION) -> dict:
    return json.loads(pathlib.Path(path).read_text(encoding="utf-8"))


def validate(data: dict) -> list[dict]:
    tables = data.get("tables")
    if not isinstance(tables, list) or not tables:
        raise ValueError("分类 JSON 缺少非空 tables")
    seen = set()
    for entry in tables:
        table = entry.get("table", "")
        klass = entry.get("class", "")
        if not IDENT.match(table):
            raise ValueError(f"非法表名：{table!r}")
        if table in seen:
            raise ValueError(f"分类 JSON 重复表：{table}")
        seen.add(table)
        if klass not in CLASS_ORDER:
            raise ValueError(f"{table} 的分类未知：{klass!r}")
        if klass == "C" and not entry.get("tenantColumn"):
            raise ValueError(f"C 类 {table} 缺少 tenantColumn")
        if klass == "B":
            column = entry.get("builtinColumn")
            condition = entry.get("builtinCondition")
            if bool(column) == bool(condition):
                raise ValueError(f"B 类 {table} 必须且只能有 builtinColumn 或 builtinCondition")
            if column and not IDENT.match(column):
                raise ValueError(f"B 类 {table} 的 builtinColumn 非法：{column!r}")
            if condition and " IS NULL" not in condition.upper():
                raise ValueError(f"B 类 {table} 的 builtinCondition 必须是 ... IS NULL 形式")
    return tables


def generate(data: dict) -> str:
    tables = validate(data)
    by_class = {klass: [] for klass in CLASS_ORDER}
    for entry in tables:
        by_class[entry["class"]].append(entry)

    parts = [HEADER, ""]
    parts.append(ROLES_AND_FUNCTIONS)
    for klass in CLASS_ORDER:
        entries = sorted(by_class[klass], key=lambda entry: entry["table"])
        if not entries:
            continue
        parts.append("")
        parts.append(f"-- ── {CLASS_TITLES[klass]} ──")
        for entry in entries:
            parts.extend(table_policies(entry))
            parts.append("")
    parts.append(grants({entry["table"] for entry in tables}))
    return "\n".join(parts).rstrip("\n") + "\n"


def table_policies(entry: dict) -> list[str]:
    table = entry["table"]
    klass = entry["class"]
    lines = [
        f"ALTER TABLE public.{table} ENABLE ROW LEVEL SECURITY;",
        f"ALTER TABLE public.{table} FORCE ROW LEVEL SECURITY;",
    ]
    if klass in ("A", "C"):
        column = entry.get("tenantColumn") or "tenant_id"
        lines.extend([
            f"CREATE POLICY tenant_isolation ON public.{table} FOR ALL",
            f"  USING (public.ragagent_system_scope() OR {column} = public.ragagent_tenant_id())",
            f"  WITH CHECK (public.ragagent_system_scope() OR {column} = public.ragagent_tenant_id());",
        ])
    elif klass == "B":
        tenant = entry.get("tenantColumn") or "tenant_id"
        builtin_column = entry.get("builtinColumn")
        if builtin_column:
            readable = builtin_column
            writable = f"NOT {builtin_column}"
        else:
            readable = entry["builtinCondition"]
            writable = re.sub(r"\s+IS\s+NULL\s*$", " IS NOT NULL", readable, flags=re.IGNORECASE)
        lines.extend([
            f"CREATE POLICY tenant_directory_read ON public.{table} FOR SELECT",
            f"  USING (public.ragagent_system_scope() OR {tenant} = public.ragagent_tenant_id() OR {readable});",
            f"CREATE POLICY tenant_directory_insert ON public.{table} FOR INSERT",
            f"  WITH CHECK (public.ragagent_system_scope() OR ({tenant} = public.ragagent_tenant_id() AND {writable}));",
            f"CREATE POLICY tenant_directory_update ON public.{table} FOR UPDATE",
            f"  USING (public.ragagent_system_scope() OR ({tenant} = public.ragagent_tenant_id() AND {writable}))",
            f"  WITH CHECK (public.ragagent_system_scope() OR ({tenant} = public.ragagent_tenant_id() AND {writable}));",
            f"CREATE POLICY tenant_directory_delete ON public.{table} FOR DELETE",
            f"  USING (public.ragagent_system_scope() OR ({tenant} = public.ragagent_tenant_id() AND {writable}));",
        ])
    else:
        lines.extend([
            f"CREATE POLICY system_only ON public.{table} FOR ALL",
            "  USING (public.ragagent_system_scope())",
            "  WITH CHECK (public.ragagent_system_scope());",
        ])
    return lines


def check(data: dict, output: pathlib.Path = DEFAULT_OUTPUT) -> list[str]:
    output = pathlib.Path(output)
    if not output.exists():
        return [f"生成物不存在：{output}"]
    expected = generate(data)
    actual = output.read_text(encoding="utf-8")
    if expected == actual:
        return []
    diff = list(difflib.unified_diff(
        actual.splitlines(),
        expected.splitlines(),
        fromfile=str(output),
        tofile="gen-rls-policies.py 生成结果",
        lineterm="",
    ))
    return ["90_rls.sql 与分类 JSON 不一致（漂移）；先运行 gen-rls-policies.py"] + diff[:40]


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--classification", type=pathlib.Path, default=DEFAULT_CLASSIFICATION)
    parser.add_argument("--output", type=pathlib.Path, default=DEFAULT_OUTPUT)
    parser.add_argument("--check", action="store_true", help="只校验漂移，不写文件")
    args = parser.parse_args(argv)

    try:
        data = load_classification(args.classification)
        if args.check:
            errors = check(data, args.output)
            if errors:
                print("✗ RLS 生成检查失败：")
                for error in errors:
                    print("   " + error)
                return 1
            print(f"✓ RLS 生成一致：{args.output}")
            return 0
        sql = generate(data)
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_text(sql, encoding="utf-8")
        print(f"✓ 已生成 {args.output}")
        return 0
    except ValueError as error:
        print(f"✗ {error}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())