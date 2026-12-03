package com.ragagent.arch;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A/C 类业务 SQL 不手写 {@code tenant_id}；B 类共享目录、D 类系统通道、engine 索引谓词与
 * 登记的系统维护是唯一例外。
 *
 * <p>覆盖面：注解 SQL（逐语句）、Repository 里的 Wrapper/Java SQL（逐文件计数）、
 * A7 白名单 JDBC 类（逐文件计数）、XML Mapper（Task 1 起逐语句）。</p>
 *
 * <p>{@code approvedStatements} 只放逐条审查过的例外；其余全部在 {@code legacyStatements}，
 * 按域清理。新增例外必须回到架构评审，不能由实施 Agent 自行登记。</p>
 */
class TenantConditionManifestTest {

    private static final Pattern TENANT_ID = Pattern.compile("\\btenant_id\\b", Pattern.CASE_INSENSITIVE);

    /**
     * XML 侧只看「谓词」：列清单里的 tenant_id（SELECT/INSERT 列）不是手写隔离条件。
     * 形如 {@code tenant_id = ?}、{@code tenant_id IS NULL}、{@code WHERE/AND/OR tenant_id}。
     */
    private static final Pattern TENANT_CONDITION = Pattern.compile(
            "(?is)\\btenant_id\\s*(?:=|!=|<>|<=?|>=?|\\bIS\\b|\\bIN\\b|\\bNOT\\s+IN\\b)"
                    + "|\\b(?:AND|OR|WHERE)\\s+(?:[a-z_][a-z0-9_]*\\.)?tenant_id\\b");

    private static final Pattern LAMBDA_TENANT = Pattern.compile("::getTenantId\\b");

    private static final Set<String> APPROVED_CLASSES = Set.of("B-shared", "D-system", "engine-index", "system-maintenance");

    @Test
    @DisplayName("注解 SQL 的手写租户条件 = 批准例外 + 存量基线（双向）")
    void annotationTenantConditionsMatchManifest() {
        JsonNode manifest = DataAccessManifests.readJson(DataAccessManifests.TENANT_JSON);
        Set<String> approved = new TreeSet<>();
        Set<String> legacy = new TreeSet<>();
        for (JsonNode entry : manifest.path("approvedStatements")) {
            approved.add(entry.path("id").asText());
        }
        for (JsonNode entry : manifest.path("legacyStatements")) {
            legacy.add(entry.asText());
        }

        Set<String> actual = new TreeSet<>();
        for (DataAccessManifests.AnnotatedStatement statement : DataAccessManifests.annotatedStatements()) {
            if (statement.tenantCondition()) {
                actual.add(statement.id());
            }
        }

        Set<String> expected = union(approved, legacy);
        expected.retainAll(coverageIds("annotation"));

        assertThat(approved).as("批准例外必须是非空且逐条有理由").isNotEmpty();
        assertThat(approved).doesNotContainAnyElementsOf(legacy);
        assertThat(actual).as("注解 SQL 手写 tenant_id 与基线不一致（新增即红，清理后未收紧也红）")
                .isEqualTo(expected);
        assertThat(actual).as("探针：推荐问题候选 SQL 带手写租户条件，必须被识别")
                .contains("com.ragagent.knowledge.mapper.ChunkMapper#listRecommendedFaqChunks");

        for (JsonNode entry : manifest.path("approvedStatements")) {
            assertThat(APPROVED_CLASSES).as("例外分类必须是已批准类别：%s", entry)
                    .contains(entry.path("class").asText());
            assertThat(entry.path("reason").asText()).as("例外必须写明理由：%s", entry).isNotBlank();
        }
    }

    @Test
    @DisplayName("Repository 的 Wrapper/Java SQL 租户条件计数与基线一致")
    void repositoryWrapperTenantConditionsMatchManifest() throws IOException {
        Map<String, Map<String, Integer>> actual = new TreeMap<>();
        for (Path file : DataAccessManifests.repositoryFiles()) {
            String text = DataAccessManifests.stripComments(Files.readString(file));
            int tokens = count(TENANT_ID, text);
            int lambdas = count(LAMBDA_TENANT, text);
            if (tokens > 0 || lambdas > 0) {
                actual.put(DataAccessManifests.relativeToRepo(file),
                        Map.of("tenantIdTokens", tokens, "lambdaConditions", lambdas));
            }
        }
        assertThat(actual).as("Repository 租户条件计数与 tenant-sql-exceptions.json 不一致；清理后同步收紧")
                .isEqualTo(intMap(DataAccessManifests.readJson(DataAccessManifests.TENANT_JSON).path("wrapperFiles")));
        assertThat(actual).as("检测面为空：Repository 扫描路径失效").isNotEmpty();
    }

