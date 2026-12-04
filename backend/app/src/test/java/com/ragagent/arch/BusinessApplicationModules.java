package com.ragagent.arch;

import com.ragagent.RagAgentApplication;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import java.util.Set;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.core.Violations;

/**
 * Spring Modulith 业务域模型：只建模 app 的 17 个业务域。
 *
 * <p>主类默认会把 {@code com.ragagent} 的直接子包全部当模块；本仓其余五个顶层包来自
 * 组合根与三个引擎模块（classpath 上的 {@code framework / modelruntime / retrieval /
 * agentengine}）以及装配层 {@code config}，均不是业务模块。排除清单必须保持显式：
 * 出现未知顶层包时，模块清单测试应红，而不是被反向谓词静默忽略。</p>
 */
final class BusinessApplicationModules {

    static final Set<String> EXPECTED_DOMAINS = Set.of(
            "agentmanagement", "agenttools", "audit", "auth", "channel", "customer", "datasource",
            "favorite", "initialization", "knowledge", "mcp", "memory", "model", "session", "storage",
            "vectorstore", "websearch");

    private static final String ROOT = "com.ragagent";

    private static final Set<String> NON_DOMAIN_PACKAGES = Set.of(
            "config", "framework", "modelruntime", "retrieval", "agentengine");

    private static final DescribedPredicate<JavaClass> IGNORE_NON_DOMAIN_PACKAGES =
            new DescribedPredicate<>("已批准的非业务顶层包") {
                @Override
                public boolean test(JavaClass type) {
                    String pkg = type.getPackageName();
                    if (ROOT.equals(pkg)) {
                        return false;
                    }
                    if (!pkg.startsWith(ROOT + ".")) {
                        return true;
                    }
                    String rest = pkg.substring((ROOT + ".").length());
                    String top = rest.split("\\.", 2)[0];
                    return NON_DOMAIN_PACKAGES.contains(top);
                }
            };

    private static final ApplicationModules MODULES =
            ApplicationModules.of(RagAgentApplication.class, IGNORE_NON_DOMAIN_PACKAGES);

    private static volatile Violations violations;

    static ApplicationModules of() {
        return MODULES;
    }

    /**
     * 同一测试 JVM 的 classpath 固定，违例报告只算一次；三个 Modulith 测试共享，
     * 避免重复扫描 2,300 多个类。
     */
    static Violations violations() {
        Violations result = violations;
        if (result == null) {
            synchronized (BusinessApplicationModules.class) {
                result = violations;
                if (result == null) {
                    result = MODULES.detectViolations();
                    violations = result;
                }
            }
        }
        return result;
    }

    private BusinessApplicationModules() {
    }
}
