#!/usr/bin/env python3
"""文档事实守卫：README 里的可验证数字必须与代码一致。

用法：
    python3 scripts/checks/check-doc-truth.py

## 为什么需要

README 是新人第一份材料，数字漂了比没有更糟：曾出现"每个包有 package-info"
（实际 48% 缺失）、"统一响应外壳"（实际两处例外）这类失真。本守卫只校验
**机器可判定的少数事实**，不做全文正确性检查。

## 判据

  D1 `五个 Maven 模块` ↔ 根 `pom.xml` 的 `<modules>` 数；
  D2 `N 个业务控制器` ↔ 业务控制器数；README 声明的 `/health` 探针数 ↔ 实际探针类数；
  D3 `每个包有 package-info.java` ↔ 主码含 java 的包全部存在 package-info；
  D4 `N 份 JSON 响应样本` ↔ 金片目录 `*.json` 数；`M 份下载/导出类样本` ↔ `*.body` 数
     （一个非 JSON 样本由 `.body` + `.headers` 成对落盘，按文件总数会被重复计数）；
  D5 `N 家 LLM` ↔ `ProviderRegistry` 静态块注册数（README 多处出现时每处都必须一致）。

  D6 公开文档（README + `docs/*.md` + `docs/architecture/*.md`）的模块数 / 业务域数 /
     控制器数 / package-info 数 / 守卫数 / 路由数 / 金片数 / CI job 数必须与代码实测一致；
     不扫 `docs/internal` 与 `docs/blueprint`（过程记录）。

锚点消失（文案被改写）同样报红：守卫与文档必须同步演进，否则校验会静默失效。
"""

import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent.parent


def pom_modules() -> list[str]:
    text = (ROOT / "pom.xml").read_text(encoding="utf-8")
    block = re.search(r"<modules>(.*?)</modules>", text, re.S)
    return [m.strip() for m in re.findall(r"<module>([^<]+)</module>", block.group(1))] if block else []


MODULES = pom_modules()


def module_count() -> int:
    text = (ROOT / "pom.xml").read_text(encoding="utf-8")
    m = re.search(r"<modules>(.*?)</modules>", text, re.S)
    return len(re.findall(r"<module>", m.group(1))) if m else 0


def controller_count() -> int:
    # 只数业务控制器：/health 是基础设施探针，不在 README 的业务计数里
    return sum(1 for m in MODULES
               for f in (ROOT / m / "src" / "main" / "java").rglob("*Controller.java")
               if f.name != "HealthController.java")


def probe_count() -> int:
    return sum(1 for m in MODULES
               for _ in (ROOT / m / "src" / "main" / "java").rglob("HealthController.java"))


def domain_count() -> int:
    data = json.loads((ROOT / "scripts" / "baselines" / "capability-kinds.json").read_text(encoding="utf-8"))
    return len(data["domains"])


def package_info_count() -> int:
    return sum(1 for m in MODULES for _ in (ROOT / m / "src" / "main" / "java").rglob("package-info.java"))


def guard_count() -> int:
    text = (ROOT / "scripts" / "run-guards.sh").read_text(encoding="utf-8")
    return len(re.findall(r"^run\s", text, re.M))


def route_count() -> int:
    text = (ROOT / "docs" / "architecture" / "route-policy-map.md").read_text(encoding="utf-8")
    return len(re.findall(r"^\| (?:GET|POST|PUT|DELETE|PATCH|HEAD|OPTIONS) \| `", text, re.M))


def ci_job_count() -> int:
    text = (ROOT / ".github" / "workflows" / "ci.yml").read_text(encoding="utf-8")
    block = text.split("jobs:", 1)[1]
    return len(re.findall(r"^  [A-Za-z0-9_-]+:\s*$", block, re.M))


def public_docs() -> list[pathlib.Path]:
    docs = [ROOT / "README.md"]
    docs += sorted((ROOT / "docs").glob("*.md"))
    docs += sorted((ROOT / "docs" / "architecture").glob("*.md"))
    return [p for p in docs if p.is_file()]


def provider_count() -> int:
    # 注册数只看静态块；它与 ProviderName 全集的一致性由 ProviderRegistryCompletenessTest 兜底
    text = (ROOT / "backend/model-runtime/src/main/java/com/ragagent/modelruntime/provider/ProviderRegistry.java") \
        .read_text(encoding="utf-8")
    return len(re.findall(r"^\s*register\(new \w+Provider\(\)\);", text, re.M))


def golden_counts() -> tuple[int, int]:
    # 样本口径：JSON 一份一个样本；非 JSON 样本由 .body + .headers 成对落盘，只数 .body
    d = ROOT / "backend/app/src/testFixtures/resources/contracts"
    return (len(list(d.glob("*.json"))), len(list(d.glob("*.body"))))


def missing_package_info() -> list[str]:
    missing = []
    for m in MODULES:
        for root in (ROOT / m / "src" / "main" / "java",):
            if not root.exists():
                continue
            for dp, _, fn in __import__("os").walk(root):
                if not any(f.endswith(".java") for f in fn):
                    continue
                if "package-info.java" not in fn:
                    missing.append(str(pathlib.Path(dp).relative_to(ROOT)))
    return missing