    @Test
    @DisplayName("A7 白名单 JDBC 类的租户条件计数与基线一致")
    void jdbcTenantConditionsMatchManifest() throws IOException {
        JsonNode tenant = DataAccessManifests.readJson(DataAccessManifests.TENANT_JSON);
        JsonNode ownership = DataAccessManifests.readJson(DataAccessManifests.OWNERSHIP_JSON);
        Set<String> excluded = new LinkedHashSet<>();
        tenant.path("excludedFiles").fieldNames().forEachRemaining(excluded::add);
        Set<String> tools = new LinkedHashSet<>();
        ownership.path("toolClasses").forEach(node -> tools.add(node.asText()));

        Map<String, Map<String, Integer>> actual = new TreeMap<>();
        for (JsonNode source : ownership.path("jdbcSources")) {
            String file = source.path("file").asText();
            if (excluded.contains(file) || tools.contains(source.path("class").asText())) {
                continue;
            }
            String text = DataAccessManifests.stripComments(Files.readString(DataAccessManifests.REPO.resolve(file)));
            int tokens = count(TENANT_ID, text);
            int lambdas = count(LAMBDA_TENANT, text);
            if (tokens > 0 || lambdas > 0) {
                actual.put(file, Map.of("tenantIdTokens", tokens, "lambdaConditions", lambdas));
            }
        }
        assertThat(actual).as("JDBC 白名单租户条件计数与基线不一致；engine/D 类例外也要逐条审查")
                .isEqualTo(intMap(tenant.path("jdbcFiles")));
        assertThat(actual).as("检测面为空：JDBC 白名单清单失效").isNotEmpty();
    }

    @Test
    @DisplayName("XML Mapper 的手写租户条件必须已登记（Task 1 起逐语句生效）")
    void xmlTenantConditionsAreRegistered() {
        JsonNode manifest = DataAccessManifests.readJson(DataAccessManifests.TENANT_JSON);
        Set<String> registered = new TreeSet<>();
        for (JsonNode entry : manifest.path("approvedStatements")) {
            registered.add(entry.path("id").asText());
        }
        for (JsonNode entry : manifest.path("legacyStatements")) {
            registered.add(entry.asText());
        }

        Set<String> actual = new TreeSet<>();
        for (Path file : DataAccessManifests.mapperXmlFiles()) {
            DataAccessManifests.xmlStatements(file).forEach((id, sql) -> {
                if (TENANT_CONDITION.matcher(sql).find()) {
                    int dot = id.lastIndexOf('.');
                    actual.add(id.substring(0, dot) + "#" + id.substring(dot + 1));
                }
            });
        }
        assertThat(actual).as("XML 语句出现未登记的手写租户条件：%s", actual)
                .isSubsetOf(registered);
        assertThat(actual)
                .as("探针：favorite 三条带 WHERE tenant_id 的 XML 语句必须被识别（insert 的列清单不算条件）")
                .contains(
                        "com.ragagent.favorite.mapper.UserResourceFavoriteMapper#list",
                        "com.ragagent.favorite.mapper.UserResourceFavoriteMapper#find",
                        "com.ragagent.favorite.mapper.UserResourceFavoriteMapper#delete");
    }

    @Test
    @DisplayName("XML 解析器探针：include 展开后仍能识别租户条件")
    void xmlParserProbe() {
        String xml = """
                <mapper namespace="com.example.ProbeMapper">
                  <sql id="scope">WHERE tenant_id = #{tenantId} AND deleted_at IS NULL</sql>
                  <select id="find">SELECT id FROM probe_table <include refid="scope"/></select>
                </mapper>
                """;
        Map<String, String> parsed = DataAccessManifests.xmlStatements(xml);
        assertThat(parsed).containsKey("com.example.ProbeMapper.find");
        assertThat(parsed.get("com.example.ProbeMapper.find"))
                .as("include 未展开会漏掉租户条件")
                .contains("tenant_id")
                .contains("deleted_at IS NULL");
    }

    private static Set<String> union(Set<String> left, Set<String> right) {
        Set<String> all = new TreeSet<>(left);
        all.addAll(right);
        return all;
    }

    /** 覆盖清单里指定 source 的 statement id。 */
    private static Set<String> coverageIds(String source) {
        Set<String> ids = new TreeSet<>();
        for (JsonNode entry : DataAccessManifests.readJson(DataAccessManifests.COVERAGE_JSON).path("statements")) {
            if (source.equals(entry.path("source").asText())) {
                ids.add(entry.path("id").asText());
            }
        }
        return ids;
    }

    private static int count(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    private static Map<String, Map<String, Integer>> intMap(JsonNode node) {
        Map<String, Map<String, Integer>> out = new LinkedHashMap<>();
        node.fields().forEachRemaining(file -> {
            Map<String, Integer> counts = new LinkedHashMap<>();
            file.getValue().fields().forEachRemaining(field ->
                    counts.put(field.getKey(), field.getValue().asInt()));
            out.put(file.getKey(), counts);
        });
        return out;
    }
}
