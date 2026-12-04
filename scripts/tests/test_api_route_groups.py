"""check-api-route-groups.py 自测：负向探针逐条命中 + 合法形态不误报。

用临时快照/台账夹具直接驱动 check()；CLI 层（--strict / 退出码）用子进程验证。
"""

import importlib.util
import json
import pathlib
import subprocess
import sys
import tempfile
import unittest

SCRIPTS = pathlib.Path(__file__).resolve().parent.parent
_spec = importlib.util.spec_from_file_location(
    "check_api_route_groups", SCRIPTS / "checks" / "check-api-route-groups.py")
guard = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(guard)


def snap(*ops):
    paths = {}
    for m, p in ops:
        paths.setdefault(p, {})[m.lower()] = {"operationId": "x"}
    return {"paths": paths}


def entry(method, legacy, targets=(), status="pending", action="migrate",
          domain="d", controller="C", **extra):
    e = {
        "legacy": {"method": method, "path": legacy},
        "targets": [{"method": m, "path": p, "group": g} for m, p, g in targets],
        "domain": domain, "controller": controller,
        "action": action, "status": status, "notes": "",
    }
    e.update(extra)
    return e


GREEN = (
    ("GET", "/api/v1/tenants"),
    ("POST", "/api/v1/tenants"),
    ("GET", "/api/v1/embed/{channelId}/config"),
    ("GET", "/health"),
)


def green_matrix():
    return {"entries": [
        entry("GET", "/api/v1/tenants",
              [("GET", "/api/admin/v1/tenants", "admin"),
               ("GET", "/api/open/v1/tenants", "open")]),
        entry("POST", "/api/v1/tenants",
              [("POST", "/api/admin/v1/tenants", "admin")]),
        entry("GET", "/api/v1/embed/{channelId}/config",
              [("GET", "/api/v1/embed/{channelId}/config", "visitor")]),
        entry("GET", "/health",
              [("GET", "/health", "infrastructure")], status="done",
              infrastructure=True),
    ]}


