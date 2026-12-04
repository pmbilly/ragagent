#!/usr/bin/env python3
"""把 migrations/schema/*.sql 按文件名拼成 V1__baseline.sql。

`migrations/schema` 是 V1 的唯一可读源：一个域一个文件，按 `00_extensions`、
`10_foundation` … `90_rls` 的数字前缀排序。脚本只做拼接，不解析 SQL。

用法：
  python3 scripts/generators/assemble-v1-baseline.py          # 生成/更新 migrations/versioned/V1__baseline.sql
  python3 scripts/generators/assemble-v1-baseline.py --check  # 校验生成物与分域源逐字节一致（CI/守卫用）
"""

import argparse
import difflib
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent.parent
DEFAULT_SOURCE = ROOT / "migrations" / "schema"
DEFAULT_OUTPUT = ROOT / "migrations" / "versioned" / "V1__baseline.sql"

# 头部保留历史脚本路径：V1__baseline.sql 已进入 Flyway checksum，改头会让已有库校验失败。
HEADER = """-- =============================================================================
-- V1__baseline.sql —— 由 scripts/assemble-v1-baseline.py 生成，不要手改。
-- 源文件：migrations/schema/*.sql，按文件名排序拼接（00_extensions … 90_rls）。
-- ============================================================================="""


def source_files(source_dir: pathlib.Path) -> list[pathlib.Path]:
    source_dir = pathlib.Path(source_dir)
    if not source_dir.is_dir():
        raise ValueError(f"分域源目录不存在：{source_dir}")
    files = sorted(
        (path for path in source_dir.iterdir() if path.is_file() and path.suffix == ".sql"),
        key=lambda path: path.name,
    )
    if not files:
        raise ValueError(f"分域源目录没有 .sql 文件：{source_dir}")
    return files


def assemble(source_dir: pathlib.Path) -> str:
    files = source_files(source_dir)
    parts = [HEADER.rstrip("\n")]
    for path in files:
        parts.append("")
        parts.append(f"-- ── 源文件：{path.name} ──────────────────────────────────────────")
        parts.append(path.read_text(encoding="utf-8").rstrip("\n"))
    return "\n".join(parts).rstrip("\n") + "\n"


def write_baseline(source_dir: pathlib.Path, output: pathlib.Path) -> None:
    output = pathlib.Path(output)
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(assemble(source_dir), encoding="utf-8")


def check(source_dir: pathlib.Path, output: pathlib.Path) -> list[str]:
    output = pathlib.Path(output)
    if not output.exists():
        return [f"生成物不存在：{output}"]
    expected = assemble(source_dir)
    actual = output.read_text(encoding="utf-8")
    if expected == actual:
        return []
    diff = list(difflib.unified_diff(
        actual.splitlines(),
        expected.splitlines(),
        fromfile=str(output),
        tofile="assemble-v1-baseline.py 生成结果",
        lineterm="",
    ))
    return ["V1 与 migrations/schema 分域源不一致（漂移）；先运行 assemble-v1-baseline.py"] + diff[:40]


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=pathlib.Path, default=DEFAULT_SOURCE,
                        help="分域源目录（默认 migrations/schema）")
    parser.add_argument("--output", type=pathlib.Path, default=DEFAULT_OUTPUT,
                        help="输出文件（默认 migrations/versioned/V1__baseline.sql）")
    parser.add_argument("--check", action="store_true", help="只校验漂移，不写文件")
    args = parser.parse_args(argv)

    try:
        if args.check:
            errors = check(args.source, args.output)
            if errors:
                print("✗ V1 组装检查失败：")
                for error in errors:
                    print("   " + error)
                return 1
            print(f"✓ V1 组装一致：{args.output}")
            return 0
        write_baseline(args.source, args.output)
        print(f"✓ 已生成 {args.output}")
        return 0
    except ValueError as error:
        print(f"✗ {error}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())