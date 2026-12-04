#!/usr/bin/env python3
"""一次性分诊工具：聚合 Map<String,Object> 的使用面并预打五类标。

用法：
  python3 scripts/tools/map-triage-report.py [--tsv OUT]

预打标口径（先聚类、后人工复核；本工具不改代码）：
  A 外部协议载荷：event/stream/sse/tracing/provider/client/adapter/channel/connector 路径，
    或文件内出现 payload/SSE 字样；
  B 动态配置：config/settings/tenant 路径或 config/settings 标识；
  C SQL 返回 Map：文件内出现 queryForMap/queryForList（当前仓内为 0）；
  D Jackson 反序列化边界：文件内出现 ObjectMapper/readValue/convertValue；
  E 内部拼装：其余。
一条 Map 只落一类，优先序 C > D > A > B > E。计数按文本出现次数（含签名/注释中的类型提及）。
"""

import argparse
import pathlib
import re
import sys
from collections import Counter

ROOT = pathlib.Path(__file__).resolve().parent.parent.parent
MODULES = ("framework", "model-runtime", "retrieval-engine", "agent-engine", "app")
PATTERN = re.compile(r"Map\s*<\s*String\s*,\s*Object\s*>")


def category(path: pathlib.Path, text: str) -> str:
    rel = str(path)
    if "queryForMap" in text or "queryForList" in text:
        return "C-SQL"
    if "ObjectMapper" in text or "readValue(" in text or "convertValue(" in text:
        return "D-Jackson"
    if any(k in rel for k in ("event", "stream", "sse", "tracing", "provider",
                              "client", "adapter", "channel", "datasource/connector")) \
            or "payload" in text or "SSE" in text:
        return "A-协议载荷"
    if any(k in rel for k in ("config", "settings", "tenant")) \
            or "settings" in text or "Settings" in text or "config" in text or "Config" in text:
        return "B-动态配置"
    return "E-内部拼装"


def scan():
    rows = []
    for module in MODULES:
        root = ROOT / "backend" / module / "src" / "main" / "java"
        if not root.is_dir():
            continue
        for path in root.rglob("*.java"):
            text = path.read_text(encoding="utf-8", errors="replace")
            count = len(PATTERN.findall(text))
            if count:
                rows.append({
                    "module": module,
                    "file": path.relative_to(ROOT / "backend").as_posix(),
                    "count": count,
                    "category": category(path, text),
                })
    return rows


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--tsv", help="可选：把逐文件明细写到该路径")
    args = parser.parse_args()

    rows = scan()
    matrix = Counter()
    for row in rows:
        matrix[(row["module"], row["category"])] += row["count"]

    categories = ("A-协议载荷", "B-动态配置", "C-SQL", "D-Jackson", "E-内部拼装")
    print("module\t" + "\t".join(categories) + "\ttotal")
    for module in MODULES:
        values = [matrix[(module, c)] for c in categories]
        print(module + "\t" + "\t".join(str(v) for v in values) + f"\t{sum(values)}")
    print("total\t" + "\t".join(str(sum(matrix[(m, c)] for m in MODULES)) for c in categories)
          + f"\t{sum(matrix.values())}")

    print("\ntop files:")
    for row in sorted(rows, key=lambda r: (-r["count"], r["file"]))[:20]:
        print(f"{row['count']}\t{row['category']}\t{row['file']}")

    if args.tsv:
        out = pathlib.Path(args.tsv)
        out.parent.mkdir(parents=True, exist_ok=True)
        lines = ["module\tfile\tcount\tcategory"]
        lines += [f"{r['module']}\t{r['file']}\t{r['count']}\t{r['category']}"
                  for r in sorted(rows, key=lambda r: (r["module"], r["file"]))]
        out.write_text("\n".join(lines) + "\n", encoding="utf-8")
        print(f"\nTSV: {out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())