class RouteGroupGuardTest(unittest.TestCase):
    def run_check(self, snapshot, matrix):
        return guard.check(snapshot, matrix)

    def assert_has(self, result, fragment):
        errors = result[0] if isinstance(result, tuple) else result
        self.assertTrue(any(fragment in e for e in errors),
                        f"期望包含 {fragment!r}，实际：{errors}")

    def assert_clean(self, result):
        errors = result[0] if isinstance(result, tuple) else result
        self.assertEqual(errors, [])

    # ---- 合法形态不误报 ----

    def test_all_green(self):
        self.assert_clean(self.run_check(snap(*GREEN), green_matrix()))

    def test_visitor_unchanged_pending_target_equals_legacy_allowed(self):
        # 访客路径不变时 legacy 与 target 相同合法，不得判"新旧别名共存"
        self.assert_clean(self.run_check(snap(*GREEN), green_matrix()))

    def test_multi_target_dual_mapping(self):
        # 一个 legacy 对应 admin+open 双 target
        errors, _ = self.run_check(snap(*GREEN), green_matrix())
        self.assertEqual(errors, [])

    def test_shape_override_skips_var_check(self):
        matrix = green_matrix()
        matrix["entries"].append(entry("POST", "/api/v1/kb/copy",
                [("POST", "/api/admin/v1/kb/{id}/copy", "admin")],
                shapeOverride=True, notes="body 字段提升为路径变量"))
        s = snap(*GREEN, ("POST", "/api/v1/kb/copy"))
        self.assert_clean(self.run_check(s, matrix))

    # ---- 结构性违例 ----

    def test_duplicate_legacy_rejected(self):
        matrix = green_matrix()
        matrix["entries"].append(entry("GET", "/api/v1/tenants",
                [("GET", "/api/admin/v1/tenants", "admin")]))
        self.assert_has(self.run_check(snap(*GREEN), matrix), "legacy 重复登记")

    def test_bad_group_rejected(self):
        matrix = green_matrix()
        matrix["entries"][0]["targets"][0]["group"] = "public"
        self.assert_has(self.run_check(snap(*GREEN), matrix), "target group 非法")

    def test_prefix_group_mismatch_rejected(self):
        matrix = green_matrix()
        matrix["entries"][0]["targets"][0] = {
            "method": "GET", "path": "/api/admin/v1/tenants", "group": "visitor"}
        self.assert_has(self.run_check(snap(*GREEN), matrix), "前缀与 group")

    def test_new_var_without_override_rejected(self):
        matrix = green_matrix()
        matrix["entries"].append(entry("POST", "/api/v1/kb/copy",
                [("POST", "/api/admin/v1/kb/{id}/copy", "admin")]))
        s = snap(*GREEN, ("POST", "/api/v1/kb/copy"))
        self.assert_has(self.run_check(s, matrix), "引入 legacy 没有的路径变量")

    def test_migrate_without_targets_rejected(self):
        matrix = green_matrix()
        matrix["entries"].append(entry("GET", "/api/v1/orphan"))
        self.assert_has(self.run_check(snap(*GREEN), matrix), "必须有 targets")

    def test_delete_with_targets_rejected(self):
        matrix = green_matrix()
        matrix["entries"].append(entry("GET", "/api/v1/dead", action="delete",
                targets=[("GET", "/api/admin/v1/dead", "admin")]))
        s = snap(*GREEN, ("GET", "/api/v1/dead"))
        self.assert_has(self.run_check(s, matrix), "不得有 targets")

    def test_bad_status_rejected(self):
        matrix = green_matrix()
        matrix["entries"][0]["status"] = "in-progress"
        self.assert_has(self.run_check(snap(*GREEN), matrix), "status 必须是 pending/done")

    # ---- 快照对账 ----

    def test_ghost_entry_rejected(self):
        matrix = green_matrix()
        matrix["entries"].append(entry("GET", "/api/v1/ghost",
                [("GET", "/api/admin/v1/ghost", "admin")]))
        self.assert_has(self.run_check(snap(*GREEN), matrix), "幽灵条目")

    def test_unregistered_snapshot_op_rejected(self):
        self.assert_has(self.run_check(snap(*GREEN, ("GET", "/api/v1/extra")),
                                       green_matrix()), "未登记台账")

    def test_done_missing_target_rejected(self):
        matrix = green_matrix()
        matrix["entries"][0]["status"] = "done"  # /api/admin/v1/tenants 不在快照
        self.assert_has(self.run_check(snap(*GREEN), matrix), "done 条目 target 不存在")

    def test_done_legacy_gone_required(self):
        matrix = green_matrix()
        matrix["entries"][1]["status"] = "done"  # POST tenants 已换新径但 legacy 仍在快照
        self.assert_has(self.run_check(snap(*GREEN), matrix), "legacy 仍在快照")

    def test_pending_alias_rejected(self):
        # 快照里已出现新径（未切换完成就提前映射）→ 别名共存
        matrix = green_matrix()
        s = snap(*GREEN, ("GET", "/api/admin/v1/tenants"))
        self.assert_has(self.run_check(s, matrix), "别名共存")

    # ---- infrastructure ----

    def test_out_of_group_requires_infrastructure_flag(self):
        matrix = green_matrix()
        matrix["entries"].append(entry("GET", "/actuator",
                [("GET", "/actuator", "infrastructure")]))
        s = snap(*GREEN, ("GET", "/actuator"))
        self.assert_has(self.run_check(s, matrix), "infrastructure:true")

    def test_infrastructure_flag_clean(self):
        matrix = green_matrix()
        matrix["entries"].append(entry("GET", "/actuator",
                [("GET", "/actuator", "infrastructure")], infrastructure=True))
        s = snap(*GREEN, ("GET", "/actuator"))
        self.assert_clean(self.run_check(s, matrix))

    def test_infrastructure_done_without_targets_is_clean(self):
        matrix = green_matrix()
        matrix["entries"].append(entry("GET", "/files", [], status="done",
                                       infrastructure=True))
        s = snap(*GREEN, ("GET", "/files"))
        self.assert_clean(self.run_check(s, matrix))

    def test_infrastructure_target_group_enforced(self):
        matrix = green_matrix()
        matrix["entries"].append(entry("GET", "/actuator",
                [("GET", "/actuator", "admin")], infrastructure=True))
        s = snap(*GREEN, ("GET", "/actuator"))
        errors = self.run_check(s, matrix)[0]
        self.assertTrue(any("target 只能是 infrastructure" in e for e in errors), errors)

    def test_in_group_cannot_be_infrastructure(self):
        matrix = green_matrix()
        matrix["entries"].append(entry("GET", "/api/v1/things",
                [("GET", "/api/admin/v1/things", "admin"),
                 ("GET", "/api/admin/v1/things", "infrastructure")]))
        s = snap(*GREEN, ("GET", "/api/v1/things"))
        errors = self.run_check(s, matrix)[0]
        self.assertTrue(any("infrastructure" in e for e in errors), errors)

    # ---- CLI ----

    def test_cli_strict_fails_on_pending(self):
        with tempfile.TemporaryDirectory() as tmp:
            snapf = pathlib.Path(tmp) / "snap.json"
            matf = pathlib.Path(tmp) / "matrix.json"
            snapf.write_text(json.dumps(snap(*GREEN)))
            matf.write_text(json.dumps(green_matrix()))
            r = subprocess.run(
                [sys.executable, str(SCRIPTS / "checks" / "check-api-route-groups.py"),
                 "--snapshot", str(snapf), "--matrix", str(matf), "--strict"],
                capture_output=True, text=True)
            self.assertNotEqual(r.returncode, 0, r.stdout + r.stderr)
            self.assertIn("--strict", r.stdout)
            r2 = subprocess.run(
                [sys.executable, str(SCRIPTS / "checks" / "check-api-route-groups.py"),
                 "--snapshot", str(snapf), "--matrix", str(matf)],
                capture_output=True, text=True)
            self.assertEqual(r2.returncode, 0, r2.stdout + r2.stderr)


if __name__ == "__main__":
    unittest.main()
