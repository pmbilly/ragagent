#!/usr/bin/env python3
"""B0 基线清单生成器：扫描 BizException 创建点并按形态分类。

产出 docs/internal/plans/error-i18n-baseline/inventory.tsv（制表符分隔，一行一个创建点），
并对账总数。口径与实施方案 §3.2 一致：
  - 扫描 backend/*/src/main/java（排除 BizException.java 自身、test、testFixtures）；
  - 识别 new BizException(...) 与 BizException.<factory>(...)；
  - 形态分类 literal / concat / expression / constant / wrapper。

用法：python3 scripts/tools/error-i18n-inventory.py [--check] [--allowlist [FILE]]
  --check  不写文件，只对账已存在清单与当前扫描是否一致（守卫可用）。
  --allowlist [FILE]  expression 形态白名单（缺省 expression-allowlist.tsv）：
            每条按 file+snippet 精确登记实例数；白名单外 expression 或同形新增实例即失败。
"""
import argparse
import re
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent
BACKEND = ROOT / "backend"
OUT = ROOT / "docs/internal/plans/error-i18n-baseline/inventory.tsv"
ALLOWLIST = ROOT / "docs/internal/plans/error-i18n-baseline/expression-allowlist.tsv"

CALL_RE = re.compile(
    r"new\s+BizException\s*\(|BizException\s*\.\s*"
    r"(badRequest|unauthorized|forbidden|notFound|conflict|internal|serviceUnavailable|tooManyRequests|of)\s*\("
)

# 模块 → 计划 §4.1 域名（对账口径）
MODULE_DOMAIN = {
    "framework": "framework",
    "model-runtime": "model-runtime",
    "retrieval-engine": "retrieval-engine",
}


def balanced_call(text: str, open_idx: int) -> tuple[int, int]:
    """返回 (调用起始偏移, 闭合括号偏移)。未闭合返回 (-1, -1)。"""
    depth = 0
    i = open_idx
    in_str = None
    while i < len(text):
        c = text[i]
        if in_str:
            if c == "\\":
                i += 2
                continue
            if c == in_str:
                in_str = None
            i += 1
            continue
        if c in ('"', "'"):
            in_str = c
        elif c == "(":
            depth += 1
        elif c == ")":
            depth -= 1
            if depth == 0:
                return open_idx, i
        i += 1
    return -1, -1


def line_of(text: str, off: int) -> int:
    return text.count("\n", 0, off) + 1


def classify(arg: str) -> str:
    """按第一个实参表达式形态分类。arg 为调用括号内实参串。"""
    a = arg.strip()
    # of：新 API（业务码已迁移的标记形态；首实参是域码枚举引用，如 AuthCode.LOGIN_...）
    if "Code." in a.split(",")[0] and re.search(r"[A-Z]{2,}", a.split(",")[0]):
        return "of"
    m = re.match(r"(?:new\s+)?AppError\s*\.\s*\w+\s*\(|new\s+AppError\s*\(", a)
    if m:
        open_idx = m.end() - 1
        _, close = balanced_call(a, open_idx)
        if close > 0:
            return classify(a[open_idx + 1: close])
    # 拼接：含 + 且涉及字符串字面量或字符串变量（先于常量判断，拼接常量归 concat）
    if "+" in a:
        return "concat"
    # 常量：全大写下划线标识符（可能带 . 段，最后一段全大写）
    tail = a.replace(")", "").strip()
    last = re.split(r"[.\s(]", tail)[-1] if tail else ""
    if last and re.fullmatch(r"[A-Z][A-Z0-9_]*", last):
        return "constant"
    # 字面量：整串就是一个字符串字面量（含 text block）
    if re.fullmatch(r'"(?:[^"\\]|\\.)*"', a, re.S) or re.fullmatch(r'"""(?:.|\n)*"""', a):
        return "literal"
    return "expression"


def scan_files():
    files = []
    for mod_dir in sorted(BACKEND.iterdir()):
        if not (mod_dir / "src/main/java").is_dir():
            continue
        for f in (mod_dir / "src/main/java").rglob("*.java"):
            p = f.as_posix()
            if "/test/" in p or "/testFixtures/" in p:
                continue
            if f.name == "BizException.java":
                continue
            files.append((mod_dir.name, f))
    return files


def domain_of(module: str, path: Path) -> str:
    if module in MODULE_DOMAIN:
        return MODULE_DOMAIN[module]
    # app 模块：src/main/java/com/ragagent/<domain>/...
    parts = path.parts
    try:
        j = len(parts) - 1 - parts[::-1].index("java")
        if parts[j + 1] == "com" and parts[j + 2] == "ragagent":
            return parts[j + 3]
    except (ValueError, IndexError):
        pass
    return module


