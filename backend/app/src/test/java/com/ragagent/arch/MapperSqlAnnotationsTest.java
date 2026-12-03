package com.ragagent.arch;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * R-2 的语句级版本：主码注解 SQL 与语句覆盖清单双向对账。
 *
 * <p>与 R-2 的分工：R-2 守<b>数量</b>（299 只减不增），本测试守<b>身份与内容</b>——
 * 哪 299 条、各自访问哪些表。迁移一条语句时同时改 {@code source} 或删条目；
 * 清单没动而代码动了即红，代码没动而清单收紧也红（防基线空转）。</p>
 *
 * <p>注解判定走反射，因此 {@code UserMapper} 的全限定
 * {@code @org.apache.ibatis.annotations.Insert} 不会漏计。</p>
 */
class MapperSqlAnnotationsTest {

    @Test
    @DisplayName("注解 SQL 语句集合与覆盖清单严格一致（含表名）")
    void annotationStatementsMatchCoverageManifest() {
        JsonNode coverage = DataAccessManifests.readJson(DataAccessManifests.COVERAGE_JSON);
        Set<String> expected = new TreeSet<>();
        List<JsonNode> expectedEntries = new ArrayList<>();
        for (JsonNode entry : coverage.path("statements")) {
            if ("annotation".equals(entry.path("source").asText())) {
                expected.add(entry.path("id").asText());
                expectedEntries.add(entry);
            }
        }

        List<DataAccessManifests.AnnotatedStatement> actual = DataAccessManifests.annotatedStatements();
        Set<String> actualIds = new TreeSet<>();
        for (DataAccessManifests.AnnotatedStatement statement : actual) {
            actualIds.add(statement.id());
        }

        assertThat(actualIds)
                .as("注解 SQL 集合与 %s 不一致；迁移一个域就同步收紧清单（source=annotation）",
                        DataAccessManifests.COVERAGE_JSON)
                .isEqualTo(expected);
        assertThat(actualIds)
                .as("导入面为空或过小：ArchitectureRulesTest.MAIN 失效时会静默通过")
                .hasSizeGreaterThan(250);
        assertThat(actualIds)
                .as("全限定注解探针：UserMapper 的 @org.apache.ibatis.annotations.Insert 必须被反射识别")
                .contains("com.ragagent.auth.mapper.UserMapper#insertTenantless");

        List<String> tableMismatch = new ArrayList<>();
        for (DataAccessManifests.AnnotatedStatement statement : actual) {
            JsonNode entry = expectedEntries.stream()
                    .filter(e -> e.path("id").asText().equals(statement.id()))
                    .findFirst()
                    .orElseThrow();
            Set<String> manifestTables = new TreeSet<>();
            entry.path("tables").forEach(t -> manifestTables.add(t.asText()));
            if (!manifestTables.equals(statement.tables())) {
                tableMismatch.add(statement.id() + " 清单=" + manifestTables + " 实际=" + statement.tables());
            }
        }
        assertThat(tableMismatch)
                .as("语句访问的表与覆盖清单不一致：表属主与租户分类都依赖这份数据")
                .isEmpty();
    }

    @Test
    @DisplayName("一个方法不得挂两条 SQL 注解（MyBatis 启动期冲突的编译期替代）")
    void noMethodCarriesTwoSqlAnnotations() {
        List<String> offenders = new ArrayList<>();
        ArchitectureRulesTest.MAIN.stream()
                .flatMap(clazz -> clazz.getMethods().stream())
                .forEach(method -> {
                    long count = DataAccessManifests.SQL_ANNOTATIONS.stream()
                            .filter(method::isAnnotatedWith)
                            .count();
                    if (count > 1) {
                        offenders.add(method.getOwner().getName() + "#" + method.getName());
                    }
                });
        assertThat(offenders).as("同一方法挂多条 SQL 注解会在启动期抛 BuilderException").isEmpty();
    }

    @Test
    @DisplayName("覆盖清单无重复语句 ID")
    void coverageStatementIdsAreUnique() {
        JsonNode coverage = DataAccessManifests.readJson(DataAccessManifests.COVERAGE_JSON);
        Set<String> seen = new LinkedHashSet<>();
        List<String> duplicates = new ArrayList<>();
        for (JsonNode entry : coverage.path("statements")) {
            String id = entry.path("id").asText();
            if (!seen.add(id)) {
                duplicates.add(id);
            }
        }
        assertThat(duplicates).as("覆盖清单出现重复 statement id").isEmpty();
    }
}
