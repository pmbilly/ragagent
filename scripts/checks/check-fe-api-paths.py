#!/usr/bin/env python3
"""前端 API 路径对账守卫：每个 /api/... 字面量必须命中已提交 OpenAPI 快照的形状。

## 为什么需要它（2026-11-30 实测教训）

路由前缀迁移 / 资源改名期间，前端有 11 处路径被**批量替换改错形状**
（如分块列表 ``/knowledge-items/{id}`` 少了 ``/chunks``、``manual/{id}`` 前后颠倒、
``copy`` 的 sourceId 没进路径）。这些错误类型检查抓不到——只有真点开页面才暴露。
本守卫把「前端字面量 vs 后端契约」变成静态对账，批量替换后立即失败。

## 口径

  · 扫描 ``frontend/apps`` 与 ``frontend/packages`` 下 .ts/.tsx/.vue/.mjs；
  · 先剥注释与模板标记，再只取字符串字面量（'…'、"…"、`…`）中的 ``/api/`` 片段；
  · ``${expr}``：前面是 ``/`` 视为**路径变量段**（归一为 ``*``），否则视为**拼接后缀**（截断）；
  · gin 风格 ``:id`` 同样归一为 ``*``；查询串截断；``//`` 折叠；
  · 与 ``backend/app/src/test/resources/contracts/openapi-snapshot.json`` 的路径形状比对
    （模板变量段一律 ``*``，字面段必须一致）；
  · 真正「没有后端对应」的路径必须登记在 ``scripts/baselines/fe-api-paths.baseline.json``
    （每项写明理由；已下线能力 / 外部服务地址 / 计划删除端点的前端死函数）；
  · 基线条目不再命中（路径已修好）时失败，强制收紧——只许减不许增。
"""

import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent.parent
SNAPSHOT = ROOT / "backend/app/src/test/resources/contracts/openapi-snapshot.json"
BASELINE = ROOT / "scripts/baselines/fe-api-paths.baseline.json"
SCAN_DIRS = ["frontend/apps", "frontend/packages"]
SKIP_DIRS = {"node_modules", "dist", "dist-widget", "api-client", "target"}
SKIP_SUFFIX = (".test.ts", ".test.tsx", ".test.mjs", ".spec.ts", ".d.ts")

API_RE = re.compile(r"/api/(?:admin/v1|open/v1|v1)/[^\s'\"`<>,;)]*")
STRING_RE = re.compile(r"'(?:\\.|[^'\\\n])*'|\"(?:\\.|[^\"\\\n])*\"|`(?:\\.|[^`\\])*`", re.S)
VAR_RE = re.compile(r"\$\{[^}]*\}|\{[^}/]*\}|:[A-Za-z_$][\w$]*")


def strip_comments(text: str) -> str:
    """剥 JS/TS/Vue 注释（保留换行；字符串内容由 STRING_RE 另行提取，不受影响）。"""
    out = list(text)
    i, n = 0, len(text)
    while i < n:
        if text.startswith("/*", i):
            j = text.find("*/", i + 2)
            j = n if j < 0 else j + 2
            for k in range(i, j):
                if out[k] != "\n":
                    out[k] = " "
            i = j
        elif text.startswith("//", i):
            j = text.find("\n", i)
            j = n if j < 0 else j
            for k in range(i, j):
                out[k] = " "
            i = j
        elif text.startswith("<!--", i):
            j = text.find("-->", i + 4)
            j = n if j < 0 else j + 3
            for k in range(i, j):
                if out[k] != "\n":
                    out[k] = " "
            i = j
        else:
            i += 1
    return "".join(out)


def normalize(raw: str) -> str | None:
    """字面量 → 形状串；纯拼接片段（无实义路径）返回 None。"""
    path = raw.split("?")[0]
    # ${expr}：前面是 / → 变量段；否则视为拼接后缀，截断
    out = []
    i = 0
    while i < len(path):
        if path.startswith("${", i):
            j = path.find("}", i)
            j = len(path) - 1 if j < 0 else j
            if out and out[-1] != "/":
                break  # 拼接后缀：customers${query}
            out.append("*")
            i = j + 1
            continue
        out.append(path[i])
        i += 1
    path = "".join(out)
    path = VAR_RE.sub("*", path)
    path = re.sub(r"/+", "/", path).rstrip("/")
    if path.endswith("/*"):  # 尾通配片段（如 /skills/catalog*）不参与
        return None
    return path or None


