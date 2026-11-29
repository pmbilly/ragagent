import os
from pathlib import Path

import pytest

import api_paths

OPENAPI_FILE = Path(
    os.getenv("OPENAPI_FILE", str(Path(__file__).resolve().parents[2] / "backend" / "app" / "target" / "openapi.json"))
)


def _snapshot():
    import json

    if not OPENAPI_FILE.is_file():
        pytest.fail(f"OpenAPI 文件缺失：{OPENAPI_FILE}（先跑 OpenApiExportTest）")
    return json.loads(OPENAPI_FILE.read_text(encoding="utf-8"))


def test_every_client_endpoint_exists_in_open_group():
    snapshot = _snapshot()
    paths = snapshot.get("paths", {})
    missing = []
    for method, path in api_paths.ENDPOINTS:
        full = "/api/open/v1" + path
        operations = paths.get(full, {})
        if method.lower() not in operations:
            missing.append(f"{method} {full}")
    assert not missing, "open 组缺少 MCP 调用路径：" + "，".join(sorted(set(missing)))


def test_open_group_has_no_admin_fallback():
    # 路径常量必须是相对 open 基址的，不得自带 admin/v1 或绝对 URL。
    for _, path in api_paths.ENDPOINTS:
        assert path.startswith("/")
        assert "/api/" not in path
        assert not path.startswith("//")