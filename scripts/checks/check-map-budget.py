#!/usr/bin/env python3
"""Map<String,Object> 模块预算棘轮：每模块上限只许降，不许升。

用法：
    python3 scripts/checks/check-map-budget.py            # 校验
    python3 scripts/checks/check-map-budget.py --write    # 按当前实测下调上限（有超额则拒绝）

判据：`Map<String,Object>` 是弱类型边界；本仓主码合计 1,145 处，已按模块登记预算。
不要求本批改造任何一处，只把“不可见债务”变成“只减不增”。新增一处必须从同模块预算内消化。
"""

import argparse
import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent.parent
BACKEND = ROOT / "backend"
BASELINE = ROOT / "scripts" / "baselines" / "map-usage.baseline.json"
PATTERN = re.compile(r"Map\s*<\s*String\s*,\s*Object\s*>")
MODULES = ("framework", "model-runtime", "retrieval-engine", "agent-engine", "app")


def scan() -> dict[str, int]:
    counts: dict[str, int] = {}
    for module in MODULES:
        root = BACKEND / module / "src" / "main" / "java"
        if not root.is_dir():
            counts[module] = 0
            continue
        total = 0
        for path in root.rglob("*.java"):
            text = path.read_text(encoding="utf-8", errors="replace")
            total += len(PATTERN.findall(text))
        counts[module] = total
    return counts


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--write", action="store_true")
    args = parser.parse_args()

    current = scan()
    baseline = json.loads(BASELINE.read_text(encoding="utf-8"))
    limits: dict[str, int] = baseline["limits"]

    if args.write:
        over = {m: (current[m], limits.get(m, 0)) for m in MODULES if current[m] > limits.get(m, 0)}
        if over:
            for module, (now, limit) in over.items():
                print(f"[MAP-BUDGET] 拒绝收紧：{module} 当前 {now} > 上限 {limit}", file=sys.stderr)
            print("[MAP-BUDGET] 先从对应模块预算内消化新增，再 --write", file=sys.stderr)
            return 1
        baseline["limits"] = {m: current[m] for m in MODULES}
        baseline["total"] = sum(current.values())
        BASELINE.write_text(json.dumps(baseline, ensure_ascii=False, indent=2) + "\n",
                encoding="utf-8")
        print(f"✓ Map 预算已收紧：合计 {baseline['total']}")
        return 0

    problems = []
    for module in MODULES:
        now = current[module]
        limit = limits.get(module)
        if limit is None:
            problems.append(f"{module} 未登记预算（当前 {now}）")
        elif now > limit:
            problems.append(f"{module} 超出预算：当前 {now} > 上限 {limit}")
    for module in limits:
        if module not in MODULES:
            problems.append(f"预算中的模块已不存在：{module}")
    if problems:
        for problem in problems:
            print(f"[MAP-BUDGET] {problem}", file=sys.stderr)
        print("[MAP-BUDGET] 新增 Map 必须从同模块预算内消化（上限不放松）", file=sys.stderr)
        return 1

    detail = " / ".join(f"{m} {current[m]}/{limits[m]}" for m in MODULES)
    print(f"✓ Map 预算：{detail}；合计 {sum(current.values())}/{baseline['total']}")
    tighten = [m for m in MODULES if current[m] < limits[m]]
    if tighten:
        print(f"    注意：可收紧 {len(tighten)} 个模块，跑 --write 更新基线：{tighten}")
    return 0


if __name__ == "__main__":
    sys.exit(main())