def snapshot_templates() -> list[list[str | None]]:
    """快照路径 → 段序列；模板变量段为 None（可匹配任意单段）。"""
    data = json.loads(SNAPSHOT.read_text(encoding="utf-8"))
    out = []
    for p in data.get("paths", {}):
        segs = [None if seg.startswith("{") else seg for seg in p.split("/") if seg]
        out.append(segs)
    return out


def matches(shape: str, templates: list[list[str | None]]) -> bool:
    """字面量形状与任一模板**段数一致**且逐段兼容（literal==literal 或任一侧为变量）。"""
    segs = [seg for seg in shape.split("/") if seg]
    for tpl in templates:
        if len(tpl) != len(segs):
            continue
        ok = True
        for lit, t in zip(segs, tpl):
            if t is not None and lit != "*" and lit != t:
                ok = False
                break
        if ok:
            return True
    return False


def scan_files():
    for base in SCAN_DIRS:
        root = ROOT / base
        if not root.exists():
            continue
        for p in root.rglob("*"):
            if p.is_dir() or any(part in SKIP_DIRS for part in p.parts):
                continue
            if p.suffix not in (".ts", ".tsx", ".vue", ".mjs", ".js"):
                continue
            if p.name.endswith(SKIP_SUFFIX):
                continue
            yield p


def collect() -> dict[str, list[str]]:
    """返回 {文件相对路径: [形状...]}（去重、排序）。"""
    found: dict[str, set[str]] = {}
    for p in scan_files():
        text = strip_comments(p.read_text(encoding="utf-8"))
        shapes = set()
        for sm in STRING_RE.finditer(text):
            body = sm.group(0)[1:-1]
            for am in API_RE.finditer(body):
                shape = normalize(am.group(0))
                if shape:
                    shapes.add(shape)
        if shapes:
            found[str(p.relative_to(ROOT))] = shapes
    return {k: sorted(v) for k, v in sorted(found.items())}


def main() -> int:
    have_baseline = "--write" in sys.argv[1:]
    templates = snapshot_templates()
    found = collect()
    baseline = {}
    if BASELINE.exists():
        baseline = json.loads(BASELINE.read_text(encoding="utf-8")).get("allow", {})

    problems, used = [], set()
    for file, items in found.items():
        for shape in items:
            if matches(shape, templates):
                continue
            key = f"{file}::{shape}"
            if key in baseline:
                used.add(key)
                continue
            problems.append(f"{file}: {shape}")

    stale = sorted(set(baseline) - used)
    if stale:
        problems.append("基线条目已不再不匹配（路径已修好，请收紧）：" + ", ".join(stale[:5]))

    total = sum(len(v) for v in found.values())
    if have_baseline:
        allowed = {f"{file}::{shape}" for file, items in found.items()
                   for shape in items if not matches(shape, templates)}
        payload = {
            "note": "前端 /api 字面量与 OpenAPI 快照形状不匹配的**白名单**：只允许"
                    "已下线能力的前端死函数、外部服务地址。新增条目必须逐项写理由。",
            "allow": {k: baseline.get(k, "TODO: 说明理由") for k in sorted(allowed)},
        }
        BASELINE.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n",
                            encoding="utf-8")
        print(f"✓ 白名单已写入：{len(allowed)} 条")
        return 0

    if problems:
        for p in problems:
            print(f"✗ {p}")
        print(f"✗ 前端 API 路径对账失败：{len(problems)} 处（字面量 {total} 条 / {len(found)} 文件）")
        print("   修路径，或把「无后端对应」的登记进 scripts/baselines/fe-api-paths.baseline.json 并写理由。")
        return 1
    print(f"✓ 前端 API 路径对账通过：{total} 条字面量 / {len(found)} 文件全部命中契约形状")
    return 0


if __name__ == "__main__":
    sys.exit(main())