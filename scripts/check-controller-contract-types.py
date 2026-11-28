#!/usr/bin/env python3
"""控制器请求/响应类型守卫（HTTP 边界不得停留在 Go handler 风格）。

用法：
    python3 scripts/check-controller-contract-types.py            # 闸门
    python3 scripts/check-controller-contract-types.py --write    # 收紧基线（只删已迁移条目）
    python3 scripts/check-controller-contract-types.py --report   # 按工作包打印剩余量

## 判据

  T1 请求体不得是裸字符串：`@RequestBody` 参数类型为 `String`（任意参数名）。
     例外：签名验证类 webhook 用 `byte[]`，不进本判据。
  T2 响应返回不得是通配/裸类型：`ResponseEntity<?>`、`ResponseEntity<Object>`、
     控制器方法裸返回 `Object`。
  T3 控制器方法内不得手工 `readValue` / `readTree` 解析请求体。
  T4 固定结构 `Map<String, Object>` 只许减（按方法计数）。

## 基线

`scripts/controller-contract-types.baseline.json` 是**端点级**进度表：键为
`<相对路径>::<方法名>/<参数个数>`，值为路由、请求体类型、返回类型、违例种类、
方法内 Map 计数。只记总数会让"删一个旧违例、新增一个新违例"静默通过。

- 当前存在、基线未登记 ⇒ 红（新端点必须 typed）；
- 基线登记、当前已消失 ⇒ 红（迁移完成要 `--write` 收紧，台账不得虚报债务）；
- 已登记方法新增违例种类或 Map 计数上升 ⇒ 红；
- 基线里的控制器文件已不存在 ⇒ 红。

判定前剥注释与字符串字面量（保留换行与长度），避免 javadoc/文案里的
示例代码被当成违例。
"""

import json
import pathlib
import re
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import _source_roots as _sr  # noqa: E402

ROOT = pathlib.Path(__file__).resolve().parent.parent
BASELINE = ROOT / "scripts" / "controller-contract-types.baseline.json"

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
CLASS_MAPPING_RE = re.compile(r"@RequestMapping\s*\(\s*(?:value\s*=\s*)?\"(?P<path>[^\"]*)\"")
KEYWORDS = {"if", "else", "for", "while", "switch", "catch", "try", "return", "new",
            "record", "class", "interface", "enum", "synchronized", "do"}
MAPPING_PATH_RE = re.compile(r"\"(?P<path>[^\"]*)\"")
REQUEST_BODY_RE = re.compile(r"@RequestBody\b")
MAP_RE = re.compile(r"\bMap\s*<\s*String\s*,\s*Object\s*>")
MANUAL_PARSE_RE = re.compile(r"\.(?:readValue|readTree)\s*\(")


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


def _route_in(segment):
    """在"上一方法结束 → 本方法开始"的片段里找最后一个 Mapping 注解。"""
    last = None
    for m in ROUTE_RE.finditer(segment):
        last = m
    if last is None:
        return None
    verb = last.group("verb")
    args = last.group("args") or ""
    pm = MAPPING_PATH_RE.search(args)
    path = pm.group("path") if pm else ""
    if verb == "Request":
        return None
    return verb.upper(), path


def _wp_of(rel):
    if "/auth/" in rel:
        return "WP3"
    if "/wiki/" in rel or "/datasource/" in rel:
        return "WP4"
    if "/initialization/" in rel or "/model/" in rel:
        return "WP5"
    if "/channel/" in rel:
        return "WP6"
    if "/session/" in rel:
        return "WP7"
    return "WP2"


def scan_file(path):
    rel = str(path.relative_to(ROOT))
    raw = path.read_text(encoding="utf-8")
    blanked = _blank(raw)
    route_src = _blank(raw, mask_strings=False)
    class_base = ""
    cm = CLASS_MAPPING_RE.search(route_src)
    if cm:
        class_base = cm.group("path").rstrip("/")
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
        kinds = []
        if req_type == "String":
            kinds.append("rawBody")
        if "ResponseEntity<?>" in ret:
            kinds.append("wildcardReturn")
        if re.fullmatch(r"ResponseEntity<Object>", ret):
            kinds.append("objectReturn")
        if ret == "Object":
            kinds.append("bareObjectReturn")
        if re.fullmatch(r"(?:ResponseEntity<)Map<String,Object>>?", ret):
            kinds.append("fixedMapReturn")
        if MANUAL_PARSE_RE.search(body):
            kinds.append("manualJsonParse")
        # 台账口径含声明（Map 作为返回/参数也是固定结构），与 body 一起计数
        maps = len(MAP_RE.findall(blanked[m.start():body_end]))
        if not kinds and maps == 0:
            prev_end = body_end
            continue
        route = _route_in(route_src[prev_end:m.start()])
        route_text = f"{route[0]} {class_base}{route[1]}" if route else None
        key = f"{rel}::{name}/{arity}"
        if key in entries:
            # 同名同参数个数的重载：用行号区分，避免静默覆盖
            key = f"{rel}::{name}/{arity}@{_line_of(blanked, m.start())}"
        entries[key] = {
            "route": route_text,
            "requestBody": req_type,
            "returnType": ret,
            "kinds": sorted(kinds),
            "maps": maps,
            "wp": _wp_of(rel),
        }
        prev_end = body_end
    return rel, entries


