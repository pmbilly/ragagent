package com.ragagent.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * 业务域模型清单：17 个域，且不包含组合根与能力模块的顶层包。
 *
 * <p>违例报告测试只做诊断输出，不做零违例门禁；最终门禁见 BM-7 的无过滤
 * {@code ApplicationModules.verify()}。</p>
 */
@Tag("slow")
class BusinessApplicationModulesTest {

    @Test
    @DisplayName("只建模 17 个业务域，排除组合根与三个引擎包")
    void discoversExactlySeventeenBusinessDomains() {
        var modules = BusinessApplicationModules.of();
        var actual = modules.stream()
                .map(module -> module.getIdentifier().toString())
                .collect(Collectors.toCollection(TreeSet::new));

        assertThat(actual).containsExactlyInAnyOrderElementsOf(BusinessApplicationModules.EXPECTED_DOMAINS);
        assertThat(actual).hasSize(17);
        assertThat(actual).doesNotContain("config", "framework", "modelruntime", "retrieval", "agentengine");

        for (var module : modules) {
            assertThat(module.getBasePackage().getName())
                    .isEqualTo("com.ragagent." + module.getIdentifier());
            assertThat(module.getBasePackage().stream().count()).isPositive();
        }
    }

    @Test
    @DisplayName("打印初始结构违例清单（诊断用）")
    void reportsInitialViolations() {
        var violations = BusinessApplicationModules.violations();

        System.out.println("Spring Modulith 初始违例数：" + violations.getMessages().size());
        violations.getMessages().forEach(System.out::println);

        assertThat(BusinessApplicationModules.EXPECTED_DOMAINS).hasSize(17);
    }
}
