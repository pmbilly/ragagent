"""gen-rls-policies.py 自测：57 表覆盖、A/B/C/D 策略语义、分类缺表即缺策略。

生成器以 `scripts/baselines/tenant-table-classification.json` 为唯一事实源；测试直接传互异
分类数据，验证生成物随分类变化，而不是另写一份预期 SQL。
"""

import contextlib
import importlib.util
import io
import json
import pathlib
import tempfile
import unittest

SCRIPTS = pathlib.Path(__file__).resolve().parent.parent
CLASSIFICATION = SCRIPTS / "baselines" / "tenant-table-classification.json"
_spec = importlib.util.spec_from_file_location(
    "gen_rls_policies", SCRIPTS / "generators" / "gen-rls-policies.py")
generator = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(generator)


def load_classification():
    return json.loads(CLASSIFICATION.read_text(encoding="utf-8"))


class GenRlsPoliciesTest(unittest.TestCase):
    def setUp(self):
        self.data = load_classification()
        self.tables = {entry["table"]: entry for entry in self.data["tables"]}

    def test_all_tables_receive_enable_force_and_policies(self):
        sql = generator.generate(self.data)

        for table, entry in self.tables.items():
            self.assertIn(f"ALTER TABLE public.{table} ENABLE ROW LEVEL SECURITY;", sql)
            self.assertIn(f"ALTER TABLE public.{table} FORCE ROW LEVEL SECURITY;", sql)
            self.assertIn(f" ON public.{table} FOR ", sql)

        self.assertIn("CREATE ROLE ragagent_owner", sql)
        self.assertIn("CREATE OR REPLACE FUNCTION public.ragagent_system_scope()", sql)
        self.assertIn("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES", sql)
        self.assertIn("GRANT USAGE, SELECT ON ALL SEQUENCES", sql)
        self.assertIn("TO ragagent_tool", sql)

    def test_missing_table_in_classification_removes_its_policies(self):
        self.data["tables"] = [entry for entry in self.data["tables"]
                               if entry["table"] != "chunks"]

        sql = generator.generate(self.data)

        self.assertNotIn("public.chunks", sql)
        self.assertIn("public.knowledges", sql)

    def test_b_class_uses_builtin_column_or_condition(self):
        sql = generator.generate(self.data)

        self.assertIn("tenant_directory_read ON public.custom_agents FOR SELECT", sql)
        self.assertIn("OR is_builtin", sql)
        self.assertIn("AND NOT is_builtin", sql)
        self.assertIn("OR tenant_id IS NULL", sql)
        self.assertIn("AND tenant_id IS NOT NULL", sql)

    def test_c_class_uses_id_as_tenant_key(self):
        sql = generator.generate(self.data)

        tenants = [line for line in sql.splitlines()
                   if "tenant_isolation ON public.tenants" in line
                   or "id = public.ragagent_tenant_id()" in line]
        self.assertTrue(tenants)

    def test_unknown_class_is_rejected(self):
        self.data["tables"].append({"table": "bogus_table", "class": "Z"})

        with self.assertRaises(ValueError):
            generator.generate(self.data)

    def test_check_detects_drift_and_accepts_synced_output(self):
        output = pathlib.Path(tempfile.mkdtemp()) / "90_rls.sql"
        self.addCleanup(output.unlink, missing_ok=True)

        output.write_text(generator.generate(self.data), encoding="utf-8")
        self.assertEqual([], generator.check(self.data, output))

        output.write_text("-- drifted\n", encoding="utf-8")
        errors = generator.check(self.data, output)
        self.assertTrue(errors)

    def test_cli_check_exit_code(self):
        output = pathlib.Path(tempfile.mkdtemp()) / "90_rls.sql"
        self.addCleanup(output.unlink, missing_ok=True)
        output.write_text(generator.generate(self.data), encoding="utf-8")

        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, generator.main(
                ["--classification", str(CLASSIFICATION), "--output", str(output), "--check"]))

        output.write_text("-- drifted\n", encoding="utf-8")
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(1, generator.main(
                ["--classification", str(CLASSIFICATION), "--output", str(output), "--check"]))


if __name__ == "__main__":
    unittest.main()