#!/usr/bin/env python3
"""异步任务租户守卫：提交到线程池/虚拟线程的任务必须带观察得到的租户作用域。

## 为什么需要

`TenantContext` 是 ThreadLocal，新线程一律没有上下文。租户拦截器对缺上下文的
语句 fail-loud，而异步调用点通常只 `log.warn` 兜住 ⇒ 表现为「功能静默失效」，
线上只能靠翻日志发现。已发生过的真实故障：
临时文档解析（附件永远 uploaded）、按标签删知识、图片描述回写、消息渲染内容回写。

## 判据（硬零）

取每个「任务提交点」的参数区间（括号配对），要求区间内至少有其一：
  - `TenantScope.`（capture 后回放）
  - `TenantSystemScope.`（系统通道）
  - `TenantContext.set(`（显式装配身份）

不看 `TenantContextSnapshot.capture()`：捕获了却没回放，等于没做（另由
`check-tenant-scope.py` 的 T2 判）。

提交点识别：`submit` / `start` / `unstarted` / `startVirtualThread` /
`runAsync` / `supplyAsync` / `schedule*` / `new Thread(`，且参数里出现 `->` 或 `::`；
`.execute(` 只在接收者不像同步模板/JDBC（template/tx/jdbc/sql/statement/conn/redis）时算。

## 例外

`scripts/baselines/async-tenant-scope.exceptions.json`：
  - `paths`：整目录/文件豁免（附理由），用于队列内核、IM 协议线程、模型流泵这类
    结构上不触业务库的代码；
  - `methods`：单方法豁免（file + method + 理由），用于「租户由被调用方装配」
    （如 `processImport` 自己 `TenantContext.set`）这类静态看不出来的情况。

**棘轮**：例外条目必须仍能匹配到提交点，否则判过期——只许减不许留空壳。

红态探针：在任一主码加 `Thread.ofVirtual().start(() -> doWork());`，
本脚本必须非零退出；跑完删除探针。
"""

import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent.parent
MODULES = ["app", "framework", "agent-engine", "retrieval-engine", "model-runtime", "boot"]
ROOTS = [ROOT / "backend" / m / "src" / "main" / "java" for m in MODULES]
EXCEPTIONS = ROOT / "scripts" / "baselines" / "async-tenant-scope.exceptions.json"

SUBMIT_RE = re.compile(
    r"(\.submit\s*\(|\.start\s*\(|\.unstarted\s*\(|Thread\.startVirtualThread\s*\("
    r"|CompletableFuture\.(?:runAsync|supplyAsync)\s*\("
    r"|\.schedule(?:AtFixedRate|WithFixedDelay)?\s*\(|new\s+Thread\s*\()")
EXECUTE_RE = re.compile(r"\.execute\s*\(")
EXECUTOR_RECEIVER_RE = re.compile(r"(worker|pool|executor|dispatcher)\s*$", re.I)
THREAD_RECEIVER_RE = re.compile(r"(thread|runner)\s*$", re.I)
SCOPE_RE = re.compile(r"TenantScope\.|TenantSystemScope\.|TenantScopes\.|TenantContext\.set\(")
METHOD_RE = re.compile(
    r"^\s{4}(?:(?:public|private|protected|static|final|synchronized|abstract)\s+)*"
    r"[\w<>\[\], .?]+\s+(\w+)\s*\([^;]*$")


def source_files():
    files = []
    for root in ROOTS:
        files.extend(sorted(p for p in root.rglob("*.java") if "/target/" not in str(p)))
    return files


def argument_span(text, open_paren):
    depth = 0
    for i in range(open_paren, len(text)):
        char = text[i]
        if char == "(":
            depth += 1
        elif char == ")":
            depth -= 1
            if depth == 0:
                return text[open_paren:i + 1]
    return text[open_paren:open_paren + 2000]


def enclosing_method(lines, line_index):
    for k in range(line_index, -1, -1):
        match = METHOD_RE.match(lines[k])
        if match and match.group(1) not in {"if", "for", "while", "switch", "catch", "return", "new"}:
            return match.group(1)
    return "<init>"