def load_allowlist(path: Path) -> dict[tuple[str, str], int]:
    entries: dict[tuple[str, str], int] = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        parts = line.split("\t")
        if len(parts) < 3:
            raise SystemExit(f"白名单行缺列（file\\tsnippet\\thits）：{line[:120]}")
        key = (parts[0], " ".join(parts[1].split()))
        hits = int(parts[2])
        if key in entries:
            raise SystemExit(f"白名单重复键：{key[0]} :: {key[1]}")
        entries[key] = hits
    return entries


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true")
    ap.add_argument("--allowlist", nargs="?", const=str(ALLOWLIST), default=None,
                    help="expression 白名单（缺省 docs/.../expression-allowlist.tsv）")
    args = ap.parse_args()

    allow = {}
    if args.allowlist:
        allow_path = Path(args.allowlist)
        if not allow_path.is_absolute():
            allow_path = ROOT / allow_path
        allow = load_allowlist(allow_path)

    rows = []
    for module, f in scan_files():
        text = f.read_text(encoding="utf-8", errors="replace")
        for m in CALL_RE.finditer(text):
            open_idx = m.end() - 1
            _, close = balanced_call(text, open_idx)
            if close < 0:
                continue
            arg = text[open_idx + 1: close]
            form = classify(arg)
            rows.append({
                "module": module,
                "domain": domain_of(module, f),
                "file": f.relative_to(ROOT).as_posix(),
                "line": line_of(text, m.start()),
                "form": form,
                "snippet": " ".join(arg.split())[:300],
            })

    rows.sort(key=lambda r: (r["module"], r["domain"], r["file"], r["line"]))
    total = len(rows)
    allowlisted = 0
    problems: list[str] = []
    if allow:
        actual = Counter((r["file"], " ".join(r["snippet"].split()))
                         for r in rows if r["form"] == "expression")
        seen: Counter = Counter()
        for r in rows:
            if r["form"] != "expression":
                continue
            key = (r["file"], " ".join(r["snippet"].split()))
            if key in allow and seen[key] < allow[key]:
                seen[key] += 1
                allowlisted += 1
            else:
                problems.append(f"未登记 expression：{r['file']}:{r['line']} :: {r['snippet']}")
        for key, hits in allow.items():
            got = actual.get(key, 0)
            if got == 0:
                problems.append(f"白名单条目失效（代码中已无此形态）：{key[0]} :: {key[1]}")
            elif got < hits:
                problems.append(f"白名单条目实例减少（{got}<{hits}）：{key[0]} :: {key[1]}")

    forms = Counter(r["form"] for r in rows)
    if allow:
        forms["expression"] = sum(1 for r in rows if r["form"] == "expression") - allowlisted
    domains = Counter(r["domain"] for r in rows)

    print(f"TOTAL={total}")
    print("FORMS=" + " ".join(f"{k}:{v}" for k, v in sorted(forms.items())))
    if allow:
        print(f"ALLOWLISTED={allowlisted}")
    print("DOMAINS=" + " ".join(f"{k}:{v}" for k, v in sorted(domains.items())))
    for problem in problems:
        print(f"[ALLOWLIST] {problem}", file=sys.stderr)

    tsv = "# module\tdomain\tfile\tline\tform\tsnippet\n" + "".join(
        f"{r['module']}\t{r['domain']}\t{r['file']}\t{r['line']}\t{r['form']}\t{r['snippet']}\n"
        for r in rows)

    if args.check:
        if not OUT.exists():
            print(f"✗ 清单不存在：{OUT.relative_to(ROOT)}")
            return 1
        expected = "# module\tdomain\tfile\tline\tform\tsnippet\n"
        old = OUT.read_text(encoding="utf-8")
        if old != tsv:
            old_rows = len([l for l in old.splitlines() if l and not l.startswith("#")])
            print(f"✗ 清单漂移：基线 {old_rows} 行 ≠ 当前 {total} 行（或内容有变）。"
                  "若有前置提交改变基线，需重跑生成器并记录差值。")
            return 1
        print("✓ 清单与当前代码一致")
        return 1 if problems else 0

    if problems:
        print("✗ 白名单校验失败，拒绝写清单", file=sys.stderr)
        return 1
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(tsv, encoding="utf-8")
    print(f"✓ 写出 {OUT.relative_to(ROOT)}（{total} 行）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
