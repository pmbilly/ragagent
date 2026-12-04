#!/usr/bin/env python3
"""守卫：前端共享包不得反向依赖应用。

背景（2026-11-24 实测）：`chat-kit`（原 `shared-chat`）里一度塞进了 13 个只有 console
使用的 API 模块、11 个 store，以及只服务 console 的 composable。挂件虽然从不直接 import
它们，却通过共享组件的 store 链被**传递打包**——共享包的依赖图变成了「console 的代码 +
顺带的挂件代码」，而没有任何机械手段阻止继续恶化。

判据（零误报取向）：
  P1 `frontend/packages/**` 不得出现 `@/` 形式的导入（那是应用内别名，共享包不认识它）
  P2 同范围的导入不得指向 `apps/`（无论相对路径还是包名）

应用之间（widget → console）是否互引不在此守卫范围内：它们没有共享构建图。

用法：`python3 scripts/checks/check-fe-package-boundary.py`
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent.parent
PACKAGES = ROOT / "frontend/packages"

CODE_SUFFIXES = {".ts", ".tsx", ".vue", ".mjs", ".js"}
# import ... from 'x' / import('x') / @import 'x'（less）
IMPORT_RE = re.compile(
    r"""(?:^|\s)(?:import|export|require|@import)\b[^'"\n]*['"]([^'"]+)['"]""",
    re.M,
)


def code_files():
    for path in sorted(PACKAGES.rglob("*")):
        if path.suffix in CODE_SUFFIXES and "node_modules" not in path.as_posix():
            yield path


def main() -> int:
    problems: list[str] = []
    scanned = 0
    for path in code_files():
        scanned += 1
        text = path.read_text(encoding="utf-8", errors="ignore")
        for match in IMPORT_RE.finditer(text):
            spec = match.group(1)
            if spec.startswith("@/"):
                line = text.count("\n", 0, match.start()) + 1
                problems.append(
                    f"{path.relative_to(ROOT)}:{line} → {spec}（P1 共享包不得使用应用别名 @/）"
                )
            elif spec.startswith("apps/") or "/apps/" in spec or spec.startswith("../../apps"):
                line = text.count("\n", 0, match.start()) + 1
                problems.append(
                    f"{path.relative_to(ROOT)}:{line} → {spec}（P2 共享包不得依赖 apps/）"
                )

    if problems:
        print("✗ 共享包反向依赖了应用：")
        for item in problems:
            print(f"    {item}")
        print("  修法：把该文件移到 apps/<app>/ 下；共享包只留两个应用都需要的代码。")
        return 1

    print(f"✓ 前端包边界：{scanned} 个共享包源文件，无 @/ 别名、无 apps/ 依赖。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
