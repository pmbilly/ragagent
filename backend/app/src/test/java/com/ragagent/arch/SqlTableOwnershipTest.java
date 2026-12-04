package com.ragagent.arch;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 每张表只有一个写属主；跨域只读走属主域 {@code api}。
 *
 * <p>R-1 只看得见 Java 包依赖，看不到 SQL 里的表名——本测试补这一层：注解 SQL、
 * A7 白名单 JDBC、XML Mapper（Task 1 起）三路抽取物理表，按
 * {@code sql-table-ownership.json} 的属主表校验读域。</p>
 *
 * <p>存量跨域在 {@code crossDomain} 基线（附去向 Task），双向棘轮：新跨域即红，
 * 清理后未删条目也红。无法识别的表名不会静默通过——只统计属主清单认识的表，
 * 新表必须先登记。</p>
 */
class SqlTableOwnershipTest {

    @Test
    @DisplayName("注解 SQL 的跨域表访问与基线严格一致")
    void annotationTablesRespectOwnership() {
        JsonNode ownership = DataAccessManifests.readJson(DataAccessManifests.OWNERSHIP_JSON);
        Map<String, String> owners = owners(ownership);
        Set<String> annotationIds = coverageIds("annotation");
        Set<String> expected = crossDomainPairs(ownership, null).stream()
                .filter(pair -> annotationIds.stream().anyMatch(id -> pair.startsWith(id + " -> ")))
                .collect(java.util.stream.Collectors.toCollection(TreeSet::new));

        Set<String> actual = new TreeSet<>();
        for (DataAccessManifests.AnnotatedStatement statement : DataAccessManifests.annotatedStatements()) {
            for (String table : statement.tables()) {
                String owner = owners.get(table);
                if (owner != null && !owner.equals(statement.domain())) {
                    actual.add(pair(statement.id(), table));
                }
            }
        }

        assertThat(actual)
                .as("注解 SQL 跨域表访问：%s；新跨域走属主域 api，存量按 Task 清理", actual)
                .isEqualTo(expected);
        assertThat(actual).as("当前注解面已无跨域表访问（Task 5 后仅剩 XML 例外）").isEmpty();
    }

    @Test
    @DisplayName("A7 白名单 JDBC 的跨域表访问与基线严格一致")
    void jdbcTablesRespectOwnership() throws IOException {
        JsonNode ownership = DataAccessManifests.readJson(DataAccessManifests.OWNERSHIP_JSON);
        Map<String, String> owners = owners(ownership);
        Set<String> tools = new TreeSet<>();
        ownership.path("toolClasses").forEach(node -> tools.add(node.asText()));
        Set<String> jdbcClasses = new TreeSet<>();
        ownership.path("jdbcSources").forEach(node -> jdbcClasses.add(node.path("class").asText()));
        Set<String> expected = crossDomainPairs(ownership, false).stream()
                .filter(pair -> jdbcClasses.stream().anyMatch(name -> pair.startsWith(name + " -> ")))
                .collect(java.util.stream.Collectors.toCollection(TreeSet::new));

        Set<String> actual = new TreeSet<>();
        for (JsonNode source : ownership.path("jdbcSources")) {
            String className = source.path("class").asText();
            if (tools.contains(className)) {
                continue;
            }
            String domain = source.path("domain").asText();
            var file = DataAccessManifests.REPO.resolve(source.path("file").asText());
            assertThat(Files.exists(file)).as("A7 白名单类源文件缺失：%s", file).isTrue();
            for (String table : DataAccessManifests.tablesInFile(file)) {
                String owner = owners.get(table);
                if (owner != null && !owner.equals(domain)) {
                    actual.add(pair(className, table));
                }
            }
        }

        assertThat(actual)
                .as("JDBC 跨域表访问：%s；A7 白名单只放行 JDBC 技术，不放行表属主越权", actual)
                .isEqualTo(expected);
        assertThat(actual)
                .as("Task 11 后 A7 JDBC 面已无跨域表访问；新跨域先走属主域 api")
                .isEmpty();
        assertThat(DataAccessManifests.tablesInFile(DataAccessManifests.REPO.resolve(
                "backend/retrieval-engine/src/main/java/com/ragagent/retrieval/engine/VectorStoreService.java")))
                .as("探针：JDBC 表抽取失效时会静默通过；白名单类的 embeddings 必须仍被识别")
                .contains("embeddings");
    }