def main() -> int:
    readme = (ROOT / "README.md").read_text(encoding="utf-8")
    problems = []

    if "五个 Maven 模块" in readme:
        actual = module_count()
        if actual != 5:
            problems.append(f"D1 README 称五个模块，根 pom 实际 {actual}")
    else:
        problems.append("D1 README 缺少「五个 Maven 模块」锚点——模块数变化时请同步守卫")

    m = re.search(r"(\d+)\s*个业务控制器", readme)
    if m:
        actual = controller_count()
        if int(m.group(1)) != actual:
            problems.append(f"D2 README 称 {m.group(1)} 个业务控制器，实际 {actual}")
        probe = re.search(r"另有\s*(\d+)\s*个\s*`/health`", readme)
        if not probe:
            problems.append("D2 README 缺少「另有 N 个 `/health` 探针」锚点")
        elif int(probe.group(1)) != probe_count():
            problems.append(f"D2 README 称 {probe.group(1)} 个 /health 探针，实际 {probe_count()}")
    else:
        problems.append("D2 README 缺少「N 个业务控制器」锚点")

    g = re.search(r"(\d[\d,]*)\s*份逐字节钉死的 JSON 响应样本", readme)
    if g:
        declared = int(g.group(1).replace(",", ""))
        json_n, body_n = golden_counts()
        if declared != json_n:
            problems.append(f"D4 README 称 {declared} 份 JSON 金片，实际 {json_n}")
        b = re.search(r"另有\s*(\d+)\s*份下载/导出类样本", readme)
        if not b:
            problems.append("D4 README 缺少「另有 M 份下载/导出类样本」锚点")
        elif int(b.group(1)) != body_n:
            problems.append(f"D4 README 称 {b.group(1)} 份非 JSON 样本，实际 {body_n}")
    else:
        problems.append("D4 README 缺少「N 份 JSON 响应样本」锚点")

    llm = re.findall(r"(\d+)\s*家 LLM", readme)
    if llm:
        actual = provider_count()
        for declared in sorted(set(llm)):
            if int(declared) != actual:
                problems.append(f"D5 README 称 {declared} 家 LLM，ProviderRegistry 实际注册 {actual}")
    else:
        problems.append("D5 README 缺少「N 家 LLM」锚点")

    if "每个包有 `package-info.java`" in readme:
        missing = missing_package_info()
        if missing:
            problems.append(f"D3 README 称每个包有 package-info，实际 {len(missing)} 个包缺失"
                            f"（例：{missing[0]}）")
    else:
        problems.append("D3 README 缺少 package-info 断言——若改为措辞请同步守卫")

    facts = {
        "业务域": (domain_count(), r"(\d+)\s*个业务域"),
        "业务控制器": (controller_count(), r"(\d+)\s*个业务控制器|含\s*(\d+)\s*个控制器"),
        "package-info": (package_info_count(), r"(\d+)\s*份\s*`?package-info"),
        "守卫": (guard_count(), r"(\d+)\s*条[^。\n]{0,8}守卫"),
        "路由": (route_count(), r"(\d+)\s*条路由"),
        "CI job": (ci_job_count(), r"(\d+)\s*个\s*job"),
    }
    for path in public_docs():
        rel = path.relative_to(ROOT)
        text = path.read_text(encoding="utf-8")
        for label, (actual, pattern) in facts.items():
            for match in re.finditer(pattern, text):
                declared = int(next(g for g in match.groups() if g))
                if declared != actual:
                    problems.append(f"D6 {rel}: 文档称 {declared} 个{label}，实际 {actual}")
        for line in text.splitlines():
            if "个模块" not in line or "依赖全部" in line or "–" in line or "~" in line:
                continue
            for match in re.finditer(r"(\d+)\s*个模块", line):
                if int(match.group(1)) != module_count():
                    problems.append(f"D6 {rel}: 文档称 {match.group(1)} 个模块，实际 {module_count()}")
        golden = golden_counts()
        for match in re.finditer(r"([\d,]+)\s*(?:份\s*(?:[^。\n]{0,10}JSON|契约金片)|个\s*`\*\.json`)", text):
            declared = int(match.group(1).replace(",", ""))
            if declared != golden[0]:
                problems.append(f"D6 {rel}: 文档称 {declared} 份 JSON 金片，实际 {golden[0]}")
        if re.search(r"(五|六|七)\s*个\s*job", text):
            zh = {"五": 5, "六": 6, "七": 7}
            declared = zh[re.search(r"(五|六|七)\s*个\s*job", text).group(1)]
            if declared != facts["CI job"][0]:
                problems.append(f"D6 {rel}: 文档称 {declared} 个 CI job，实际 {facts['CI job'][0]}")

    if problems:
        print("✗ 文档事实守卫失败：")
        for p in problems:
            print("   " + p)
        print("  改 README 与改代码必须同一提交；锚点消失也要同步更新本守卫。")
        return 1

    print("✓ 文档事实：模块 / 控制器与探针 / package-info / 金片 / LLM 注册数与 README 及公开文档一致")
    return 0


if __name__ == "__main__":
    sys.exit(main())