def scan():
    entries = {}
    files = set()
    for _srcset, _module, directory in _sr.java_roots(("main",)):
        for p in sorted(pathlib.Path(directory).rglob("*Controller.java")):
            rel, found = scan_file(p)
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
        wp = e["wp"]
        row = by_wp.setdefault(wp, {"endpoints": 0, "rawBody": 0, "wildcard": 0, "object": 0,
                                    "bare": 0, "map": 0, "manual": 0})
        row["endpoints"] += 1
        kinds = e["kinds"]
        row["rawBody"] += "rawBody" in kinds
        row["wildcard"] += "wildcardReturn" in kinds
        row["object"] += "objectReturn" in kinds
        row["bare"] += "bareObjectReturn" in kinds
        row["manual"] += "manualJsonParse" in kinds
        row["map"] += e["maps"]
    print("端点级剩余量（按工作包）：")
    for wp in sorted(by_wp):
        r = by_wp[wp]
        print(f"  {wp}: 端点 {r['endpoints']} · rawBody {r['rawBody']} · "
              f"ResponseEntity<?> {r['wildcard']} · ResponseEntity<Object> {r['object']} · "
              f"裸 Object {r['bare']} · Map 用法 {r['map']} · 手工解析 {r['manual']}")
    total = {
        "endpoints": sum(r["endpoints"] for r in by_wp.values()),
        "rawBody": sum(r["rawBody"] for r in by_wp.values()),
        "wildcard": sum(r["wildcard"] for r in by_wp.values()),
        "object": sum(r["object"] for r in by_wp.values()),
        "bare": sum(r["bare"] for r in by_wp.values()),
        "map": sum(r["map"] for r in by_wp.values()),
        "manual": sum(r["manual"] for r in by_wp.values()),
    }
    print(f"  合计: 端点 {total['endpoints']} · rawBody {total['rawBody']} · "
          f"ResponseEntity<?> {total['wildcard']} · ResponseEntity<Object> {total['object']} · "
          f"裸 Object {total['bare']} · Map 用法 {total['map']} · 手工解析 {total['manual']}")


def main():
    current, files = scan()
    baseline = load_baseline()
    old = baseline.get("entries", {})
    problems = []

    if "--write" in sys.argv[1:]:
        payload = {
            "note": "端点级台账：键 <文件>::<方法>/<参数个数>；--write 只允许收紧（迁移完成即删条目）。",
            "entries": dict(sorted(current.items())),
        }
        BASELINE.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(f"✓ 基线已写入：{len(current)} 个端点条目 / {len(files)} 个控制器")
        return 0

    if "--report" in sys.argv[1:]:
        report(current)
        return 0

    old_files = {k.split("::", 1)[0] for k in old}
    for f in sorted(old_files - files):
        problems.append(f"基线文件已不存在：{f}（--write 收紧）")

    for key in sorted(set(current) - set(old)):
        e = current[key]
        problems.append(
            f"新增未登记违例 {key}：{', '.join(e['kinds']) or 'Map 用法'} · "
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

    counts = {
        "rawBody": sum("rawBody" in e["kinds"] for e in current.values()),
        "wildcard": sum("wildcardReturn" in e["kinds"] for e in current.values()),
        "object": sum("objectReturn" in e["kinds"] for e in current.values()),
        "bare": sum("bareObjectReturn" in e["kinds"] for e in current.values()),
        "map": sum(e["maps"] for e in current.values()),
        "manual": sum("manualJsonParse" in e["kinds"] for e in current.values()),
    }
    print(f"控制器类型面：{len(current)} 个端点仍有违例 · rawBody {counts['rawBody']} · "
          f"ResponseEntity<?> {counts['wildcard']} · ResponseEntity<Object> {counts['object']} · "
          f"裸 Object {counts['bare']} · Map 用法 {counts['map']} · 手工解析 {counts['manual']}")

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
