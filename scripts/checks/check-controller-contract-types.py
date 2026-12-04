#!/usr/bin/env python3
"""控制器请求/响应类型守卫（HTTP 边界不得停留在 Go handler 风格）。

用法：
    python3 scripts/checks/check-controller-contract-types.py            # 闸门
    python3 scripts/checks/check-controller-contract-types.py --write    # 收紧基线（只删已迁移条目）
    python3 scripts/checks/check-controller-contract-types.py --report   # 按工作包打印剩余量

## 判据

  T1 请求体不得是裸字符串：`@RequestBody` 参数类型为 `String`（rawBody）。
  T1b 请求体不得是 Jackson 树模型：`@RequestBody JsonNode/ObjectNode/ArrayNode`
      （dynamicRequestBody）。
  T2 响应返回不得是通配/裸/动态类型（按完整返回类型串匹配）：
     `ResponseEntity<?>`（wildcardReturn）、`ResponseEntity<Object>`（objectReturn）、
     裸 `Object`（bareObjectReturn）、`JsonNode/ObjectNode/ArrayNode`（treeReturn）、
     `List<Object>`（listObjectReturn）、固定结构 `Map<String,Object>`（fixedMapReturn）。
  T3 控制器方法（含私有 helper）内不得手工 `readValue` / `readTree` 解析请求体
     （manualJsonParse）。
  T4 固定结构 `Map<String, Object>` 只许减（按方法计数）。

## 端点与 helper 分治

  * 有方法级 Mapping 注解（Get/Post/Put/Delete/Patch/RequestMapping(method=…)/
    RequestMapping("路径")）的方法是 **httpEndpoint**，必须有可解析的 method+path；
  * 没有方法级 Mapping 的是 **controllerHelper**，不得伪报成端点（报告分开计数，
    基线同样分开键面，迁移时一并清理）。

## 路由解析

  * 类级 `@RequestMapping`（可路径数组）+ 方法级路径按 Spring 语义拼接；
  * 方法级路径数组 `{"/a","/b"}` 与方法数组 `{GET, HEAD}` 全部展开登记；
  * 无类级映射且方法路径以 `/` 开头即为绝对路径，不再二次拼接（修复旧实现
    class base 重复拼接）。

## 基线

`scripts/baselines/controller-contract-types.baseline.json` 是**方法级**进度表：键为
`<相对路径>::<方法名>/<参数个数>`，值为 endpoint 标志、路由、请求体类型、返回类型、
违例种类、Map 计数。只记总数会让"删一个旧违例、新增一个新违例"静默通过。

- 当前存在、基线未登记 ⇒ 红（新端点必须 typed）；
- 基线登记、当前已消失 ⇒ 红（迁移完成要 `--write` 收紧，台账不得虚报债务）；
- 已登记方法新增违例种类或 Map 计数上升 ⇒ 红；
- 基线里的控制器文件已不存在 ⇒ 红。

`--write` 只允许收紧：删除条目、减少违例种类、减少 Map、更新同方法路由元数据；
出现新增键、新增违例种类、Map 上升或文件改名逃逸时拒绝写入并非零退出。

判定前剥注释与字符串字面量（保留换行与长度），避免 javadoc/文案里的
示例代码被当成违例。
"""

import json
import pathlib
import re
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import _source_roots as _sr  # noqa: E402

ROOT = pathlib.Path(__file__).resolve().parent.parent.parent
BASELINE = ROOT / "scripts" / "baselines" / "controller-contract-types.baseline.json"

METHOD_RE = re.compile(
    r"(?m)^[ \t]*(?:(?:public|protected|private|static|final|synchronized|abstract|default|native)[ \t]+)*"
    r"(?P<ret>[A-Za-z_$][\w$.]*(?:[ \t]*<[^;{}()]*>)?(?:[ \t]*\[\])?)[ \t]+"
    r"(?P<name>[A-Za-z_$]\w*)[ \t]*\((?P<params>[^;{}]*)\)[ \t]*(?:throws[^{;]*)?\{"
)
# 注解参数可跨行、可含一层括号（如 @RequestMapping(produces = {...}) 少见但存在）。
ROUTE_RE = re.compile(
    r"@(?P<verb>Get|Post|Put|Delete|Patch|Request)Mapping\s*(?:\((?P<args>(?:[^()]|\([^()]*\))*)\))?",
    re.S,
)
CLASS_DECL_RE = re.compile(r"(?m)^\s*(?:public\s+)?(?:final\s+|abstract\s+)*class\s+\w+")
KEYWORDS = {"if", "else", "for", "while", "switch", "catch", "try", "return", "new",
            "record", "class", "interface", "enum", "synchronized", "do"}
