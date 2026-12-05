#!/usr/bin/env python3
"""主键写入守卫：自定义 Insert 必须显式携带 id（全部迁移的代理键无 DB 默认）。

背景（2026-12-03 实锤）：
  V1 基线把 51 张表的 id 统一成 `bigint NOT NULL` 且**没有 DB 默认值**；应用侧用
  雪花 id 赋值。两条路径会漏 id 且只在真 PG 暴露：
    R1 自定义 SQL（@Insert / Mapper XML / JdbcTemplate）列集漏写 id；
    R2 实体 @TableId(type = IdType.AUTO) 依赖数据库生成 id（V1 无 identity/sequence）。
  H2 测试库若给 id 配了 IDENTITY，会把这些错误静默吞掉，所以需要静态守卫。

判据（硬零）：
  R1 扫描 backend/*/src/main 的 Java 与 resources/mapper/**/*.xml 中的
     INSERT/MERGE INTO <table> (<列集>)：
     目标表在全部迁移（V1 起）里 id 无 DB 默认，而列集不含 id → 红。
     列集里出现常量/动态拼接（如 "(" + COLS + ")"）无法静态判定 → 跳过；
     XML 的 <include refid> 会先展开（同文件内），无法解析的保持原样并跳过。
     注解 SQL 迁 XML 后本守卫必须继续有效——只扫 Java 会让 R1 静默失明。
  R2 扫描 @TableName 实体：@TableId 为 IdType.AUTO 且目标表 id 无 DB 默认 → 红。
"""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent.parent
VERSIONED = sorted((ROOT / "migrations/versioned").glob("V*.sql"))
BACKEND = ROOT / "backend"
MAPPER_ROOT = ROOT / "backend/app/src/main/resources/mapper"

CONSTRAINT_HEADS = {"primary", "constraint", "foreign", "unique", "key", "check", "index"}


def id_columns() -> dict[str, bool]:
    """table -> id 列是否有 DB 默认（identity/serial/default/nextval）。缺 id 列的表不登记。"""
    sql = "\n".join(re.sub(r"--[^\n]*", "", p.read_text(encoding="utf-8")) for p in VERSIONED)
    out: dict[str, bool] = {}
    for m in re.finditer(r"CREATE\s+TABLE\s+(?:public\.)?(\w+)\s*\((.*?)\n\);", sql, re.S | re.I):
        name = m.group(1).lower()
        for line in m.group(2).splitlines():
            col = line.strip().rstrip(",")
            if re.match(r'^"?id"?\s+', col, re.I):
                has_default = bool(re.search(r"DEFAULT|IDENTITY|SERIAL|NEXTVAL", col, re.I))
                out[name] = has_default
                break
    return out


def strip_comments(text: str) -> str:
    """去掉块注释与整行 `//` 注释；不碰行内 //（SQL 里可能出现 http://）。"""
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    return re.sub(r"(?m)^\s*//[^\n]*", "", text)


def normalize_java_literals(text: str) -> str:
    """把相邻 Java 字符串字面量拼起来（`"a" + "b"` → `ab`）。"""
    return re.sub(r'"\s*\+\s*"', "", text)


def scan_inserts(path: pathlib.Path, text: str, id_tables: dict[str, bool], findings: list[str]) -> None:
    norm = normalize_java_literals(text)
    pat = re.compile(r"(?:INSERT\s+INTO|MERGE\s+INTO)\s+(?:public\.)?(\w+)\s*\(([^)]*)\)", re.I)
    for m in pat.finditer(norm):
        table = m.group(1).lower()
        if table not in id_tables or id_tables[table]:
            continue
        cols = [c.strip().strip('"`').lower() for c in m.group(2).split(",")]
        cols = [c for c in cols if re.fullmatch(r"[a-z_][a-z0-9_]*", c)]
        if not cols:
            continue  # 动态列集（常量拼接）无法静态判定
        if "id" not in cols:
            findings.append(f"R1 {path.relative_to(ROOT)}: {table} INSERT 列集缺 id（V1 该列无 DB 默认）")


def scan_entities(path: pathlib.Path, text: str, id_tables: dict[str, bool], findings: list[str]) -> None:
    table = re.search(r'@TableName\(\s*(?:value\s*=\s*)?"([^"]+)"', text)
    if not table:
        return
    name = table.group(1).lower()
    if name not in id_tables or id_tables[name]:
        return
    m = re.search(r"@TableId\s*\(([^)]*)\)", text)
    if m and re.search(r"IdType\.AUTO", m.group(1)):
        findings.append(
            f"R2 {path.relative_to(ROOT)}: @TableName(\"{name}\") 用 IdType.AUTO，"
            "但 V1 该表 id 无 DB 默认")


def strip_xml_comments(text: str) -> str:
    return re.sub(r"<!--.*?-->", "", text, flags=re.S)


def expand_includes(body: str, fragments: dict[str, str], depth: int = 0) -> str:
    """展开同文件 <include refid>；未解析的保留原样（后续动态列集判定会跳过）。"""
    if depth > 5:
        return body
    expanded = re.sub(
        r'<include\s+refid="([^"]+)"\s*/>',
        lambda m: fragments.get(m.group(1), m.group(0)),
        body)
    return expanded if expanded == body else expand_includes(expanded, fragments, depth + 1)


def scan_mapper_xml(id_tables: dict[str, bool], findings: list[str]) -> None:
    """注解 SQL 迁 XML 后，R1 必须继续扫描 Mapper XML（否则守卫静默失明）。"""
    if not MAPPER_ROOT.is_dir():
        return
    for path in sorted(MAPPER_ROOT.rglob("*.xml")):
        text = strip_xml_comments(path.read_text(encoding="utf-8", errors="ignore"))
        fragments = {
            m.group(1): m.group(2)
            for m in re.finditer(r'<sql\s+id="([^"]+)"[^>]*>(.*?)</sql>', text, re.S)
        }
        for m in re.finditer(r'<insert\s+id="([^"]+)"[^>]*>(.*?)</insert>', text, re.S):
            body = expand_includes(m.group(2), fragments)
            if "INSERT INTO" in body or "MERGE INTO" in body:
                scan_inserts(path, body, id_tables, findings)


def main() -> int:
    if not VERSIONED:
        print("✗ 找不到迁移脚本：migrations/versioned/V*.sql")
        return 1
    id_tables = id_columns()
    findings: list[str] = []
    files = [p for p in BACKEND.rglob("*.java") if "/src/main/" in p.as_posix()]
    for path in sorted(files):
        text = strip_comments(path.read_text(encoding="utf-8", errors="ignore"))
        if "INSERT INTO" in text or "MERGE INTO" in text:
            scan_inserts(path, text, id_tables, findings)
        if "@TableName" in text and "@TableId" in text:
            scan_entities(path, text, id_tables, findings)
    scan_mapper_xml(id_tables, findings)
    if findings:
        print(f"✗ 主键写入守卫失败：{len(findings)} 处")
        for item in findings:
            print(f"   {item}")
        print("  正解：显式给 id（雪花/IdWorker）；不要依赖 DB 默认或 IdType.AUTO。")
        return 1
    print("✓ 守卫通过：INSERT/MERGE 均显式带 id；无依赖 DB 默认的 IdType.AUTO 实体。")
    return 0


if __name__ == "__main__":
    sys.exit(main())