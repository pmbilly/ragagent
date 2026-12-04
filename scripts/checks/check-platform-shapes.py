#!/usr/bin/env python3
"""C8：platform 只剩技术适配（判定标准二）。

四条判据（命中即必须在 `scripts/baselines/platform-shapes.baseline.json` 的 allowed 里，
逐条附理由；新增 ⇒ ✗；基线条目不再命中 ⇒ 提示可清理，不失败）：

  1. **业务词包**：`framework/knowledge`、`framework/settings` 下的文件——包名本身是域词汇；
  2. **业务词文件**：文件名含 Knowledge/Chunk/Faq/Doc/Session/Agent/Retrieval/Memory/Wiki/VectorStore；
  3. **红旗命名**：文件名以 View/Port/Request/Response/Payload/Facts/Gateway 结尾；
  4. `ContractJsonMixins*` 是契约注解注册表，按设计 import 业务形状，豁免。

处置建议：搬 contract（跨域形状）/ 归域（业务规则）/ 中性化（端口）/ 改名（纯技术件）；
若确属技术适配（HTTP 壳 · 事件/流基建存储形态 · 映射载体），登记基线并写明理由。
"""

import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent
SRC = ROOT / "backend/framework/src/main/java"
BASELINE = ROOT / "scripts/baselines/platform-shapes.baseline.json"
SUFFIXES = ("View", "Port", "Request", "Response", "Payload", "Facts", "Gateway")
#: 共享词汇包：framework 承接 contract 之后，这里是「跨域共享的形状」而非技术适配，
#: 判据 1~3 全部不适用（形状后缀、业务词是它的正常命名）。
#: 契约面目录（原 shared，2026-11-21 起通用面提到顶层；这些目录里的业务词是正常命名）。
CONTRACT_SEGMENTS = ("vocabulary", "error", "event", "json", "text", "pagination")
SHARED_SEGMENT = "shared"
BUSINESS_PACKAGES = {"knowledge", "settings"}
BUSINESS_WORDS = (
    "Knowledge",
    "Chunk",
    "Faq",
    "Doc",
    "Session",
    "Agent",
    "Retrieval",
    "Memory",
    "Wiki",
    "VectorStore",
)


def hit_reason(path: Path):
    rel_parts = path.relative_to(SRC).parts
    # 共享词汇层：framework 承接 contract 之后的形状集合（Facts/View/Port 是它的正常命名），
    # C8 判据 1~3 全部不适用；此处只要求它不写实现（由 R-1 与 C1/C3 分别把关）。
    # 契约面：shared 暂存区 + framework 下的通用面子包（Facts/View/Port 是正常命名）。
    if rel_parts[:4] == ("com", "ragagent", "framework", "vocabulary"):
        return None
    if len(rel_parts) > 3 and rel_parts[2] == "framework" and rel_parts[3] in CONTRACT_SEGMENTS:
        return None
    if len(rel_parts) >= 4 and rel_parts[3] in BUSINESS_PACKAGES:
        return f"业务词包 {rel_parts[3]}"
    stem = path.stem
    if stem.startswith("ContractJsonMixins"):
        return None
    if stem.endswith(SUFFIXES):
        return "红旗命名"
    for word in BUSINESS_WORDS:
        if word in stem:
            return f"业务词 {word}"
    return None


def main() -> int:
    hits = {}
    for p in sorted(SRC.rglob("*.java")):
        if p.name == "package-info.java":
            continue
        reason = hit_reason(p)
        if reason:
            hits[str(p.relative_to(SRC))] = reason

    data = json.loads(BASELINE.read_text(encoding="utf-8")) if BASELINE.exists() else {"allowed": {}}
    allowed = data.get("allowed", {})
    if isinstance(allowed, list):
        allowed = {k: "" for k in allowed}

    new = sorted(k for k in hits if k not in allowed)
    stale = sorted(set(allowed) - set(hits))

    print("▶ platform 业务形状（C8：业务词包 / 业务词文件 / 红旗命名）")
    if new:
        print("✗ 守卫失败：platform 出现未登记业务形状：")
        for rel in new:
            print(f"    {rel}（{hits[rel]}）")
        print("    处置：搬 contract / 归域 / 中性化 / 改名；确属技术适配请登记基线并写明理由。")
        return 1
    print(f"✓ 守卫通过：命中 {len(hits)}，全部有登记（基线 {len(allowed)} 条）")
    if stale:
        print(f"    注意：基线条目已不再命中，可清理收紧：{stale}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
