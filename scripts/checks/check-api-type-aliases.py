#!/usr/bin/env python3
"""前端 API 层类型收敛守卫。

口径（WP9-B / WP10）：
  · `frontend/apps/console/src/api` 与 `frontend/packages/chat-kit/src/api` 里的
    **请求/响应形状**必须引用 `@ragagent/api-client` 生成类型；
  · 仅允许两类手写形状：① 后端 OpenAPI 没有 schema 的**动态协议叶子/客户端视图**
    （KV 配置、动态 JSON、查询参数模型、空 schema 视图）；② `legacy` 兼容外壳定义；
  · 每一条都必须登记在 `scripts/baselines/api-type-aliases.baseline.json` 并写理由；
    新增未登记 = 红，基线条目消失（已收敛/删除）= 提示收紧。
"""

import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent.parent
BASELINE = ROOT / "scripts/baselines/api-type-aliases.baseline.json"
SCAN_DIRS = [
    "frontend/apps/console/src/api",
    "frontend/packages/chat-kit/src/api",
]
DECL = re.compile(r"^export\s+(interface|type)\s+(\w+)\s*(=|\\{)", re.M)
LITERAL = re.compile(r"^export\s+(?:interface|type)\s+(\w+)\s*(?:=\s*\{|\{)", re.M)


def literal_types():
    found = {}
    for base in SCAN_DIRS:
        root = ROOT / base
        for p in root.rglob("*.ts"):
            text = p.read_text(encoding="utf-8")
            for m in LITERAL.finditer(text):
                found[f"{p.relative_to(ROOT)}::{m.group(1)}"] = str(p.relative_to(ROOT))
    return found


def generated_aliases():
    count = 0
    for base in SCAN_DIRS:
        for p in (ROOT / base).rglob("*.ts"):
            text = p.read_text(encoding="utf-8")
            count += len(re.findall(
                r"^export\s+type\s+\w+\s*=.*(?:components\[|Legacy(?:Success|Flat|Ack))",
                text, re.M))
    return count


def main():
    current = literal_types()
    baseline = {}
    if BASELINE.exists():
        baseline = json.loads(BASELINE.read_text(encoding="utf-8")).get("allow", {})

    problems = []
    for key, file in sorted(current.items()):
        if key not in baseline:
            problems.append(f"未登记手写 API 类型：{key}")
    stale = sorted(set(baseline) - set(current))
    for key in stale:
        problems.append(f"基线条目已收敛/消失（请收紧）：{key}")

    if problems:
        for p in problems:
            print(f"✗ {p}")
        print("   生成类型派生：引用 components 的别名；动态叶子必须写理由进 baseline。")
        return 1
    print(f"✓ API 类型收敛：生成类型派生 {generated_aliases()} 个；"
          f"登记的动态/客户端类型 {len(current)} 个")
    return 0


if __name__ == "__main__":
    sys.exit(main())
