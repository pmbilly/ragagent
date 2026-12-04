#!/usr/bin/env python3
"""C 端客户与记忆的隔离守卫：两个域不许互相 import。

为什么需要：产品承诺「宿主可管客户账号，但读不到客户私人记忆」。这条边界如果只写在文档里，
将来给「客户管理」加一个「顺便看看他都记了什么」的字段就会无声地破掉——所以用源码方向性把它钉死：

  M1 `com.ragagent.customer.**` 不得 import `com.ragagent.memory.**`
     （客户域只做账号与配额；记忆读取必须走客户自己的会话主体，管理面没有入口）
  M2 `com.ragagent.memory.**` 不得 import `com.ragagent.customer.**`，
     **唯一例外**：`com.ragagent.customer.api.*`（记忆域实现客户域的擦除端口
     `CustomerMemoryErasurePort`——删除客户要同步清记忆，这个方向必须存在）。
     例外只到 `api` 包：`customer.domain/service/mapper` 仍然禁止（记忆域不该认识客户实体）
  M3 客户域里的控制器不得映射含 `memory` 的路由
     （「客户管理」只做账号与配额；一旦出现 `/customers/{id}/memory` 这类端点，
      宿主就能读到客户私人记忆，产品承诺当场失效）
     M3 的边界是**管理面**：客户自助看自己的记忆挂在 `/api/v1/embed/{channelId}/memory/**`，
     走 Embed 认证 + `CUSTOMER` 主体，不经过本域，因此不受 M3 限制。

记忆主体的连通靠 `customer:<customerId>` 字符串与 `TenantContext` 主体类型，不需要代码层耦合。

红态探针：在客户域任意文件加一行 `import com.ragagent.memory.service.MemoryScopes;`，本脚本必须非零退出。
"""

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent.parent
MAIN = ROOT / "backend" / "app" / "src" / "main" / "java" / "com" / "ragagent"
CUSTOMER = MAIN / "customer"
MEMORY = MAIN / "memory"

IMPORT_RE = re.compile(r"^\s*import\s+(?:static\s+)?(com\.ragagent\.[\w.]+)\s*;", re.M)
MAPPING_RE = re.compile(r"@(?:Get|Post|Put|Patch|Delete)Mapping\s*\(\s*(?:value\s*=\s*|path\s*=\s*)?\"([^\"]+)\"")


def scan_imports(pkg_dir: pathlib.Path) -> list[tuple[pathlib.Path, str]]:
    out = []
    if not pkg_dir.is_dir():
        return out
    for path in sorted(pkg_dir.rglob("*.java")):
        text = path.read_text(encoding="utf-8", errors="ignore")
        for fqn in IMPORT_RE.findall(text):
            out.append((path, fqn))
    return out


def main() -> int:
    problems = []

    for path, fqn in scan_imports(CUSTOMER):
        if fqn.startswith("com.ragagent.memory."):
            problems.append(f"{path.relative_to(ROOT)} → {fqn}（客户域不得依赖记忆域，见 M1）")

    for path, fqn in scan_imports(MEMORY):
        if fqn.startswith("com.ragagent.customer.") and not fqn.startswith("com.ragagent.customer.api."):
            problems.append(f"{path.relative_to(ROOT)} → {fqn}（记忆域不得依赖客户域，见 M2）")

    if CUSTOMER.is_dir():
        for path in sorted(CUSTOMER.rglob("*.java")):
            for route in MAPPING_RE.findall(path.read_text(encoding="utf-8", errors="ignore")):
                if "memory" in route.lower():
                    problems.append(
                        f"{path.relative_to(ROOT)} → 路由 {route}（客户管理面不得暴露记忆读取，见 M3）")

    if problems:
        print("✗ 客户与记忆的隔离边界被越过：")
        for p in problems:
            print("   " + p)
        print("  记忆主体靠 `customer:<customerId>` 字符串连通，不需要代码层引用。")
        return 1

    print("✓ 守卫通过：客户域不依赖记忆域、记忆域只经 customer.api 实现擦除端口、客户面无记忆路由（M1/M2/M3）。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
