#!/usr/bin/env python3
"""真实 PostgreSQL IT 报告硬门槛：报告必须存在、实际执行且零跳过。

用法：
    python3 scripts/dev/verify-pg-tenant-isolation-reports.py [报告目录]

    报告目录缺省为 backend/app/target/failsafe-reports。

## 为什么需要

「构建绿但隔离没跑」曾有三条静默路径：环境变量漏设（JUnit 记 skipped 但汇总
grep 不区分）、IT 类改名导致 0 发现、报告缺失没人看。本守卫对两份目标报告
做**机器可判定的断言**，任何一条不满足即非零退出：

  R1 报告文件存在且可解析（含 DOCTYPE 直接拒绝——外部实体/DTD 一律不放行）；
  R2 tests > 0（不写死总数：新增合理测试不应要求改硬编码）；
  R3 failures = 0 且 errors = 0；
  R4 skipped = 0（缺 Docker 的 skip 在 CI 即红，绝不静默算进通过）。

目标报告（failsafe 命名 TEST-<类全名>.xml）：
  - com.ragagent.persistence.PostgresTenantIsolationIT
  - com.ragagent.persistence.PostgresTenantLineAutoIT
"""

import pathlib
import sys
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parent.parent.parent
DEFAULT_REPORT_DIR = ROOT / "backend/app/target/failsafe-reports"

TARGET_REPORTS = [
    "TEST-com.ragagent.persistence.PostgresTenantIsolationIT.xml",
    "TEST-com.ragagent.persistence.PostgresTenantLineAutoIT.xml",
]


def fail(report: str, reason: str) -> str:
    return f"[PG-IT-GATE] {report}: {reason}"


def verify(report_dir: pathlib.Path) -> list[str]:
    problems: list[str] = []
    for name in TARGET_REPORTS:
        path = report_dir / name
        report_problems: list[str] = []
        if not path.is_file():
            problems.append(fail(name, "报告缺失（IT 未运行或类改名导致 0 发现）"))
            continue
        raw = path.read_bytes()
        # 禁 DTD/外部实体：报告是 surefire/failsafe 自己生成的，绝不该带 DOCTYPE
        if b"<!DOCTYPE" in raw[:512]:
            problems.append(fail(name, "报告含 DOCTYPE（禁 DTD/外部实体），拒绝解析"))
            continue
        try:
            root = ET.fromstring(raw)
        except ET.ParseError as e:
            problems.append(fail(name, f"XML 不可解析: {e}"))
            continue
        attrs = {key: root.get(key) for key in ("tests", "failures", "errors", "skipped")}
        if any(value is None for value in attrs.values()):
            problems.append(fail(name, f"缺汇总属性: {attrs}"))
            continue
        tests = int(attrs["tests"])
        failures = int(attrs["failures"])
        errors = int(attrs["errors"])
        skipped = int(attrs["skipped"])
        if tests <= 0:
            report_problems.append(f"tests={tests}：隔离测试未实际执行")
        if failures > 0:
            report_problems.append(f"failures={failures}")
        if errors > 0:
            report_problems.append(f"errors={errors}")
        if skipped > 0:
            report_problems.append(f"skipped={skipped}（缺 Docker/环境不得静默算通过）")
        if report_problems:
            problems.extend(fail(name, p) for p in report_problems)
        else:
            print(f"[PG-IT-GATE] {name}: tests={tests} failures={failures} "
                  f"errors={errors} skipped={skipped} — PASS")
    return problems


def main() -> int:
    report_dir = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else DEFAULT_REPORT_DIR
    if not report_dir.is_dir():
        print(f"[PG-IT-GATE] 报告目录不存在: {report_dir}", file=sys.stderr)
        return 1
    problems = verify(report_dir)
    if problems:
        for problem in problems:
            print(problem, file=sys.stderr)
        print(f"[PG-IT-GATE] 共 {len(problems)} 条不满足，硬门槛拒绝", file=sys.stderr)
        return 1
    print(f"[PG-IT-GATE] {len(TARGET_REPORTS)} 份报告全部通过（存在/执行/零失败/零跳过）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
