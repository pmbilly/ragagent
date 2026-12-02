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

    @Test
    @DisplayName("基础域：10 表、bigint 代理键、timestamptz、无 uuid/sequence 默认")
    void foundationFragmentMatchesContract() {
        applyFragments("10_foundation.sql");

        assertThat(tableNames()).contains(
                "tenants", "users", "auth_tokens", "tenant_members", "tenant_invitations",
                "tenant_api_keys", "system_settings", "audit_logs", "passports", "customers");
        for (String table : List.of("tenants", "users", "auth_tokens", "tenant_members",
                "tenant_invitations", "tenant_api_keys", "system_settings", "audit_logs",
                "passports", "customers")) {
            Column id = column(table, "id");
            assertThat(id).as(table + ".id").isNotNull();
            assertThat(id.dataType()).as(table + ".id").isEqualTo("bigint");
            assertThat(id.defaultValue()).as(table + ".id default").isNull();
            assertThat(primaryKey(table)).as(table + " PK").containsExactly("id");
            for (TableColumn column : columns(table)) {
                assertThat(column.dataType())
                        .as(table + "." + column.name())
                        .isNotEqualTo("timestamp without time zone");
                assertThat(column.defaultValue() == null ? "" : column.defaultValue())
                        .as(table + "." + column.name() + " default")
                        .doesNotContain("uuid_generate_v4")
                        .doesNotContain("nextval(");
            }
        }
        assertThat(column("users", "tenant_id").dataType()).isEqualTo("bigint");
        assertThat(column("users", "tenant_id").nullable()).isTrue();
        assertThat(column("tenant_invitations", "invitee_user_id").dataType()).isEqualTo("bigint");
        assertThat(column("tenant_invitations", "invitee_user_id").nullable()).isTrue();
        assertThat(column("system_settings", "last_modified_by").dataType()).isEqualTo("bigint");
        assertThat(column("system_settings", "last_modified_by").nullable()).isTrue();
        assertThat(column("customers", "passport_id").dataType()).isEqualTo("bigint");

        assertThat(indexDefinitions("users"))
                .anyMatch(index -> index.contains("UNIQUE") && index.contains("deleted_at IS NULL"));
        assertThat(indexDefinitions("customers"))
                .anyMatch(index -> index.contains("UNIQUE") && index.contains("deleted_at IS NULL"));
        assertThat(indexDefinitions("passports"))
                .anyMatch(index -> index.contains("UNIQUE") && index.contains("deleted_at IS NULL"));
    }

    @Test
    @DisplayName("知识域：16 表、对象引用 bigint、显示序列保留、软删唯一索引部分化")
    void knowledgeFragmentMatchesContract() {
        applyFragments("20_knowledge.sql");

        assertThat(tableNames()).contains(
                "knowledge_bases", "knowledges", "chunks", "chunk_revisions", "embeddings",
                "knowledge_tags", "knowledge_tag_relations", "knowledge_processing_spans",
                "resources", "resource_bindings", "resource_access_grants", "temporary_documents",
                "wiki_pages", "wiki_page_revisions", "wiki_folders", "wiki_page_issues");
        for (String table : List.of("knowledge_bases", "knowledges", "chunks", "chunk_revisions",
                "embeddings", "knowledge_tags", "knowledge_processing_spans", "resources",
                "resource_bindings", "resource_access_grants", "temporary_documents",
                "wiki_pages", "wiki_page_revisions", "wiki_folders", "wiki_page_issues")) {
            Column id = column(table, "id");
            assertThat(id).as(table + ".id").isNotNull();
            assertThat(id.dataType()).as(table + ".id").isEqualTo("bigint");
            assertThat(id.defaultValue()).as(table + ".id default").isNull();
            assertThat(primaryKey(table)).as(table + " PK").containsExactly("id");
        }
        assertThat(primaryKey("knowledge_tag_relations"))
                .containsExactly("knowledge_id", "tag_id");
        for (String table : List.of("knowledge_bases", "knowledges", "chunks", "chunk_revisions",
                "embeddings", "knowledge_tags", "knowledge_tag_relations",
                "knowledge_processing_spans", "resources", "resource_bindings",
                "resource_access_grants", "temporary_documents", "wiki_pages",
                "wiki_page_revisions", "wiki_folders", "wiki_page_issues")) {
            assertThat(column(table, "tenant_id").dataType())
                    .as(table + ".tenant_id").isEqualTo("bigint");
            for (TableColumn column : columns(table)) {
                assertThat(column.dataType())
                        .as(table + "." + column.name())
                        .isNotEqualTo("timestamp without time zone");
                assertThat(column.defaultValue() == null ? "" : column.defaultValue())
                        .as(table + "." + column.name() + " default")
                        .doesNotContain("uuid_generate_v4");
            }
        }
        assertThat(column("knowledge_bases", "embedding_model_id").dataType()).isEqualTo("bigint");
        assertThat(column("knowledge_bases", "summary_model_id").dataType()).isEqualTo("bigint");
        assertThat(column("knowledge_bases", "vector_store_id").dataType()).isEqualTo("bigint");
        assertThat(column("knowledge_bases", "storage_backend_id").dataType()).isEqualTo("bigint");
        assertThat(column("knowledge_bases", "creator_id").dataType()).isEqualTo("bigint");
        assertThat(column("knowledges", "embedding_model_id").dataType()).isEqualTo("bigint");
        assertThat(column("chunks", "parent_chunk_id").dataType()).isEqualTo("bigint");
        assertThat(column("chunks", "last_editor_id").dataType()).isEqualTo("bigint");
        assertThat(column("chunk_revisions", "editor_id").dataType()).isEqualTo("bigint");
        assertThat(column("embeddings", "chunk_id").dataType()).isEqualTo("bigint");
        assertThat(column("knowledge_processing_spans", "knowledge_id").dataType())
                .isEqualTo("bigint");
        assertThat(column("temporary_documents", "session_id").dataType()).isEqualTo("bigint");
        assertThat(column("wiki_pages", "folder_id").dataType()).isEqualTo("bigint");
        assertThat(column("wiki_folders", "parent_id").dataType()).isEqualTo("bigint");
        assertThat(column("wiki_page_revisions", "page_id").dataType()).isEqualTo("bigint");
        assertThat(column("wiki_page_revisions", "editor_id").dataType()).isEqualTo("bigint");
        assertThat(column("chunks", "seq_id").defaultValue()).contains("nextval(");
        assertThat(column("knowledge_tags", "seq_id").defaultValue()).contains("nextval(");
        assertThat(column("knowledge_processing_spans", "span_id").dataType())
                .startsWith("character");
        assertThat(column("embeddings", "source_id").dataType()).startsWith("character");
        assertThat(column("resource_bindings", "owner_id").dataType()).startsWith("character");
        assertThat(column("wiki_page_issues", "reported_by").dataType()).startsWith("character");
        assertThat(indexDefinitions("embeddings"))
                .anyMatch(index -> index.contains("pgroonga"));
        for (String table : List.of("chunks", "knowledge_tags", "resources", "wiki_pages",
                "wiki_folders")) {
            assertThat(indexDefinitions(table)).as(table + " 软删唯一索引")
                    .anyMatch(index -> index.contains("UNIQUE") && index.contains("deleted_at IS NULL"));
        }
    }

    @Test
    @DisplayName("会话/Agent/渠道：9 表、对象引用 bigint、公共主体键保持字符串")
    void sessionFragmentMatchesContract() {
        applyFragments("10_foundation.sql", "30_session_agent_channel.sql");

        assertThat(tableNames()).contains(
                "sessions", "messages", "message_suggestion_sets", "message_suggestion_events",
                "custom_agents", "skills", "embed_channels", "im_channels", "im_channel_sessions");
        for (String table : List.of("sessions", "messages", "message_suggestion_sets",
                "message_suggestion_events", "custom_agents", "skills", "embed_channels",
                "im_channels", "im_channel_sessions")) {
            Column id = column(table, "id");
            assertThat(id).as(table + ".id").isNotNull();
            assertThat(id.dataType()).as(table + ".id").isEqualTo("bigint");
            assertThat(id.defaultValue()).as(table + ".id default").isNull();
            assertThat(primaryKey(table)).as(table + " PK").containsExactly("id");
            assertThat(column(table, "tenant_id").dataType())
                    .as(table + ".tenant_id").isEqualTo("bigint");
            for (TableColumn column : columns(table)) {
                assertThat(column.dataType())
                        .as(table + "." + column.name())
                        .isNotEqualTo("timestamp without time zone");
                assertThat(column.defaultValue() == null ? "" : column.defaultValue())
                        .as(table + "." + column.name() + " default")
                        .doesNotContain("uuid_generate_v4")
                        .doesNotContain("nextval(");
            }
        }
        assertThat(column("skills", "tenant_id").nullable()).isTrue();
        assertThat(column("sessions", "knowledge_base_id").dataType()).isEqualTo("bigint");
        assertThat(column("sessions", "rerank_model_id").dataType()).isEqualTo("bigint");
        assertThat(column("sessions", "summary_model_id").dataType()).isEqualTo("bigint");
        assertThat(column("sessions", "customer_id").dataType()).isEqualTo("bigint");
        assertThat(column("messages", "session_id").dataType()).isEqualTo("bigint");
        assertThat(column("messages", "knowledge_id").dataType()).isEqualTo("bigint");
        assertThat(column("messages", "model_id").dataType()).isEqualTo("bigint");
        assertThat(column("messages", "agent_tenant_id").dataType()).isEqualTo("bigint");
        assertThat(column("message_suggestion_sets", "assistant_message_id").dataType())
                .isEqualTo("bigint");
        assertThat(column("message_suggestion_sets", "model_id").dataType()).isEqualTo("bigint");
        assertThat(column("message_suggestion_events", "suggestion_set_id").dataType())
                .isEqualTo("bigint");
        assertThat(column("im_channels", "knowledge_base_id").dataType()).isEqualTo("bigint");
        assertThat(column("im_channel_sessions", "session_id").dataType()).isEqualTo("bigint");
        assertThat(column("im_channel_sessions", "im_channel_id").dataType()).isEqualTo("bigint");
        for (String[] reference : List.of(
                new String[]{"sessions", "user_id"},
                new String[]{"sessions", "agent_id"},
                new String[]{"sessions", "embed_visitor_id"},
                new String[]{"messages", "request_id"},
                new String[]{"messages", "agent_id"},
                new String[]{"message_suggestion_sets", "agent_id"},
                new String[]{"embed_channels", "agent_id"},
                new String[]{"im_channels", "agent_id"},
                new String[]{"im_channel_sessions", "user_id"},
                new String[]{"im_channel_sessions", "chat_id"},
                new String[]{"im_channel_sessions", "thread_id"},
                new String[]{"im_channel_sessions", "agent_id"})) {
            assertThat(column(reference[0], reference[1]).dataType())
                    .as(reference[0] + "." + reference[1])
                    .startsWith("character");
        }
        assertThat(indexDefinitions("skills"))
                .anyMatch(index -> index.contains("COALESCE") && index.contains("deleted_at IS NULL"));
        for (String table : List.of("embed_channels", "im_channels", "im_channel_sessions")) {
            assertThat(indexDefinitions(table)).as(table + " 软删唯一索引")
                    .anyMatch(index -> index.contains("UNIQUE") && index.contains("deleted_at IS NULL"));
        }
    }

    @Test
    @DisplayName("MCP/数据源/存储：8 表、内部引用 bigint、外部 OAuth 身份保持字符串")
    void mcpFragmentMatchesContract() {
        applyFragments("40_mcp_datasource_storage.sql");

        assertThat(tableNames()).contains(
                "mcp_services", "mcp_metadata", "mcp_oauth_clients", "mcp_oauth_tokens",
                "mcp_tool_approvals", "data_sources", "sync_logs", "storage_backends");
        for (String table : List.of("mcp_services", "mcp_oauth_clients", "mcp_oauth_tokens",
                "mcp_tool_approvals", "data_sources", "sync_logs", "storage_backends")) {
            Column id = column(table, "id");
            assertThat(id).as(table + ".id").isNotNull();
            assertThat(id.dataType()).as(table + ".id").isEqualTo("bigint");
            assertThat(id.defaultValue()).as(table + ".id default").isNull();
            assertThat(primaryKey(table)).as(table + " PK").containsExactly("id");
        }
        assertThat(primaryKey("mcp_metadata"))
                .containsExactly("tenant_id", "service_id", "principal");
        for (String table : List.of("mcp_services", "mcp_metadata", "mcp_oauth_clients",
                "mcp_oauth_tokens", "mcp_tool_approvals", "data_sources", "sync_logs",
                "storage_backends")) {
            assertThat(column(table, "tenant_id").dataType())
                    .as(table + ".tenant_id").isEqualTo("bigint");
            for (TableColumn column : columns(table)) {
                assertThat(column.dataType())
                        .as(table + "." + column.name())
                        .isNotEqualTo("timestamp without time zone");
                assertThat(column.defaultValue() == null ? "" : column.defaultValue())
                        .as(table + "." + column.name() + " default")
                        .doesNotContain("uuid_generate_v4")
                        .doesNotContain("nextval(");
            }
        }
        assertThat(column("mcp_metadata", "service_id").dataType()).isEqualTo("bigint");
        assertThat(column("mcp_oauth_clients", "service_id").dataType()).isEqualTo("bigint");
        assertThat(column("mcp_oauth_tokens", "service_id").dataType()).isEqualTo("bigint");
        assertThat(column("mcp_tool_approvals", "service_id").dataType()).isEqualTo("bigint");
        assertThat(column("mcp_oauth_clients", "client_id").dataType()).startsWith("character");
        assertThat(column("mcp_oauth_tokens", "user_id").dataType()).startsWith("character");
        assertThat(column("mcp_oauth_tokens", "principal_id").dataType()).startsWith("character");
        assertThat(column("mcp_oauth_tokens", "refresh_lease_id").dataType()).startsWith("character");
        assertThat(column("data_sources", "knowledge_base_id").dataType()).isEqualTo("bigint");
        assertThat(column("sync_logs", "data_source_id").dataType()).isEqualTo("bigint");
        assertThat(indexDefinitions("storage_backends")).as("storage_backends 软删唯一索引")
                .anyMatch(index -> index.contains("UNIQUE") && index.contains("deleted_at IS NULL"));
    }

    @Test
    @DisplayName("记忆/收藏/任务：复合主键保留、内部引用 bigint、subject_id 保持字符串")
    void memoryFragmentMatchesContract() {
        applyFragments("50_memory_favorite_task.sql");

        assertThat(tableNames()).contains(
                "memory_subjects", "memory_items", "memory_item_embeddings",
                "memory_doc_affinity", "memory_tombstones", "memory_topic_stats",
                "memory_extraction_sessions", "user_kb_pins", "user_resource_favorites",
                "task_pending_ops", "task_dead_letters");
        for (String table : List.of("memory_subjects", "memory_items", "memory_doc_affinity",
                "memory_tombstones", "memory_topic_stats", "task_pending_ops",
                "task_dead_letters")) {
            Column id = column(table, "id");
            assertThat(id).as(table + ".id").isNotNull();
            assertThat(id.dataType()).as(table + ".id").isEqualTo("bigint");
            assertThat(id.defaultValue()).as(table + ".id default").isNull();
            assertThat(primaryKey(table)).as(table + " PK").containsExactly("id");
        }
        assertThat(primaryKey("memory_item_embeddings")).containsExactly("item_id");
        assertThat(primaryKey("memory_extraction_sessions"))
                .containsExactly("tenant_id", "subject_id", "session_id");
        assertThat(primaryKey("user_kb_pins"))
                .containsExactly("tenant_id", "user_id", "knowledge_base_id");
        assertThat(primaryKey("user_resource_favorites"))
                .containsExactly("user_id", "tenant_id", "resource_type", "resource_id");
        for (String table : List.of("memory_subjects", "memory_items", "memory_item_embeddings",
                "memory_doc_affinity", "memory_tombstones", "memory_topic_stats",
                "memory_extraction_sessions", "user_kb_pins", "user_resource_favorites",
                "task_pending_ops", "task_dead_letters")) {
            assertThat(column(table, "tenant_id").dataType())
                    .as(table + ".tenant_id").isEqualTo("bigint");
            for (TableColumn column : columns(table)) {
                assertThat(column.dataType())
                        .as(table + "." + column.name())
                        .isNotEqualTo("timestamp without time zone");
                assertThat(column.defaultValue() == null ? "" : column.defaultValue())
                        .as(table + "." + column.name() + " default")
                        .doesNotContain("uuid_generate_v4")
                        .doesNotContain("nextval(");
            }
        }
        assertThat(column("memory_item_embeddings", "item_id").dataType()).isEqualTo("bigint");
        assertThat(column("memory_item_embeddings", "model_id").dataType()).isEqualTo("bigint");
        assertThat(column("memory_items", "source_session_id").dataType()).isEqualTo("bigint");
        assertThat(column("memory_items", "source_message_id").dataType()).isEqualTo("bigint");
        assertThat(column("memory_items", "superseded_by").dataType()).isEqualTo("bigint");
        assertThat(column("memory_items", "replaces_id").dataType()).isEqualTo("bigint");
        assertThat(column("memory_extraction_sessions", "session_id").dataType()).isEqualTo("bigint");
        assertThat(column("memory_extraction_sessions", "cursor_id").dataType()).isEqualTo("bigint");
        assertThat(column("memory_extraction_sessions", "failed_from_id").dataType())
                .isEqualTo("bigint");
        assertThat(column("user_kb_pins", "knowledge_base_id").dataType()).isEqualTo("bigint");
        assertThat(column("user_resource_favorites", "resource_id").dataType()).isEqualTo("bigint");
        assertThat(column("memory_subjects", "subject_id").dataType()).startsWith("character");
        assertThat(column("memory_items", "subject_id").dataType()).startsWith("character");
        assertThat(column("user_kb_pins", "user_id").dataType()).startsWith("character");
    }

    @Test
    @DisplayName("模型/向量库/网页搜索：models.code 自然键、bigint 主键、timestamptz")
    void modelFragmentMatchesContract() {
        applyFragments("60_model_vectorstore_websearch.sql");

        assertThat(tableNames()).contains("models", "vector_stores", "web_search_providers");
        for (String table : List.of("models", "vector_stores", "web_search_providers")) {
            Column id = column(table, "id");
            assertThat(id).as(table + ".id").isNotNull();
            assertThat(id.dataType()).as(table + ".id").isEqualTo("bigint");
            assertThat(id.defaultValue()).as(table + ".id default").isNull();
            assertThat(primaryKey(table)).as(table + " PK").containsExactly("id");
            for (TableColumn column : columns(table)) {
                assertThat(column.dataType())
                        .as(table + "." + column.name())
                        .isNotEqualTo("timestamp without time zone");
                assertThat(column.defaultValue() == null ? "" : column.defaultValue())
                        .as(table + "." + column.name() + " default")
                        .doesNotContain("uuid_generate_v4");
            }
        }
        assertThat(column("models", "code").dataType()).isEqualTo("character varying");
        assertThat(column("models", "code").maxLength()).isEqualTo(64);
        assertThat(column("models", "code").nullable()).isFalse();
        assertThat(indexDefinitions("models")).anyMatch(index ->
                index.contains("UNIQUE")
                        && index.contains("(tenant_id, code)")
                        && index.contains("deleted_at IS NULL"));
        for (String table : List.of("models", "vector_stores")) {
            assertThat(indexDefinitions(table)).as(table + " 软删唯一索引")
                    .anyMatch(index -> index.contains("UNIQUE") && index.contains("deleted_at IS NULL"));
        }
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
        List<TableColumn> columns = columns(table);
        for (TableColumn candidate : columns) {
            if (candidate.name().equals(column)) {
                return new Column(candidate.dataType(), candidate.maxLength(),
                        candidate.nullable(), candidate.defaultValue());
            }
        }
        return null;
    }

    /** 一张表的全部列，按 ordinal_position 排序。 */
    static List<TableColumn> columns(String table) {
        return query("""
                SELECT column_name, data_type, character_maximum_length,
                       is_nullable, column_default
                  FROM information_schema.columns
                 WHERE table_schema = 'public' AND table_name = ?
                 ORDER BY ordinal_position
                """, table).stream().map(row -> new TableColumn(
                        (String) row.get("column_name"),
                        (String) row.get("data_type"),
                        (Integer) row.get("character_maximum_length"),
                        "YES".equals(row.get("is_nullable")),
                        (String) row.get("column_default"))).toList();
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

    record TableColumn(String name, String dataType, Integer maxLength, boolean nullable,
                       String defaultValue) {
    }
}
