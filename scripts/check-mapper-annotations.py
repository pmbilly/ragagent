#!/usr/bin/env python3
"""守卫：Mapper 的一个方法不得挂两条 SQL 注解。

背景（2026-11-24 实际事故 ×2）：往 `SessionMapper` 插新方法时，整段
`/** … */ @Select(…) 方法声明` 被插到了**已有 `@Select` 与它的方法声明之间**。
Java 语法照样编译通过（注解顺位落到后面那个方法上），但 MyBatis 启动时抛
`BuilderException: Detected conflicting annotations '@Select' and '@Select'`，
服务直接起不来——编译期与既有静态检查全绿，只有启动才炸。

判据（低误报）：自上而下扫，累计「跨声明之间的注解链」；一个方法声明前若累计到
**两条 SQL 注解**（`@Select/@Insert/@Update/@Delete` 任意组合）⇒ 报红。
`@Results` / `@Options` / `@ResultMap` 与一条 SQL 注解共存是正常写法，不拦。

用法：`python3 scripts/check-mapper-annotations.py`
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
MAIN_SRC = ROOT / "backend/app/src/main/java"

SQL_ANN = re.compile(r"^\s*@(Select|Insert|Update|Delete)\b")
ANY_ANN = re.compile(r"^\s*@\w")
COMMENT = re.compile(r"^\s*(/\*|\*|//)")


def mapper_files() -> list[pathlib.Path]:
    return sorted(MAIN_SRC.rglob("mapper/*.java"))


def annotation_span_end(lines: list[str], start: int) -> int:
    """注解块的最后一行（括号配平到 0）。"""
    depth = 0
    opened = False
    for i in range(start, len(lines)):
        text = lines[i]
        depth += text.count("(") - text.count(")")
        if "(" in text:
            opened = True
        if opened and depth <= 0:
            return i
    return start


def declaration_span_end(lines: list[str], start: int) -> int:
    """方法声明（可能多行参数）的结束行：括号配平且以 ; 或 { 结束。"""
    depth = 0
    for i in range(start, len(lines)):
        text = lines[i]
        depth += text.count("(") - text.count(")")
        if depth <= 0 and i >= start:
            return i
    return start


def main() -> int:
    problems: list[str] = []
    scanned = 0
    for path in mapper_files():
        scanned += 1
        lines = path.read_text(encoding="utf-8", errors="ignore").split("\n")
        sql_anns: list[int] = []
        i = 0
        while i < len(lines):
            line = lines[i]
            if COMMENT.match(line) or not line.strip():
                i += 1
                continue
            if ANY_ANN.match(line):
                if SQL_ANN.match(line):
                    sql_anns.append(i)
                i = annotation_span_end(lines, i) + 1
                continue
            if "(" in line and line.strip()[0] not in '@*/}"':
                end = declaration_span_end(lines, i)
                if len(sql_anns) >= 2:
                    where = ", ".join(f"第 {n + 1} 行" for n in sql_anns)
                    problems.append(
                        f"{path.relative_to(ROOT)}:{i + 1} → 方法上挂了 {len(sql_anns)} 条 SQL 注解（{where}）"
                    )
                sql_anns = []
                i = end + 1
                continue
            sql_anns = []
            i += 1

    if problems:
        print("✗ Mapper 方法与 SQL 注解错位（MyBatis 启动会报 conflicting annotations）：")
        for item in problems:
            print(f"    {item}")
        print("  修法：新方法整体插到接口末尾（或目标方法声明之后），不要插在注解与方法之间。")
        return 1

    print(f"✓ Mapper 注解形态：{scanned} 个 mapper 文件，无方法挂多条 SQL 注解。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