    @Test
    @DisplayName("XML Mapper 的跨域表访问必须已登记（Task 1 起逐语句生效）")
    void xmlTablesRespectOwnership() {
        JsonNode ownership = DataAccessManifests.readJson(DataAccessManifests.OWNERSHIP_JSON);
        Map<String, String> owners = owners(ownership);
        Set<String> registered = crossDomainPairs(ownership, null);

        List<String> violations = new ArrayList<>();
        for (var file : DataAccessManifests.mapperXmlFiles()) {
            for (var entry : DataAccessManifests.xmlStatements(file).entrySet()) {
                String statementId = entry.getKey();
                int dot = statementId.lastIndexOf('.');
                String canonical = statementId.substring(0, dot) + "#" + statementId.substring(dot + 1);
                String namespace = statementId.substring(0, dot);
                String domain = domainOfFqn(namespace);
                for (String table : DataAccessManifests.tablesOf(entry.getValue())) {
                    String owner = owners.get(table);
                    if (owner != null && !owner.equals(domain)) {
                        String pair = pair(canonical, table);
                        if (!registered.contains(pair)) {
                            violations.add(pair);
                        }
                    }
                }
            }
        }
        assertThat(violations).as("XML 语句出现未登记的跨域表访问：%s", violations).isEmpty();
    }

    @Test
    @DisplayName("表属主清单自身一致：63 表唯一属主，共享目录/全局表已登记")
    void ownershipManifestIsConsistent() {
        JsonNode ownership = DataAccessManifests.readJson(DataAccessManifests.OWNERSHIP_JSON);
        Map<String, String> owners = owners(ownership);
        assertThat(owners.size()).as("基线应有 63 张表（57 应用 + 5 JobRunr + job_outbox）；新增表先登记属主").isEqualTo(63);

        Set<String> seen = new TreeSet<>();
        List<String> duplicates = new ArrayList<>();
        ownership.path("owners").fields().forEachRemaining(domain -> domain.getValue().forEach(table -> {
            if (!seen.add(table.asText())) {
                duplicates.add(table.asText());
            }
        }));
        assertThat(duplicates).as("同一张表登记了多个属主").isEmpty();

        for (String shared : List.of("models", "skills", "mcp_services", "custom_agents")) {
            assertThat(owners).as("共享目录表必须登记属主：%s", shared).containsKey(shared);
        }
        for (String global : List.of("users", "auth_tokens", "passports", "system_settings")) {
            assertThat(owners).as("全局表必须登记属主：%s", global).containsKey(global);
        }
    }

    private static Map<String, String> owners(JsonNode ownership) {
        Map<String, String> owners = new java.util.TreeMap<>();
        ownership.path("owners").fields().forEachRemaining(domain -> domain.getValue()
                .forEach(table -> owners.put(table.asText(), domain.getKey())));
        return owners;
    }

    private static Set<String> crossDomainPairs(JsonNode ownership, Boolean annotationSources) {
        Set<String> pairs = new TreeSet<>();
        ownership.path("crossDomain").forEach(entry -> {
            String source = entry.path("source").asText();
            boolean isAnnotation = source.contains("#");
            if (annotationSources == null || annotationSources == isAnnotation) {
                pairs.add(pair(source, entry.path("table").asText()));
            }
        });
        return pairs;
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

    private static String pair(String source, String table) {
        return source + " -> " + table;
    }

    private static String domainOfFqn(String fqn) {
        String[] parts = fqn.split("\\.");
        return parts.length >= 3 && "com".equals(parts[0]) && "ragagent".equals(parts[1]) ? parts[2] : "?";
    }
}