MAPPING_PATH_RE = re.compile(r"\"(?P<path>[^\"]*)\"")
REQUEST_BODY_RE = re.compile(r"@RequestBody\b")
MAP_RE = re.compile(r"\bMap\s*<\s*String\s*,\s*Object\s*>")
MANUAL_PARSE_RE = re.compile(r"\.(?:readValue|readTree)\s*\(")
TREE_TYPES = {"JsonNode", "ObjectNode", "ArrayNode"}
REQUEST_METHOD_RE = re.compile(r"RequestMethod\.([A-Z]+)")
VERBS = {"Get": "GET", "Post": "POST", "Put": "PUT", "Delete": "DELETE", "Patch": "PATCH"}


def _blank(text, mask_strings=True):
    """把注释与字符串/字符字面量抹成空格（保留换行与长度，行号可回查）。

    `mask_strings=False` 只抹注释：路由路径本身是字符串，抽路由时不能抹。
    """
    out = list(text)
    i = 0
    n = len(text)
    while i < n:
        c = text[i]
        if c == "/" and i + 1 < n and text[i + 1] == "*":
            j = text.find("*/", i + 2)
            j = n if j < 0 else j + 2
            for k in range(i, j):
                if out[k] != "\n":
                    out[k] = " "
            i = j
        elif c == "/" and i + 1 < n and text[i + 1] == "/":
            j = text.find("\n", i)
            j = n if j < 0 else j
            for k in range(i, j):
                out[k] = " "
            i = j
        elif not mask_strings:
            i += 1
        elif c == '"' and text.startswith('"""', i):
            # Java 文本块：整块抹空，避免块内花括号破坏方法体匹配
            j = text.find('"""', i + 3)
            j = n if j < 0 else j + 3
            for k in range(i, j):
                if out[k] != "\n":
                    out[k] = " "
            i = j
        elif c == '"' or c == "'":
            quote = c
            j = i + 1
            while j < n:
                if text[j] == "\\":
                    j += 2
                    continue
                if text[j] == quote:
                    j += 1
                    break
                j += 1
            for k in range(i, j):
                if out[k] != "\n":
                    out[k] = " "
            i = j
        else:
            i += 1
    return "".join(out)


def _split_params(params):
    """按顶层逗号拆参数（注解里的逗号不算）。"""
    out, start, depth = [], 0, 0
    for i, c in enumerate(params):
        if c in "([<":
            depth += 1
        elif c in ")]>":
            depth -= 1
        elif c == "," and depth == 0:
            out.append(params[start:i])
            start = i + 1
    tail = params[start:]
    if tail.strip():
        out.append(tail)
    return out


def _request_body_type(params):
    for p in _split_params(params):
        if not REQUEST_BODY_RE.search(p):
            continue
        head = REQUEST_BODY_RE.sub("", p).strip()
        # 去掉其余注解后，末尾两个 token 是 类型 + 参数名
        head = re.sub(r"@\w+(?:\.\w+)*\s*(?:\([^)]*\))?", " ", head).strip()
        tokens = re.findall(r"[A-Za-z_$][\w$.]*(?:<[^>]*>)?(?:\[\])?", head)
        if len(tokens) >= 2:
            return tokens[-2]
        return head
    return None


def _brace_end(text, open_index):
    depth = 0
    for i in range(open_index, len(text)):
        c = text[i]
        if c == "{":
            depth += 1
        elif c == "}":
            depth -= 1
            if depth == 0:
                return i + 1
    return len(text)


def _line_of(text, index):
    return text.count("\n", 0, index) + 1


def _mapping_paths(args):
    """Mapping 注解参数里的全部路径字符串（单值或数组）。"""
    return MAPPING_PATH_RE.findall(args or "")