def submission_sites(path, text):
    sites = []
    lines = text.split("\n")
    for regex in (SUBMIT_RE, EXECUTE_RE):
        for match in regex.finditer(text):
            line_no = text.count("\n", 0, match.start()) + 1
            line_start = text.rfind("\n", 0, match.start()) + 1
            prefix = text[line_start:match.start()]
            if regex is EXECUTE_RE and not EXECUTOR_RECEIVER_RE.search(prefix):
                continue
            if match.group(0).lstrip(".").startswith(("start", "unstarted")):
                chain = text[max(0, match.start() - 120):match.start()]
                if "Thread" not in chain and not THREAD_RECEIVER_RE.search(prefix.strip()):
                    continue
            open_paren = text.find("(", match.start())
            if open_paren < 0:
                continue
            span = argument_span(text, open_paren)
            if "->" not in span and "::" not in span:
                continue
            sites.append({
                "file": path,
                "line": line_no,
                "method": enclosing_method(lines, line_no - 1),
                "scoped": bool(SCOPE_RE.search(span)),
                "snippet": re.sub(r"\s+", " ", span)[:100],
            })
    return sites


def rel(path):
    return str(path.relative_to(ROOT))


def load_exceptions():
    if not EXCEPTIONS.exists():
        return {"paths": [], "methods": []}, []
    raw = json.loads(EXCEPTIONS.read_text(encoding="utf-8"))
    problems = []
    for entry in raw.get("paths", []):
        if not entry.get("reason"):
            problems.append(f"例外缺理由：paths {entry.get('prefix')}")
    for entry in raw.get("methods", []):
        if not entry.get("reason"):
            problems.append(f"例外缺理由：methods {entry.get('file')}#{entry.get('method')}")
    return raw, problems


def main() -> int:
    exceptions, problems = load_exceptions()
    path_exemptions = [(e["prefix"], e.get("reason", "")) for e in exceptions.get("paths", [])]
    method_exemptions = {(e["file"], e["method"]): e.get("reason", "")
                         for e in exceptions.get("methods", [])}
    used_paths = set()
    used_methods = set()
    violations = []
    site_count = 0

    for path in source_files():
        text = path.read_text(encoding="utf-8")
        for site in submission_sites(path, text):
            site_count += 1
            if site["scoped"]:
                continue
            file_rel = rel(path)
            matched_path = None
            for prefix, _reason in path_exemptions:
                if file_rel == prefix or file_rel.startswith(prefix.rstrip("/") + "/"):
                    matched_path = prefix
                    break
            if matched_path:
                used_paths.add(matched_path)
                continue
            key = (file_rel, site["method"])
            if key in method_exemptions:
                used_methods.add(key)
                continue
            violations.append(site)

    for prefix, _reason in path_exemptions:
        if prefix not in used_paths:
            problems.append(f"过期例外：paths {prefix}（已无提交点）")
    for key in method_exemptions:
        if key not in used_methods:
            problems.append(f"过期例外：methods {key[0]}#{key[1]}（已无提交点）")

    if violations:
        print(f"✗ 异步任务缺租户作用域：{len(violations)} 处")
        for site in violations:
            print(f"  {rel(site['file'])}:{site['line']}  [{site['method']}]  {site['snippet']}")
        print("\n修复：提交线程上 TenantContextSnapshot.capture()，任务体内 TenantScope.run(...)；")
        print("     确属无库访问的提交点，登记 scripts/baselines/async-tenant-scope.exceptions.json 并写理由。")
    if problems:
        print(f"\n✗ 例外清单问题：{len(problems)} 处")
        for problem in problems:
            print(f"  {problem}")
    if violations or problems:
        return 1

    print(f"✓ 异步任务租户作用域：{site_count} 个提交点全部有作用域或已登记例外")
    return 0


if __name__ == "__main__":
    sys.exit(main())
