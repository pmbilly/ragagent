package com.ragagent.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.arch.SourceRoots;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * V1 分域 DDL 片段的真实 PostgreSQL 验证基座。
 *
 * <p>每个片段在自己的干净 {@code public} schema 上执行，再用 catalog 断言表/列类型。
 * 片段来自 {@code migrations/schema/*.sql}——组装后的 V1 与片段必须逐字一致，
 * 因此这里验证的是最终 V1 的组成部分，而不是另一份手写副本。</p>
 *
 * <p><b>为什么不复用迁移库</b>：本测试会 {@code DROP SCHEMA public CASCADE}；
 * 若直接清迁移库，同 JVM 后续的隔离测试会看到空库。因此在共享容器里建一个
 * 独立数据库 {@code ragagent_fragment_it}，每个用例前重建它的 public schema。</p>
 *
 * <p><b>跳过语义</b>：{@code RAGAGENT_PG_IT=true} 才执行（需要 Docker 与部署同款镜像）。</p>
 */
@EnabledIfEnvironmentVariable(named = "RAGAGENT_PG_IT", matches = "true")
class SchemaFragmentIT {

    private static final String FRAGMENT_DB = "ragagent_fragment_it";

    private static PostgreSQLContainer<?> pg;
    private static String jdbcUrl;

    @BeforeAll
    static void createFragmentDatabase() throws SQLException {
        pg = PostgresTenantIsolationInfra.start();
        try (Connection admin = PostgresTenantIsolationInfra.adminConnection(pg);
             Statement statement = admin.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS " + FRAGMENT_DB + " WITH (FORCE)");
            statement.execute("CREATE DATABASE " + FRAGMENT_DB);
        }
        jdbcUrl = "jdbc:postgresql://" + pg.getHost() + ":" + pg.getMappedPort(5432)
                + "/" + FRAGMENT_DB;
    }

    @BeforeEach
    void resetSchema() throws SQLException {
        try (Connection connection = connection();
             Statement statement = connection.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS public CASCADE");
            statement.execute("CREATE SCHEMA public");
        }
    }

    @Test
    @DisplayName("fragment 基座：重建 public schema 后无应用表")
    void schemaCanBeRebuilt() {
        assertThat(tableNames()).isEmpty();
    }

    // ── 片段执行 ───────────────────────────────────────────────────────────

    /** 应用扩展片段 + 指定域片段；片段按入参顺序执行。 */
    static void applyFragments(String... fragments) {
        apply("00_extensions.sql");
        for (String fragment : fragments) {
            apply(fragment);
        }
    }

    private static void apply(String fragment) {
        Path path = SourceRoots.repoRoot().resolve("migrations").resolve("schema").resolve(fragment);
        try {
            String sql = Files.readString(path);
            try (Connection connection = connection();
                 Statement statement = connection.createStatement()) {
                statement.execute(sql);
            }
        } catch (IOException e) {
            throw new IllegalStateException("读取 fragment 失败: " + path, e);
        } catch (SQLException e) {
            throw new IllegalStateException("执行 fragment 失败: " + path, e);
        }
    }

    // ── catalog 断言工具（Task 2~5 的片段用例共用） ─────────────────────────

    static List<String> tableNames() {
        return query("""
                SELECT table_name FROM information_schema.tables
                 WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
                 ORDER BY table_name
                """).stream().map(row -> (String) row.get("table_name")).toList();
    }

    static boolean tableExists(String table) {
        return tableNames().contains(table);
    }

    /** 列元数据；列不存在返回 {@code null}。 */
    static Column column(String table, String column) {
        List<Map<String, Object>> rows = query("""
                SELECT data_type, character_maximum_length, is_nullable, column_default
                  FROM information_schema.columns
                 WHERE table_schema = 'public' AND table_name = ? AND column_name = ?
                """, table, column);
        if (rows.isEmpty()) {
            return null;
        }
        Map<String, Object> row = rows.get(0);
        return new Column(
                (String) row.get("data_type"),
                (Integer) row.get("character_maximum_length"),
                "YES".equals(row.get("is_nullable")),
                (String) row.get("column_default"));
    }

    static List<String> primaryKey(String table) {
        return query("""
                SELECT a.attname
                  FROM pg_constraint con
                  JOIN pg_class c ON c.oid = con.conrelid
                  JOIN pg_namespace n ON n.oid = c.relnamespace
                  JOIN pg_attribute a ON a.attrelid = c.oid AND a.attnum = ANY (con.conkey)
                 WHERE con.contype = 'p' AND n.nspname = 'public' AND c.relname = ?
                 ORDER BY array_position(con.conkey, a.attnum)
                """, table).stream().map(row -> (String) row.get("attname")).toList();
    }

    static List<String> indexDefinitions(String table) {
        return query("""
                SELECT pg_get_indexdef(i.oid) AS definition
                  FROM pg_index idx
                  JOIN pg_class i ON i.oid = idx.indexrelid
                  JOIN pg_class c ON c.oid = idx.indrelid
                  JOIN pg_namespace n ON n.oid = c.relnamespace
                 WHERE n.nspname = 'public' AND c.relname = ?
                 ORDER BY i.relname
                """, table).stream().map(row -> (String) row.get("definition")).toList();
    }

    private static List<Map<String, Object>> query(String sql, Object... params) {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                statement.setObject(i + 1, params[i]);
            }
            try (ResultSet rs = statement.executeQuery()) {
                ResultSetMetaData meta = rs.getMetaData();
                List<Map<String, Object>> rows = new ArrayList<>();
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int i = 1; i <= meta.getColumnCount(); i++) {
                        row.put(meta.getColumnLabel(i), rs.getObject(i));
                    }
                    rows.add(row);
                }
                return rows;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("查询失败: " + sql, e);
        }
    }

    private static Connection connection() throws SQLException {
        return DriverManager.getConnection(jdbcUrl,
                PostgresTenantIsolationInfra.ADMIN_USER,
                PostgresTenantIsolationInfra.ADMIN_PASSWORD);
    }

    record Column(String dataType, Integer maxLength, boolean nullable, String defaultValue) {
    }
}