def _routes_in(segment, class_bases, decl_pos, seg_offset=0):
    """方法级 Mapping → [(verb, full_path)]；类级注解（decl_pos 之前）不参与。

    segment 是全文 [seg_offset, …) 的切片，注解位置需加回 seg_offset 再与
    类声明绝对位置比较。
    """
    routes = []
    for m in ROUTE_RE.finditer(segment):
        if seg_offset + m.start() < decl_pos:
            continue  # 类级注解
        verb_group = m.group("verb")
        args = m.group("args") or ""
        paths = _mapping_paths(args)
        if verb_group == "Request":
            verbs = sorted(set(REQUEST_METHOD_RE.findall(args)))
            if not verbs:
                verbs = ["REQ"]
        else:
            verbs = [VERBS[verb_group]]
        for p in (paths or [""]):
            for verb in verbs:
                full = p if not class_bases else f"{class_bases[0]}{p}"
                full = re.sub(r"//+", "/", full) or "/"
                routes.append((verb, full))
    return routes


def _wp_of(rel):
    """工作包映射（REST 三组 API 实施方案 WP3~WP8 的域划分）。"""
    pkg = rel.split("com/ragagent/", 1)[-1]
    if pkg.startswith(("auth/", "model/", "storage/", "vectorstore/", "websearch/",
                       "initialization/", "customer/", "audit/", "config/")):
        return "WP3"
    if pkg.startswith("knowledge/") and not pkg.startswith("knowledge/wiki/"):
        return "WP4"
    if pkg.startswith(("knowledge/wiki/", "datasource/")):
        return "WP5"
    if pkg.startswith(("mcp/", "agentmanagement/", "memory/", "favorite/")):
        return "WP6"
    if pkg.startswith("channel/"):
        return "WP7"
    if pkg.startswith("session/"):
        return "WP8"
    return "WP2"


def _kinds_of(ret, req_type, body):
    kinds = []
    if req_type == "String":
        kinds.append("rawBody")
    if req_type in TREE_TYPES:
        kinds.append("dynamicRequestBody")
    if "ResponseEntity<?>" in ret:
        kinds.append("wildcardReturn")
    if "ResponseEntity<Object>" in ret:
        kinds.append("objectReturn")
    if ret == "Object":
        kinds.append("bareObjectReturn")
    if any(t in ret for t in TREE_TYPES):
        kinds.append("treeReturn")
    if "List<Object>" in ret:
        kinds.append("listObjectReturn")
    if re.search(r"(?:ResponseEntity<)?Map<String,Object>>?", ret):
        kinds.append("fixedMapReturn")
    if MANUAL_PARSE_RE.search(body):
        kinds.append("manualJsonParse")
    return sorted(kinds)


def scan_file(path, root=ROOT):
    rel = str(path.relative_to(root))
    raw = path.read_text(encoding="utf-8")
    blanked = _blank(raw)
    route_src = _blank(raw, mask_strings=False)
    decl = CLASS_DECL_RE.search(route_src)
    decl_pos = decl.start() if decl else 0
    class_bases = []
    for cm in ROUTE_RE.finditer(route_src[:decl_pos]):
        if cm.group("verb") == "Request":
            class_bases = _mapping_paths(cm.group("args")) or [""]
            break
    entries = {}
    prev_end = 0
    for m in METHOD_RE.finditer(blanked):
        ret = re.sub(r"\s+", "", m.group("ret"))
        name = m.group("name")
        if name in KEYWORDS or ret in KEYWORDS:
            continue
        params = m.group("params")
        arity = len(_split_params(params))
        body_end = _brace_end(blanked, m.end() - 1)
        body = blanked[m.end() - 1:body_end]
        req_type = _request_body_type(params)
        kinds = _kinds_of(ret, req_type, body)
        maps = len(MAP_RE.findall(blanked[m.start():body_end]))
        routes = _routes_in(route_src[prev_end:m.start()], class_bases, decl_pos,
                            seg_offset=prev_end)
        is_endpoint = bool(routes)
        if not kinds and maps == 0:
            prev_end = body_end
            continue
        if routes:
            route_text = " | ".join(f"{v} {p}" for v, p in routes)
        else:
            route_text = None
        key = f"{rel}::{name}/{arity}"
        if key in entries:
            # 同名同参数个数的重载：用行号区分，避免静默覆盖
            key = f"{rel}::{name}/{arity}@{_line_of(blanked, m.start())}"
        entries[key] = {
            "endpoint": is_endpoint,
            "route": route_text,
            "requestBody": req_type,
            "returnType": ret,
            "kinds": kinds,
            "maps": maps,
            "wp": _wp_of(rel),
        }
        prev_end = body_end
    return rel, entries


