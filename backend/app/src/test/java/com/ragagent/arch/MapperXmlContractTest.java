package com.ragagent.arch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeSet;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * XML Mapper 契约：用真实 MyBatis {@code XMLMapperBuilder} 解析全部
 * {@code resources/mapper/**}{@code /*.xml}，而不是孤立 XML 解析器。
 *
 * <p>校验四件事：namespace 指向真实 Mapper 接口；每个 statement 的方法在接口上存在；
 * statement 集合与覆盖清单 {@code source=xml} 双向一致；坏 XML 会真的抛错（探针）。</p>
 */
class MapperXmlContractTest {

    @Test
    @DisplayName("全部 XML Mapper 可被真实 MyBatis Configuration 解析，statement 与清单一致")
    void allMapperXmlParse() throws Exception {
        Configuration configuration = new Configuration();
        configuration.setMapUnderscoreToCamelCase(true);
        for (Path file : DataAccessManifests.mapperXmlFiles()) {
            try (InputStream in = Files.newInputStream(file)) {
                new XMLMapperBuilder(in, configuration, file.toString(), configuration.getSqlFragments())
                        .parse();
            }
        }

        Set<String> parsed = new TreeSet<>();
        for (String id : configuration.getMappedStatementNames()) {
            if (id.startsWith("com.ragagent.")) {
                // MyBatis 的 statement id 是 namespace.method；覆盖清单用 Class#method 统一口径。
                int dot = id.lastIndexOf('.');
                parsed.add(id.substring(0, dot) + "#" + id.substring(dot + 1));
            }
        }

        JsonNode coverage = DataAccessManifests.readJson(DataAccessManifests.COVERAGE_JSON);
        Set<String> expected = new TreeSet<>();
        for (JsonNode entry : coverage.path("statements")) {
            if ("xml".equals(entry.path("source").asText())) {
                expected.add(entry.path("id").asText());
            }
        }

        assertThat(parsed)
                .as("XML statement 与覆盖清单 source=xml 不一致；迁移一条就同步一次")
                .isEqualTo(expected);
        assertThat(parsed)
                .as("XML 解析面为空：mapper-locations 或测试路径失效时会静默通过")
                .isNotEmpty();
        assertThat(parsed)
                .as("Task 1 试点探针：favorite 四条语句必须由 XML 注册")
                .contains(
                        "com.ragagent.favorite.mapper.UserResourceFavoriteMapper#list",
                        "com.ragagent.favorite.mapper.UserResourceFavoriteMapper#find",
                        "com.ragagent.favorite.mapper.UserResourceFavoriteMapper#insert",
                        "com.ragagent.favorite.mapper.UserResourceFavoriteMapper#delete");
    }

    @Test
    @DisplayName("每个 XML namespace 是真实 Mapper 接口，statement 方法在接口上存在")
    void namespacesAndMethodsResolve() throws Exception {
        Set<String> unresolved = new LinkedHashSet<>();
        for (Path file : DataAccessManifests.mapperXmlFiles()) {
            String xml = Files.readString(file);
            String namespace = namespaceOf(xml);
            Class<?> mapper = Class.forName(namespace);
            if (!mapper.isAnnotationPresent(Mapper.class)
                    && !com.baomidou.mybatisplus.core.mapper.BaseMapper.class.isAssignableFrom(mapper)) {
                unresolved.add(file + " → " + namespace + "（不是 @Mapper/BaseMapper）");
                continue;
            }
            for (String statementId : DataAccessManifests.xmlStatements(file).keySet()) {
                String methodName = statementId.substring(statementId.lastIndexOf('.') + 1);
                boolean exists = false;
                for (Method method : mapper.getDeclaredMethods()) {
                    if (method.getName().equals(methodName)) {
                        exists = true;
                        break;
                    }
                }
                if (!exists) {
                    unresolved.add(file + " → " + statementId + "（接口无此方法）");
                }
            }
        }
        assertThat(unresolved).as("XML namespace/方法脱钩会在启动期才炸").isEmpty();
    }

    @Test
    @DisplayName("两个 application.yml 都声明了 mapper-locations（测试覆盖主配置的坑）")
    void mapperLocationsConfiguredInBothConfigs() {
        for (String rel : new String[] {
                "backend/app/src/main/resources/application.yml",
                "backend/app/src/test/resources/application.yml"}) {
            String yaml = read(DataAccessManifests.REPO.resolve(rel));
            assertThat(yaml)
                    .as("%s 缺 mapper-locations：测试 classpath 覆盖主配置后 XML Mapper 静默不加载", rel)
                    .contains("mapper-locations: classpath*:/mapper/**/*.xml");
        }
    }

    @Test
    @DisplayName("探针：坏 XML 在真实 MyBatis 解析下必须抛错")
    void brokenXmlFails() {
        String broken = "<mapper namespace=\"com.ragagent.favorite.mapper.UserResourceFavoriteMapper\">"
                + "<select id=\"broken\">SELECT 1";
        assertThatThrownBy(() -> new XMLMapperBuilder(
                new ByteArrayInputStream(broken.getBytes(StandardCharsets.UTF_8)),
                new Configuration(), "probe.xml", new java.util.HashMap<>()).parse())
                .as("解析器必须真的校验 XML；能吞掉坏文件的探针等于空转")
                .isInstanceOf(Exception.class);
    }

    private static String namespaceOf(String xml) {
        return xml.replaceAll("(?s).*?<mapper\\s+namespace=\"([^\"]+)\".*", "$1").trim();
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
