"""check-controller-contract-types.py 自测：动态类型负向探针 + 合格签名不误报 + --write 棘轮。"""

import importlib.util
import json
import pathlib
import shutil
import sys
import tempfile
import unittest

SCRIPTS = pathlib.Path(__file__).resolve().parent.parent
_spec = importlib.util.spec_from_file_location(
    "check_controller_contract_types", SCRIPTS / "checks" / "check-controller-contract-types.py")
guard = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(guard)

CTRL = """package x;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import java.util.Map;
import java.util.List;

@RestController
@RequestMapping("/api/v1/things")
public class DemoController {{

    {methods}
}}
"""


def write_controller(tmp, methods):
    root = pathlib.Path(tmp)
    pkg = root / "com" / "x"
    pkg.mkdir(parents=True)
    f = pkg / "DemoController.java"
    f.write_text(CTRL.format(methods=methods), encoding="utf-8")
    return root, f


def scan_one(tmp, methods):
    root, f = write_controller(tmp, methods)
    _rel, entries = guard.scan_file(f, root=root)
    return entries


class TypedSignatureTest(unittest.TestCase):
    def _kinds(self, tmp, methods):
        entries = scan_one(tmp, methods)
        if not entries:
            return {"kinds": []}  # 干净签名不入台账（守卫只登记债务）
        return list(entries.values())[0]

    def test_each_dynamic_kind_intercepted(self):
        cases = [
            ("public ResponseEntity<Void> a(@RequestBody JsonNode body) { return null; }",
             "dynamicRequestBody"),
            ("public ResponseEntity<Void> b(@RequestBody ObjectNode body) { return null; }",
             "dynamicRequestBody"),
            ("public ResponseEntity<Void> c(@RequestBody ArrayNode body) { return null; }",
             "dynamicRequestBody"),
            ("public ResponseEntity<?> d() { return null; }", "wildcardReturn"),
            ("public ResponseEntity<Object> e() { return null; }", "objectReturn"),
            ("public Object f() { return null; }", "bareObjectReturn"),
            ("public ResponseEntity<JsonNode> g() { return null; }", "treeReturn"),
            ("public ResponseEntity<ArrayNode> h() { return null; }", "treeReturn"),
            ("public List<Object> i() { return null; }", "listObjectReturn"),
            ("public ResponseEntity<List<Object>> j() { return null; }", "listObjectReturn"),
            ("public ResponseEntity<Map<String,Object>> k() { return null; }", "fixedMapReturn"),
            ("public ResponseEntity<Void> l(@RequestBody String body) { return null; }",
             "rawBody"),
            ('public ResponseEntity<Void> m() { new ObjectMapper().readValue("", Map.class);'
             ' return null; }', "manualJsonParse"),
        ]
        for method_src, kind in cases:
            with self.subTest(kind=kind):
                with tempfile.TemporaryDirectory() as tmp:
                    e = self._kinds(tmp, method_src)
                    self.assertIn(kind, e["kinds"], f"{kind} 未被拦截：{e}")

    def test_concrete_signatures_not_flagged(self):
        cases = [
            "public ResponseEntity<MyVo> a(@RequestBody MyReq req) { return null; }",
            "public ResponseEntity<List<MyVo>> b() { return null; }",
            "public ResponseEntity<PageVo<MyVo>> c() { return null; }",
            "public SseEmitter stream() { return null; }",
            "public ResponseEntity<byte[]> file() { return null; }",
            "public ResponseEntity<org.springframework.core.io.Resource> raw() { return null; }",
            "public Map<String,String> headers() { return null; }",
            "public void ack() { }",
            "public ResponseEntity<Void> patch(@RequestBody MyReq req) { return null; }",
        ]
        for method_src in cases:
            with self.subTest(src=method_src[:50]):
                with tempfile.TemporaryDirectory() as tmp:
                    e = self._kinds(tmp, method_src)
                    self.assertEqual(e["kinds"], [], f"误报：{e}")

    def test_comments_and_strings_not_flagged(self):
        src = """
        // ResponseEntity<?> 出现在注释里不应误报
        /** List<Object> 也在 javadoc 里 */
        public ResponseEntity<MyVo> doc() { String s = "JsonNode in string"; return null; }
        """
        with tempfile.TemporaryDirectory() as tmp:
            entries = scan_one(tmp, src)
            kinds = [k for e in entries.values() for k in e["kinds"]]
            self.assertEqual(kinds, [])