def scan(roots=None):
    """扫描控制器；roots 为空时扫仓库全部 main 源根（rel 相对仓库根），
    否则按给定目录扫描（rel 相对该目录，供自测夹具使用）。"""
    entries = {}
    files = set()
    if roots is None:
        dirs = [(ROOT, pathlib.Path(d)) for _s, _m, d in _sr.java_roots(("main",))]
    else:
        dirs = [(pathlib.Path(r), pathlib.Path(r)) for r in roots]
    for base, directory in dirs:
        for p in sorted(directory.rglob("*Controller.java")):
            rel, found = scan_file(p, root=base)
            if found:
                files.add(rel)
                entries.update(found)
    return entries, files


def load_baseline():
    if not BASELINE.exists():
        return {"entries": {}}
    return json.loads(BASELINE.read_text(encoding="utf-8"))


def report(entries):
    by_wp = {}
    for e in entries.values():
        row = by_wp.setdefault(e["wp"], {"endpoints": 0, "helpers": 0, "rawBody": 0,
                                         "dynamicBody": 0, "wildcard": 0, "object": 0,
                                         "bare": 0, "tree": 0, "listObj": 0,
                                         "map": 0, "manual": 0})
        if e.get("endpoint"):
            row["endpoints"] += 1
        else:
            row["helpers"] += 1
        kinds = e["kinds"]
        row["rawBody"] += "rawBody" in kinds
        row["dynamicBody"] += "dynamicRequestBody" in kinds
        row["wildcard"] += "wildcardReturn" in kinds
        row["object"] += "objectReturn" in kinds
        row["bare"] += "bareObjectReturn" in kinds
        row["tree"] += "treeReturn" in kinds
        row["listObj"] += "listObjectReturn" in kinds
        row["manual"] += "manualJsonParse" in kinds
        row["map"] += e["maps"]
    print("方法级剩余量（按工作包；HTTP 端点与私有 helper 分列）：")
    for wp in sorted(by_wp):
        r = by_wp[wp]
        print(f"  {wp}: 端点 {r['endpoints']} · helper {r['helpers']} · rawBody {r['rawBody']} · "
              f"动态请求体 {r['dynamicBody']} · ResponseEntity<?> {r['wildcard']} · "
              f"ResponseEntity<Object> {r['object']} · 裸 Object {r['bare']} · "
              f"树模型返回 {r['tree']} · List<Object> {r['listObj']} · "
              f"Map 用法 {r['map']} · 手工解析 {r['manual']}")
    total = {k: sum(r[k] for r in by_wp.values())
             for k in next(iter(by_wp.values()))} if by_wp else {}
    print(f"  合计: 端点 {total.get('endpoints', 0)} · helper {total.get('helpers', 0)} · "
          f"rawBody {total.get('rawBody', 0)} · 动态请求体 {total.get('dynamicBody', 0)} · "
          f"ResponseEntity<?> {total.get('wildcard', 0)} · ResponseEntity<Object> {total.get('object', 0)} · "
          f"裸 Object {total.get('bare', 0)} · 树模型返回 {total.get('tree', 0)} · "
          f"List<Object> {total.get('listObj', 0)} · Map 用法 {total.get('map', 0)} · "
          f"手工解析 {total.get('manual', 0)}")


def _write_allowed(old, current, old_files, files):
    """收紧校验：只许删条目/减种类/减 Map/更新路由元数据。返回 (ok, 理由列表)。"""
    reasons = []
    for key in sorted(set(current) - set(old)):
        e = current[key]
        reasons.append(
            f"拒绝写入：新增条目 {key}（{', '.join(e['kinds']) or 'Map 用法'}）；"
            "新违例必须改代码消除，不得入台账")
    for key in sorted(set(current) & set(old)):
        now, before = current[key], old[key]
        added = sorted(set(now["kinds"]) - set(before["kinds"]))
        if added:
            reasons.append(f"拒绝写入：{key} 新增违例种类 {', '.join(added)}")
        if now["maps"] > before["maps"]:
            reasons.append(f"拒绝写入：{key} 固定 Map 用法上升 {before['maps']} → {now['maps']}")
    for f in sorted(files - old_files):
        reasons.append(f"拒绝写入：新控制器文件 {f} 携带违例逃逸")
    return not reasons, reasons


