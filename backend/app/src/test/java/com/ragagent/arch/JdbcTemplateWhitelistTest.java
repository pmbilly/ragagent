package com.ragagent.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * JDBC 精确白名单的 Spring 模板面：{@code JdbcTemplate}/{@code JdbcClient} 只能出现在
 * A7 已登记的类里。
 *
 * <p>与 A7 共用同一份 {@link ArchitectureRulesTest#JDBC_BASELINE}，不维护第二套清单：
 * A7 管全部裸 JDBC（含 {@code java.sql} / {@code DataSource}），本测试把其中 Spring
 * 模板的调用面单独钉死，防止"类合法、模板越权"。</p>
 */
class JdbcTemplateWhitelistTest {

    private static final Set<Class<?>> TEMPLATE_TYPES = Set.of(JdbcTemplate.class, JdbcClient.class);

    @Test
    @DisplayName("JdbcTemplate/JdbcClient 调用类必须落在 A7 精确白名单内")
    void springTemplateUsersAreWhitelisted() {
        Set<String> actual = new TreeSet<>();
        for (var clazz : ArchitectureRulesTest.MAIN) {
            for (var call : clazz.getMethodCallsFromSelf()) {
                for (Class<?> type : TEMPLATE_TYPES) {
                    if (call.getTarget().getOwner().isAssignableTo(type)) {
                        actual.add(topLevelName(clazz));
                        break;
                    }
                }
            }
        }

        assertThat(ArchitectureRulesTest.JDBC_BASELINE.keySet())
                .as("A7 白名单必须逐类登记；出现包通配即失去精确性")
                .allMatch(name -> !name.endsWith(".*") && !name.endsWith(".."));
        assertThat(actual)
                .as("JdbcTemplate/JdbcClient 使用面：%s；新增类先论证再登记 A7，或改用 MyBatis",
                        actual)
                .isSubsetOf(ArchitectureRulesTest.JDBC_BASELINE.keySet());
        assertThat(actual)
                .as("检测面为空：调用判定失效时会静默通过")
                .isNotEmpty();
        assertThat(actual)
                .as("探针：VectorStoreService 与 AgentToolDataBackends 必须被识别")
                .contains("com.ragagent.retrieval.engine.VectorStoreService",
                        "com.ragagent.session.qa.tool.AgentToolDataBackends");
    }

    private static String topLevelName(com.tngtech.archunit.core.domain.JavaClass clazz) {
        var current = clazz;
        while (current.getEnclosingClass().isPresent()) {
            current = current.getEnclosingClass().get();
        }
        return current.getName();
    }
}
