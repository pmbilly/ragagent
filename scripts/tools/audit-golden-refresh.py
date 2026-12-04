#!/usr/bin/env python3
"""B14 金片重录的语义审计：只允许响应码变化，其余字段必须是掩码可归一的动态值。

为什么需要：重录会把「掩码后的实际响应」写回金片，动态值（id/时间戳/占位符）与
格式（单行/排序）都会变。逐字节 diff 无法区分「码切换」与「契约漂移」，
所以按解析后的字段比较：

- 允许变化：`code`（含嵌套 `error.code`）。
- 允许动态值：键名为 id/时间戳/token 等字段；任一值含 `<placeholder>` 标记；
  字符串内的 UUID 与 ISO 时间戳归一后相等。
- 其余差异即失败，逐文件列出路径。

用法（在提交前、金片已重录但未 commit 时）：

    python3 scripts/tools/audit-golden-refresh.py
"""

from __future__ import annotations

import json
import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent.parent
FX = "backend/app/src/testFixtures/resources/contracts/"

UUID = re.compile(r"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
TS = re.compile(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9:.]+(?:Z|[+-][0-9:]+)")
PLACEHOLDER = re.compile(r"<[A-Za-z_][\w-]*>")
DYNAMIC_KEYS = {
    "affected",
    "apiKey",
    "creatorName",
    "dbVersion",
    "elapsedMs",
    "generatedPassword",
    "inviteUrl",
    "refreshToken",
    "token",
    "updated_at",
    "uptimeSeconds",
}


def changed_files() -> list[pathlib.Path]:
    out = subprocess.run(
        ["git", "status", "--porcelain", "--", FX], cwd=ROOT, capture_output=True, text=True, check=True
    ).stdout
    return [ROOT / line[3:].strip() for line in out.splitlines() if line.strip()]


def head_text(path: pathlib.Path) -> str:
    rel = path.relative_to(ROOT).as_posix()
    return subprocess.run(
        ["git", "show", f"HEAD:{rel}"], cwd=ROOT, capture_output=True, text=True, errors="ignore", check=True
    ).stdout


def parse(text: str):
    # 旧金片里存在 `""<ts>""`（掩码替换把引号叠了一层）；先压回单层。
    text = re.sub(r'""(<[^<>"]*>)""', r'"\1"', text)
    # 仅把「作为 JSON 值出现」的裸占位符补引号（`"msg": <epoch>,`），
    # 不碰字符串内部的 `: <...>`（如 SSRF 诊断文案）。
    quoted = re.sub(r'(?<=:)\s*(<[^<>\s"]*>)\s*(?=[,}\]])', r'"\1"', text)
    return json.loads(quoted)


def flatten(node, prefix: str = "") -> dict[str, object]:
    out: dict[str, object] = {}
    if isinstance(node, dict):
        for key, value in node.items():
            out.update(flatten(value, f"{prefix}.{key}" if prefix else key))
    elif isinstance(node, list):
        for index, value in enumerate(node):
            out.update(flatten(value, f"{prefix}[{index}]"))
    else:
        out[prefix] = node
    return out


def leaf_key(path: str) -> str:
    return re.sub(r"\[\d+\]", "", path.split(".")[-1])


def is_dynamic(key: str, value: object, other: object) -> bool:
    if key == "code":
        return True
    if key in DYNAMIC_KEYS or key.endswith(("Id", "At", "Time")):
        return True
    if isinstance(value, str) and PLACEHOLDER.search(value):
        return True
    if isinstance(other, str) and PLACEHOLDER.search(other):
        return True
    return False


def normalize(value: object) -> object:
    if isinstance(value, str):
        return TS.sub("<ts>", UUID.sub("<uuid>", value))
    return value


def json_diff(old: str, new: str) -> list[str]:
    before, after = flatten(parse(old)), flatten(parse(new))
    paths = []
    for path in sorted(set(before) | set(after)):
        left, right = before.get(path), after.get(path)
        if left == right:
            continue
        if is_dynamic(leaf_key(path), left, right):
            continue
        if normalize(left) != normalize(right):
            paths.append(path)
    return paths


def main() -> int:
    files = changed_files()
    if not files:
        print("✓ 没有待审计的金片改动（工作区与 HEAD 一致）。")
        return 0
    failures = []
    for path in files:
        old, new = head_text(path), path.read_text(encoding="utf-8")
        try:
            paths = json_diff(old, new)
        except ValueError:
            if normalize(old.strip()) != normalize(new.strip()):
                paths = ["<非 JSON 文本>"]
            else:
                continue
        if paths:
            failures.append((path.relative_to(ROOT).as_posix(), paths))
    if failures:
        print(f"✗ {len(failures)} 份金片存在非码差异（候选契约漂移）：")
        for name, paths in failures:
            print(f"  ~ {name}: {', '.join(paths[:8])}")
        return 1
    print(f"✓ 审计通过：{len(files)} 份重录金片只有 code / 掩码动态值变化。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