def main():
    current, files = scan()
    baseline = load_baseline()
    old = baseline.get("entries", {})
    old_files = {k.split("::", 1)[0] for k in old}

    if "--write" in sys.argv[1:]:
        ok, reasons = _write_allowed(old, current, old_files, files)
        if not ok:
            for r in reasons:
                print("✗ " + r)
            return 1
        payload = {
            "note": "v2 方法级台账：键 <文件>::<方法>/<参数个数>；endpoint 区分 HTTP 端点与 "
                    "controllerHelper；--write 只允许收紧（删条目/减种类/减 Map/更新路由元数据）。",
            "entries": dict(sorted(current.items())),
        }
        BASELINE.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n",
                            encoding="utf-8")
        print(f"✓ 基线已写入：{len(current)} 个条目 / {len(files)} 个控制器")
        return 0

    if "--report" in sys.argv[1:]:
        report(current)
        return 0

    problems = []
    for f in sorted(old_files - files):
        problems.append(f"基线文件已不存在：{f}（--write 收紧）")
    for key in sorted(set(current) - set(old)):
        e = current[key]
        kind = "HTTP 端点" if e.get("endpoint") else "controllerHelper"
        problems.append(
            f"新增未登记违例（{kind}） {key}：{', '.join(e['kinds']) or 'Map 用法'} · "
            f"{e['route'] or '无路由'} · 返回 {e['returnType']}")
    for key in sorted(set(old) - set(current)):
        problems.append(f"基线条目已消失 {key}：迁移完成请 --write 收紧台账")
    for key in sorted(set(current) & set(old)):
        now, before = current[key], old[key]
        added = sorted(set(now["kinds"]) - set(before["kinds"]))
        if added:
            problems.append(f"{key} 新增违例种类：{', '.join(added)}")
        if now["maps"] > before["maps"]:
            problems.append(f"{key} 固定 Map 用法上升：{before['maps']} → {now['maps']}")

    endpoints = sum(1 for e in current.values() if e.get("endpoint"))
    helpers = len(current) - endpoints
    counts = {
        "rawBody": sum("rawBody" in e["kinds"] for e in current.values()),
        "dynamicRequestBody": sum("dynamicRequestBody" in e["kinds"] for e in current.values()),
        "wildcardReturn": sum("wildcardReturn" in e["kinds"] for e in current.values()),
        "objectReturn": sum("objectReturn" in e["kinds"] for e in current.values()),
        "bareObjectReturn": sum("bareObjectReturn" in e["kinds"] for e in current.values()),
        "treeReturn": sum("treeReturn" in e["kinds"] for e in current.values()),
        "listObjectReturn": sum("listObjectReturn" in e["kinds"] for e in current.values()),
        "fixedMapReturn": sum("fixedMapReturn" in e["kinds"] for e in current.values()),
        "manualJsonParse": sum("manualJsonParse" in e["kinds"] for e in current.values()),
        "maps": sum(e["maps"] for e in current.values()),
    }
    print(f"控制器类型面：HTTP 端点 {endpoints} · helper {helpers} · rawBody {counts['rawBody']} · "
          f"动态请求体 {counts['dynamicRequestBody']} · ResponseEntity<?> {counts['wildcardReturn']} · "
          f"ResponseEntity<Object> {counts['objectReturn']} · 裸 Object {counts['bareObjectReturn']} · "
          f"树模型返回 {counts['treeReturn']} · List<Object> {counts['listObjectReturn']} · "
          f"固定 Map 返回 {counts['fixedMapReturn']} · Map 用法 {counts['maps']} · "
          f"手工解析 {counts['manualJsonParse']}")

    if problems:
        print("\n✗ 守卫失败：")
        for p in problems:
            print("   " + p)
        print("   新端点必须 typed；迁移完成用 --write 收紧，不得用新违例抵消减少量。")
        return 1
    print("✓ 控制器类型面：无新增违例，台账与源码一致")
    return 0


if __name__ == "__main__":
    sys.exit(main())
