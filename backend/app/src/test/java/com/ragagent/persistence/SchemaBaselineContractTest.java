package com.ragagent.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.arch.SourceRoots;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * 新 V1 基线结构契约：对真实 PostgreSQL 的 catalog 做结构性断言。
 *
 * <p>测试对象是<b>已完整迁移的数据库</b>（{@link PostgresTenantIsolationInfra} 负责
 * 干净容器 + migrations/versioned 全量，当前 V1~V6）。它不验证业务行为，只回答三个问题：</p>
 * <ol>
 *   <li>56 张表的代理键是否统一为 {@code bigint} 且无数据库默认值；</li>
 *   <li>租户列、时间列、软删列与部分唯一索引是否统一；</li>
 *   <li>RLS 是否 56 张表全部启用/强制，策略名是否与租户分类一致；</li>
 *   <li>所有字符串 {@code *_id} 引用是否都在 {@code schema-exceptions.json} 登记。</li>
 * </ol>
 *
 * <p><b>跳过语义</b>：{@code RAGAGENT_PG_IT=true} 才执行（需要 Docker 与部署同款镜像）；
 * 未设时 JUnit 记为 skipped，不把缺 Docker 静默算进「通过」。</p>
 */
@EnabledIfEnvironmentVariable(named = "RAGAGENT_PG_IT", matches = "true")
class SchemaBaselineContractTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 方案 §2.1 的物理表数 + V3 的 5 张 JobRunr 系统表 + V4 的 job_outbox；{@code flyway_schema_history} 不计入。 */
    private static final int APP_TABLE_COUNT = 62;

    /** V11 把 5 张无租户列的表补齐后，含 {@code tenant_id} 的表为 53 张（方案 §2.1 的 48 为 V11 前口径）。 */
    private static final int TENANT_TABLE_COUNT = 54;

    /** 允许 {@code tenant_id IS NULL} 的平台内置语义表。 */
    private static final Set<String> NULLABLE_TENANT_TABLES =
            Set.of("skills", "tenant_api_keys", "users");

    /** 无 {@code tenant_id} 的表：认证系统通道、公共护照、全局设置、租户自身、JobRunr 系统表。 */
    private static final Set<String> TABLES_WITHOUT_TENANT =
            Set.of("passports", "system_settings", "tenants",
                    "jobrunr_migrations", "jobrunr_jobs", "jobrunr_recurring_jobs",
                    "jobrunr_backgroundjobservers", "jobrunr_metadata");

    private SchemaBaselineContractTest() {
    }

    @BeforeAll
    static void startDatabase() {
        PostgresTenantIsolationInfra.start();
    }

    @Test
    @DisplayName("新 V1 结构契约：表/主键/租户/时间/软删/RLS/引用列")
    void matchesBaselineContract() throws Exception {
        JsonNode exceptions = readRepoJson("scripts/baselines/schema-exceptions.json");
        JsonNode classification = readRepoJson("scripts/baselines/tenant-table-classification.json");
        Inspection inspection = inspect(exceptions, classification);
        System.out.println(inspection.summary());
        assertThat(inspection.findings())
                .as("schema baseline mismatches %s", inspection.counts())
                .isEmpty();
    }

    private static Inspection inspect(JsonNode exceptions, JsonNode classification)
            throws SQLException, IOException {
        List<String> findings = new ArrayList<>();
        Map<String, Integer> counts = new LinkedHashMap<>();

        Set<String> compositeTables = stringSet(exceptions.path("compositeKeyTables"));
        Set<String> systemTables = new LinkedHashSet<>();
        for (JsonNode table : classification.path("tables")) {
            if ("S".equals(table.path("class").asText())) {
                systemTables.add(table.path("table").asText());
            }
        }
        Set<String> softDeleteTables = stringSet(exceptions.path("softDeleteTables"));
        Map<String, Set<String>> publicReferences = publicReferences(exceptions);

        try (Connection connection = PostgresTenantIsolationInfra.adminConnection(
                PostgresTenantIsolationInfra.start())) {
            Map<String, Set<String>> columns = new TreeMap<>();
            Map<String, Column> columnIndex = new TreeMap<>();
            loadColumns(connection, columns, columnIndex);

            Set<String> tables = new LinkedHashSet<>(columns.keySet());
            checkTables(tables, classification, findings, counts);
            checkIds(tables, compositeTables, columns, connection, findings, counts, systemTables);
            checkTenantColumns(tables, columnIndex, findings, counts);
            checkModelsCode(tables, columnIndex, connection, findings, counts);
            checkTimestamps(columnIndex, findings, counts, systemTables);
            checkSoftDelete(tables, softDeleteTables, columnIndex, connection, findings, counts);
            checkRls(tables, connection, findings, counts, systemTables);
            checkPolicies(classification, connection, findings, counts);
            checkReferences(columnIndex, publicReferences, findings, counts);
            checkSequencesAndDefaults(columnIndex, exceptions, findings, counts);
        }
        return new Inspection(List.copyOf(findings), Map.copyOf(counts));
    }

    // ── 表清单 ─────────────────────────────────────────────────────────────

    private static void checkTables(Set<String> tables, JsonNode classification,
                                    List<String> findings, Map<String, Integer> counts) {
        if (tables.size() != APP_TABLE_COUNT) {
            finding(findings, counts, "tableCount",
                    "应用表应为 " + APP_TABLE_COUNT + " 张，实际 " + tables.size() + " 张: " + tables);
        }
        Set<String> classified = new LinkedHashSet<>();
        for (JsonNode table : classification.path("tables")) {
            classified.add(table.path("table").asText());
        }
        Set<String> missing = difference(classified, tables);
        Set<String> extra = difference(tables, classified);
        if (!missing.isEmpty()) {
            finding(findings, counts, "tableCount", "分类 JSON 中的表在库中缺失: " + missing);
        }
        if (!extra.isEmpty()) {
            finding(findings, counts, "tableCount", "库中存在分类 JSON 未登记的表: " + extra);
        }
    }

    // ── 主键 ───────────────────────────────────────────────────────────────

    private static void checkIds(Set<String> tables, Set<String> compositeTables,
                                 Map<String, Set<String>> columns, Connection connection,
                                 List<String> findings, Map<String, Integer> counts,
                                 Set<String> systemTables) throws SQLException {
        Map<String, List<String>> primaryKeys = primaryKeys(connection);
        for (String table : tables) {
            if (compositeTables.contains(table) || systemTables.contains(table)) {
                continue;
            }
            Set<String> columnNames = columns.getOrDefault(table, Set.of());
            if (!columnNames.contains("id")) {
                finding(findings, counts, "idMissing", table + " 缺少代理键 id");
                continue;
            }
            Column id = column(connection, table, "id");
            if (!"bigint".equals(id.dataType())) {
                finding(findings, counts, "idType",
                        table + ".id 应为 bigint，实际 " + id.dataType());
            }
            if (id.defaultValue() != null || id.identity()) {
                finding(findings, counts, "idDefault",
                        table + ".id 不应有数据库默认值/identity，实际 default="
                                + id.defaultValue() + ", identity=" + id.identity());
            }
            List<String> pk = primaryKeys.getOrDefault(table, List.of());
            if (!pk.equals(List.of("id"))) {
                finding(findings, counts, "idPrimaryKey",
                        table + " 主键应为 (id)，实际 " + pk);
            }
        }
        for (String table : compositeTables) {
            if (!tables.contains(table)) {
                finding(findings, counts, "compositeKeyTable", "复合键表缺失: " + table);
                continue;
            }
            if (columns.get(table).contains("id")) {
                finding(findings, counts, "compositeKeyTable",
                        table + " 为复合键表，不应再有代理键 id");
            }
        }
    }

    // ── 租户列 ─────────────────────────────────────────────────────────────

    private static void checkTenantColumns(Set<String> tables, Map<String, Column> columnIndex,
                                           List<String> findings, Map<String, Integer> counts) {
        int tenantTables = 0;
        Set<String> nullable = new LinkedHashSet<>();
        Set<String> without = new LinkedHashSet<>();
        for (String table : tables) {
            Column tenant = columnIndex.get(table + ".tenant_id");
            if (tenant == null) {
                without.add(table);
                continue;
            }
            tenantTables++;
            if (!"bigint".equals(tenant.dataType())) {
                finding(findings, counts, "tenantType",
                        table + ".tenant_id 应为 bigint，实际 " + tenant.dataType());
            }
            if (!tenant.notNull()) {
                nullable.add(table);
            }
        }
        if (tenantTables != TENANT_TABLE_COUNT) {
            finding(findings, counts, "tenantCount",
                    "含 tenant_id 的表应为 " + TENANT_TABLE_COUNT + " 张，实际 " + tenantTables);
        }
        if (!nullable.equals(NULLABLE_TENANT_TABLES)) {
            finding(findings, counts, "tenantNullability",
                    "tenant_id 可空表应为 " + NULLABLE_TENANT_TABLES + "，实际 " + nullable);
        }
        if (!without.equals(TABLES_WITHOUT_TENANT)) {
            finding(findings, counts, "tenantPresence",
                    "无 tenant_id 的表应为 " + TABLES_WITHOUT_TENANT + "，实际 " + without);
        }
    }

    // ── models 自然键 ─────────────────────────────────────────────────────

    private static void checkModelsCode(Set<String> tables, Map<String, Column> columnIndex,
                                        Connection connection, List<String> findings,
                                        Map<String, Integer> counts) throws SQLException {
        if (!tables.contains("models")) {
            return;
        }
        Column code = columnIndex.get("models.code");
        if (code == null) {
            finding(findings, counts, "modelsCode", "models.code 不存在");
            return;
        }
        if (!"character varying".equals(code.dataType()) || !Integer.valueOf(64).equals(code.maxLength())) {
            finding(findings, counts, "modelsCode",
                    "models.code 应为 varchar(64)，实际 " + code.dataType()
                            + "(" + code.maxLength() + ")");
        }
        if (!code.notNull()) {
            finding(findings, counts, "modelsCode", "models.code 应为 NOT NULL");
        }
        boolean unique = false;
        for (Index index : indexes(connection).getOrDefault("models", List.of())) {
            String definition = normalize(index.definition());
            if (index.unique()
                    && definition.contains("(tenant_id, code)")
                    && definition.contains("deleted_at is null")) {
                unique = true;
                break;
            }
        }
        if (!unique) {
            finding(findings, counts, "modelsCode",
                    "models 缺少 (tenant_id, code) 的部分唯一索引 WHERE deleted_at IS NULL");
        }
    }

    // ── 时间列 ─────────────────────────────────────────────────────────────

    private static void checkTimestamps(Map<String, Column> columnIndex,
                                        List<String> findings, Map<String, Integer> counts,
                                        Set<String> systemTables) {
        for (Column column : columnIndex.values()) {
            if (systemTables.contains(column.table())) {
                continue;
            }
            if ("timestamp without time zone".equals(column.dataType())) {
                finding(findings, counts, "timestamp",
                        column.table() + "." + column.name() + " 仍为 timestamp without time zone");
            }
        }
    }

    // ── 软删 ───────────────────────────────────────────────────────────────

    private static void checkSoftDelete(Set<String> tables, Set<String> softDeleteTables,
                                        Map<String, Column> columnIndex, Connection connection,
                                        List<String> findings, Map<String, Integer> counts)
            throws SQLException {
        Set<String> actualSoftDelete = new LinkedHashSet<>();
        for (String table : tables) {
            Column deletedAt = columnIndex.get(table + ".deleted_at");
            if (deletedAt != null) {
                actualSoftDelete.add(table);
                if (!"timestamp with time zone".equals(deletedAt.dataType())) {
                    finding(findings, counts, "softDeleteType",
                            table + ".deleted_at 应为 timestamptz，实际 " + deletedAt.dataType());
                }
            }
        }
        Set<String> missingColumn = difference(softDeleteTables, actualSoftDelete);
        Set<String> extraColumn = difference(actualSoftDelete, softDeleteTables);
        if (!missingColumn.isEmpty()) {
            finding(findings, counts, "softDeleteColumn",
                    "软删表缺少 deleted_at: " + missingColumn);
        }
        if (!extraColumn.isEmpty()) {
            finding(findings, counts, "softDeleteColumn",
                    "未登记的软删表存在 deleted_at: " + extraColumn);
        }
        Map<String, List<Index>> indexes = indexes(connection);
        for (String table : softDeleteTables) {
            for (Index index : indexes.getOrDefault(table, List.of())) {
                if (!index.unique() || index.primary()) {
                    continue;
                }
                if (!normalize(index.definition()).contains("deleted_at is null")) {
                    finding(findings, counts, "softDeleteUnique",
                            table + " 的唯一索引 " + index.name()
                                    + " 缺少 WHERE deleted_at IS NULL");
                }
            }
        }
    }

    // ── RLS 与策略 ─────────────────────────────────────────────────────────

    private static void checkRls(Set<String> tables, Connection connection,
                                 List<String> findings, Map<String, Integer> counts,
                                 Set<String> systemTables) throws SQLException {
        Map<String, boolean[]> flags = new TreeMap<>();
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("""
                     SELECT c.relname, c.relrowsecurity, c.relforcerowsecurity
                       FROM pg_class c
                       JOIN pg_namespace n ON n.oid = c.relnamespace
                      WHERE n.nspname = 'public' AND c.relkind = 'r'
                     """)) {
            while (rs.next()) {
                flags.put(rs.getString(1), new boolean[]{rs.getBoolean(2), rs.getBoolean(3)});
            }
        }
        for (String table : tables) {
            if (systemTables.contains(table)) {
                continue;
            }
            boolean[] f = flags.getOrDefault(table, new boolean[]{false, false});
            if (!f[0] || !f[1]) {
                finding(findings, counts, "rls",
                        table + " RLS 未同时 ENABLE/FORCE，实际 " + f[0] + "/" + f[1]);
            }
        }
    }

    private static void checkPolicies(JsonNode classification, Connection connection,
                                      List<String> findings, Map<String, Integer> counts)
            throws SQLException {
        Map<String, Set<String>> policies = new TreeMap<>();
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT tablename, policyname FROM pg_policies WHERE schemaname = 'public'")) {
            while (rs.next()) {
                policies.computeIfAbsent(rs.getString(1), k -> new LinkedHashSet<>())
                        .add(rs.getString(2));
            }
        }
        for (JsonNode table : classification.path("tables")) {
            String name = table.path("table").asText();
            if ("S".equals(table.path("class").asText())) {
                continue;
            }
            String expected = expectedPolicy(table.path("class").asText());
            if (expected == null) {
                finding(findings, counts, "policyClass",
                        name + " 的分类 " + table.path("class").asText() + " 未知");
                continue;
            }
            Set<String> actual = policies.getOrDefault(name, Set.of());
            if (!actual.equals(Set.of(expected.split("\\|")))) {
                finding(findings, counts, "policy",
                        name + " 策略应为 " + expected + "，实际 " + actual);
            }
        }
    }

    private static String expectedPolicy(String classification) {
        return switch (classification) {
            case "A", "C" -> "tenant_isolation";
            case "B" -> "tenant_directory_read|tenant_directory_insert|"
                    + "tenant_directory_update|tenant_directory_delete";
            case "D" -> "system_only";
            default -> null;
        };
    }

    // ── 引用列 ─────────────────────────────────────────────────────────────

    private static void checkReferences(Map<String, Column> columnIndex,
                                        Map<String, Set<String>> publicReferences,
                                        List<String> findings, Map<String, Integer> counts) {
        for (Map.Entry<String, Set<String>> entry : publicReferences.entrySet()) {
            for (String columnName : entry.getValue()) {
                Column column = columnIndex.get(entry.getKey() + "." + columnName);
                if (column == null) {
                    finding(findings, counts, "referenceMissing",
                            "例外清单登记的列不存在: " + entry.getKey() + "." + columnName);
                } else if (!column.dataType().startsWith("character")) {
                    finding(findings, counts, "referenceType",
                            "例外清单登记的列应为字符串: " + entry.getKey() + "." + columnName
                                    + "，实际 " + column.dataType());
                }
            }
        }
        for (Column column : columnIndex.values()) {
            if (!column.name().endsWith("_id") || "id".equals(column.name())
                    || "tenant_id".equals(column.name()) || "seq_id".equals(column.name())) {
                continue;
            }
            boolean registered = publicReferences
                    .getOrDefault(column.table(), Set.of())
                    .contains(column.name());
            if (!registered && !"bigint".equals(column.dataType())) {
                finding(findings, counts, "referenceType",
                        column.table() + "." + column.name()
                                + " 应改 bigint 或登记为例外，实际 " + column.dataType());
            }
        }
    }

    // ── 序列与默认值 ───────────────────────────────────────────────────────

    private static void checkSequencesAndDefaults(Map<String, Column> columnIndex,
                                                  JsonNode exceptions, List<String> findings,
                                                  Map<String, Integer> counts) {
        Set<String> sequences = new LinkedHashSet<>();
        for (JsonNode node : exceptions.path("sequenceColumns")) {
            sequences.add(node.path("table").asText() + "." + node.path("column").asText());
        }
        for (Column column : columnIndex.values()) {
            String key = column.table() + "." + column.name();
            String defaultValue = column.defaultValue() == null ? "" : column.defaultValue();
            if (defaultValue.contains("uuid_generate_v4")) {
                finding(findings, counts, "uuidDefault",
                        key + " 仍使用 uuid_generate_v4() 默认值");
            }
            if (defaultValue.contains("nextval(") && !sequences.contains(key)) {
                finding(findings, counts, "sequence",
                        key + " 存在未登记的 sequence 默认值: " + defaultValue);
            }
            if (sequences.contains(key) && !defaultValue.contains("nextval(")) {
                finding(findings, counts, "sequence",
                        key + " 应使用 sequence 默认值，实际 " + defaultValue);
            }
        }
    }

    // ── catalog 查询 ───────────────────────────────────────────────────────

    private static void loadColumns(Connection connection, Map<String, Set<String>> columns,
                                    Map<String, Column> columnIndex) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("""
                     SELECT table_name, column_name, data_type, character_maximum_length,
                            is_nullable, column_default, is_identity
                       FROM information_schema.columns
                      WHERE table_schema = 'public'
                        AND table_name <> 'flyway_schema_history'
                        AND table_name IN (
                            SELECT table_name FROM information_schema.tables
                             WHERE table_schema = 'public' AND table_type = 'BASE TABLE')
                      ORDER BY table_name, ordinal_position
                     """)) {
            while (rs.next()) {
                String table = rs.getString(1);
                Column column = new Column(
                        table,
                        rs.getString(2),
                        rs.getString(3),
                        (Integer) rs.getObject(4),
                        "NO".equals(rs.getString(5)),
                        rs.getString(6),
                        "YES".equals(rs.getString(7)));
                columns.computeIfAbsent(table, k -> new LinkedHashSet<>()).add(column.name());
                columnIndex.put(table + "." + column.name(), column);
            }
        }
    }

    private static Column column(Connection connection, String table, String name)
            throws SQLException {
        try (var ps = connection.prepareStatement("""
                SELECT data_type, character_maximum_length, is_nullable, column_default, is_identity
                  FROM information_schema.columns
                 WHERE table_schema = 'public' AND table_name = ? AND column_name = ?
                """)) {
            ps.setString(1, table);
            ps.setString(2, name);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                return new Column(table, name, rs.getString(1), (Integer) rs.getObject(2),
                        "NO".equals(rs.getString(3)), rs.getString(4),
                        "YES".equals(rs.getString(5)));
            }
        }
    }

    private static Map<String, List<String>> primaryKeys(Connection connection) throws SQLException {
        Map<String, List<String>> primaryKeys = new TreeMap<>();
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("""
                     SELECT c.relname, a.attname
                       FROM pg_constraint con
                       JOIN pg_class c ON c.oid = con.conrelid
                       JOIN pg_namespace n ON n.oid = c.relnamespace
                       JOIN pg_attribute a ON a.attrelid = c.oid AND a.attnum = ANY (con.conkey)
                      WHERE con.contype = 'p' AND n.nspname = 'public'
                      ORDER BY c.relname, array_position(con.conkey, a.attnum)
                     """)) {
            while (rs.next()) {
                primaryKeys.computeIfAbsent(rs.getString(1), k -> new ArrayList<>())
                        .add(rs.getString(2));
            }
        }
        return primaryKeys;
    }

    private static Map<String, List<Index>> indexes(Connection connection) throws SQLException {
        Map<String, List<Index>> indexes = new TreeMap<>();
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("""
                     SELECT c.relname, i.relname, pg_get_indexdef(i.oid), idx.indisunique, idx.indisprimary
                       FROM pg_index idx
                       JOIN pg_class i ON i.oid = idx.indexrelid
                       JOIN pg_class c ON c.oid = idx.indrelid
                       JOIN pg_namespace n ON n.oid = c.relnamespace
                      WHERE n.nspname = 'public'
                      ORDER BY c.relname, i.relname
                     """)) {
            while (rs.next()) {
                indexes.computeIfAbsent(rs.getString(1), k -> new ArrayList<>())
                        .add(new Index(rs.getString(2), rs.getString(3),
                                rs.getBoolean(4), rs.getBoolean(5)));
            }
        }
        return indexes;
    }

    // ── JSON 与工具 ────────────────────────────────────────────────────────

    private static JsonNode readRepoJson(String relativePath) throws IOException {
        Path path = SourceRoots.repoRoot().resolve(relativePath);
        return MAPPER.readTree(Files.readString(path));
    }

    private static Set<String> stringSet(JsonNode array) {
        Set<String> set = new LinkedHashSet<>();
        for (JsonNode node : array) {
            set.add(node.asText());
        }
        return set;
    }

    private static Map<String, Set<String>> publicReferences(JsonNode exceptions) {
        Map<String, Set<String>> references = new TreeMap<>();
        for (JsonNode node : exceptions.path("publicReferenceColumns")) {
            references.computeIfAbsent(node.path("table").asText(), k -> new LinkedHashSet<>())
                    .add(node.path("column").asText());
        }
        return references;
    }

    private static Set<String> difference(Set<String> left, Set<String> right) {
        Set<String> result = new LinkedHashSet<>(left);
        result.removeAll(right);
        return result;
    }

    private static String normalize(String sql) {
        return sql.toLowerCase().replaceAll("\\s+", " ").trim();
    }

    private static void finding(List<String> findings, Map<String, Integer> counts,
                                String category, String message) {
        findings.add("[" + category + "] " + message);
        counts.merge(category, 1, Integer::sum);
    }

    private record Column(String table, String name, String dataType, Integer maxLength,
                          boolean notNull, String defaultValue, boolean identity) {
    }

    private record Index(String name, String definition, boolean unique, boolean primary) {
    }

    private record Inspection(List<String> findings, Map<String, Integer> counts) {

        String summary() {
            int total = counts.values().stream().mapToInt(Integer::intValue).sum();
            StringBuilder out = new StringBuilder("schema baseline mismatches: total=")
                    .append(total).append(' ').append(counts);
            for (int i = 0; i < Math.min(findings.size(), 40); i++) {
                out.append(System.lineSeparator()).append("  ").append(findings.get(i));
            }
            if (findings.size() > 40) {
                out.append(System.lineSeparator())
                        .append("  ... 其余 ").append(findings.size() - 40).append(" 条见断言输出");
            }
            return out.toString();
        }
    }
}