class RouteResolutionTest(unittest.TestCase):
    def test_multi_path_and_method_array(self):
        # 用带债务的返回类型迫使方法进入台账（守卫只登记有债务的方法）
        src = """
        @GetMapping({"/a/{id}", "/b/{id}"})
        public ResponseEntity<Map<String,Object>> multi() { return null; }

        @RequestMapping(value = "/abs/file", method = { RequestMethod.GET, RequestMethod.HEAD })
        public ResponseEntity<Map<String,Object>> fileProxy() { return null; }
        """
        with tempfile.TemporaryDirectory() as tmp:
            entries = scan_one(tmp, src)
            self.assertEqual(entries["com/x/DemoController.java::multi/0"]["route"],
                             "GET /api/v1/things/a/{id} | GET /api/v1/things/b/{id}")
            self.assertEqual(
                entries["com/x/DemoController.java::fileProxy/0"]["route"],
                "GET /api/v1/things/abs/file | HEAD /api/v1/things/abs/file")

    def test_absolute_path_without_class_base(self):
        root_src = """package x;
        @RestController
        public class DemoController {
            @RequestMapping(value = "/api/v1/sessions/{id}/files", method = RequestMethod.GET)
            public ResponseEntity<Map<String,Object>> f() { return Map.of(); }
        }
        """
        with tempfile.TemporaryDirectory() as tmp:
            pkg = pathlib.Path(tmp) / "com" / "x"
            pkg.mkdir(parents=True)
            f = pkg / "DemoController.java"
            f.write_text(root_src, encoding="utf-8")
            _rel, entries = guard.scan_file(f, root=pathlib.Path(tmp))
            e = entries["com/x/DemoController.java::f/0"]
            self.assertEqual(e["route"], "GET /api/v1/sessions/{id}/files")
            self.assertTrue(e["endpoint"])

    def test_private_helper_not_endpoint(self):
        src = """
        private Map<String,Object> ordered(List<String> xs) { return Map.of(); }
        @GetMapping("/s")
        public ResponseEntity<Map<String,Object>> s() { return null; }
        """
        with tempfile.TemporaryDirectory() as tmp:
            entries = scan_one(tmp, src)
            helper = entries["com/x/DemoController.java::ordered/1"]
            endpoint = entries["com/x/DemoController.java::s/0"]
            self.assertFalse(helper["endpoint"])
            self.assertIsNone(helper["route"])
            self.assertTrue(endpoint["endpoint"])
            self.assertEqual(endpoint["route"], "GET /api/v1/things/s")


class WriteRatchetTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.mkdtemp()
        self.root = pathlib.Path(self.tmp)
        pkg = self.root / "com" / "x"
        pkg.mkdir(parents=True)
        self.ctrl = pkg / "DemoController.java"

    def tearDown(self):
        shutil.rmtree(self.tmp)

    def write_ctrl(self, body):
        self.ctrl.write_text(CTRL.format(methods=body), encoding="utf-8")

    def test_pure_reduction_allowed(self):
        self.write_ctrl("public Object a() { return null; }")
        cur, files = guard.scan(roots=[self.tmp])
        old = {"com/x/DemoController.java::a/0": cur["com/x/DemoController.java::a/0"]}
        # 迁移完成：违例消除
        self.write_ctrl("public ResponseEntity<MyVo> a() { return null; }")
        cur2, files2 = guard.scan(roots=[self.tmp])
        ok, reasons = guard._write_allowed(old, cur2, set(files), files2)
        self.assertTrue(ok, reasons)

    def test_new_key_rejected(self):
        self.write_ctrl("public Object a() { return null; }")
        cur, files = guard.scan(roots=[self.tmp])
        self.write_ctrl("""public Object a() { return null; }
            public Object b() { return null; }""")
        cur2, files2 = guard.scan(roots=[self.tmp])
        ok, reasons = guard._write_allowed(cur, cur2, set(files), files2)
        self.assertFalse(ok)
        self.assertTrue(any("新增条目" in r for r in reasons))

    def test_new_kind_rejected(self):
        self.write_ctrl("public Object a() { return null; }")
        cur, files = guard.scan(roots=[self.tmp])
        self.write_ctrl("public ResponseEntity<?> a() { return null; }")
        cur2, files2 = guard.scan(roots=[self.tmp])
        ok, reasons = guard._write_allowed(cur, cur2, set(files), files2)
        self.assertFalse(ok)
        self.assertTrue(any("新增违例种类" in r for r in reasons))

    def test_map_growth_rejected(self):
        self.write_ctrl("public ResponseEntity<Map<String,Object>> a() { return Map.of(\"x\", 1); }")
        cur, files = guard.scan(roots=[self.tmp])
        self.write_ctrl("""public ResponseEntity<Map<String,Object>> a() {
            Map<String,Object> m1 = Map.of("x", 1); Map<String,Object> m2 = Map.of("y", 2);
            return m1; }""")
        cur2, files2 = guard.scan(roots=[self.tmp])
        ok, reasons = guard._write_allowed(cur, cur2, set(files), files2)
        self.assertFalse(ok)
        self.assertTrue(any("Map 用法上升" in r for r in reasons))

    def test_renamed_file_escape_rejected(self):
        self.write_ctrl("public Object a() { return null; }")
        cur, files = guard.scan(roots=[self.tmp])
        moved = self.root / "com" / "x" / "MovedController.java"
        self.ctrl.rename(moved)
        cur2, files2 = guard.scan(roots=[self.tmp])
        ok, reasons = guard._write_allowed(cur, cur2, set(files), files2)
        self.assertFalse(ok)
        self.assertTrue(any("逃逸" in r for r in reasons))


if __name__ == "__main__":
    unittest.main()
