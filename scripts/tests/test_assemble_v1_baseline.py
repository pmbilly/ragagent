"""assemble-v1-baseline.py 自测：排序、空目录、--check 漂移。

脚本把 `migrations/schema/*.sql` 按文件名拼成 `migrations/versioned/V1__baseline.sql`；
测试全部在临时目录里驱动，不碰仓库里的 V1。
"""

import contextlib
import importlib.util
import io
import pathlib
import tempfile
import unittest

SCRIPTS = pathlib.Path(__file__).resolve().parent.parent
_spec = importlib.util.spec_from_file_location(
    "assemble_v1_baseline", SCRIPTS / "generators" / "assemble-v1-baseline.py")
assemble = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(assemble)


class AssembleBaselineTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.source = pathlib.Path(self.tmp.name) / "schema"
        self.source.mkdir()
        self.output = pathlib.Path(self.tmp.name) / "V1__baseline.sql"

    def write(self, name, text):
        path = self.source / name
        path.write_text(text, encoding="utf-8")
        return path

    def test_files_are_sorted_by_filename(self):
        self.write("20_second.sql", "SELECT 2;\n")
        self.write("10_first.sql", "SELECT 1;\n")

        text = assemble.assemble(self.source)

        self.assertIn("不要手改", text)
        self.assertLess(text.index("10_first.sql"), text.index("20_second.sql"))
        self.assertLess(text.index("SELECT 1;"), text.index("SELECT 2;"))

    def test_non_sql_files_are_ignored(self):
        self.write("10_first.sql", "SELECT 1;\n")
        self.write("README.md", "not sql\n")

        text = assemble.assemble(self.source)

        self.assertIn("SELECT 1;", text)
        self.assertNotIn("not sql", text)

    def test_empty_directory_is_rejected(self):
        with self.assertRaises(ValueError):
            assemble.assemble(self.source)

    def test_missing_directory_is_rejected(self):
        with self.assertRaises(ValueError):
            assemble.assemble(self.source / "missing")

    def test_check_accepts_in_sync_output(self):
        self.write("10_first.sql", "SELECT 1;\n")
        assemble.write_baseline(self.source, self.output)

        self.assertEqual([], assemble.check(self.source, self.output))

    def test_check_reports_drift(self):
        self.write("10_first.sql", "SELECT 1;\n")
        assemble.write_baseline(self.source, self.output)
        self.output.write_text("-- drifted\n", encoding="utf-8")

        errors = assemble.check(self.source, self.output)

        self.assertTrue(errors)
        self.assertTrue(any("漂移" in error or "不一致" in error for error in errors))

    def test_check_reports_missing_output(self):
        self.write("10_first.sql", "SELECT 1;\n")

        errors = assemble.check(self.source, self.output)

        self.assertTrue(errors)
        self.assertTrue(any("不存在" in error for error in errors))

    def test_cli_check_exit_code(self):
        self.write("10_first.sql", "SELECT 1;\n")
        assemble.write_baseline(self.source, self.output)

        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, assemble.main(
                ["--source", str(self.source), "--output", str(self.output), "--check"]))

        self.output.write_text("-- drifted\n", encoding="utf-8")
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(1, assemble.main(
                ["--source", str(self.source), "--output", str(self.output), "--check"]))


if __name__ == "__main__":
    unittest.main()