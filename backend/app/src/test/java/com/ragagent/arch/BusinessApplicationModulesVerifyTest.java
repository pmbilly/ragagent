package com.ragagent.arch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.tngtech.archunit.core.domain.JavaClass;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.ApplicationModule;
import org.springframework.modulith.core.ApplicationModuleIdentifier;
import org.springframework.modulith.core.NamedInterface;

/**
 * Modulith 最终门禁：无过滤 {@code ApplicationModules.verify()}。
 *
 * <p>本类同时把 17 域依赖矩阵与 Named Interface 清单落成独立期望，避免
 * “扫描集合与期望集合同源”导致的假绿。</p>
 */
@Tag("slow")
class BusinessApplicationModulesVerifyTest {

    private static final Set<String> FORBIDDEN_EXPOSED_PACKAGES =
            Set.of("controller", "service", "repository", "mapper", "domain", "adapter");

    private static final Map<String, Set<String>> EXPECTED_DEPENDENCIES = Map.ofEntries(
            Map.entry("agentmanagement", Set.of("audit :: api", "auth :: api", "knowledge :: api", "model :: api")),
            Map.entry("agenttools", Set.of("auth :: api", "knowledge :: api", "websearch :: api")),
            Map.entry("audit", Set.of()),
            Map.entry("auth", Set.of("audit :: api", "storage :: api")),
            Map.entry("channel", Set.of(
                    "agentmanagement :: api", "audit :: api", "customer :: api", "knowledge :: api",
                    "mcp :: api", "storage :: fileserve", "storage :: support")),
            Map.entry("customer", Set.of("audit :: api")),
            Map.entry("datasource", Set.of("audit :: api", "knowledge :: api")),
            Map.entry("favorite", Set.of()),
            Map.entry("initialization", Set.of("knowledge :: api", "storage :: api")),
            Map.entry("knowledge", Set.of(
                    "audit :: api", "auth :: api", "model :: api", "storage :: api",
                    "storage :: fileserve", "storage :: support", "vectorstore :: api", "websearch :: api")),
            Map.entry("mcp", Set.of()),
            Map.entry("memory", Set.of("auth :: api", "customer :: api")),
            Map.entry("model", Set.of()),
            Map.entry("session", Set.of(
                    "agentmanagement :: api", "agenttools :: api", "agenttools :: runtime", "audit :: api", "auth :: api",
                    "channel :: api", "customer :: api", "knowledge :: api", "knowledge :: wiki",
                    "mcp :: api", "memory :: api", "storage :: api", "storage :: fileserve",
                    "storage :: support", "websearch :: api")),
            Map.entry("storage", Set.of()),
            Map.entry("vectorstore", Set.of()),
            Map.entry("websearch", Set.of("audit :: api", "auth :: api")));

    private static final Map<String, Set<String>> EXPECTED_INTERFACES = Map.ofEntries(
            Map.entry("agentmanagement", Set.of("api")),
            Map.entry("agenttools", Set.of("api", "runtime")),
            Map.entry("audit", Set.of("api")),
            Map.entry("auth", Set.of("api")),
            Map.entry("channel", Set.of("api")),
            Map.entry("customer", Set.of("api")),
            Map.entry("datasource", Set.of("api")),
            Map.entry("favorite", Set.of("api", "dto")),
            Map.entry("initialization", Set.of("api")),
            Map.entry("knowledge", Set.of("api", "wiki")),
            Map.entry("mcp", Set.of("api")),
            Map.entry("memory", Set.of("api")),
            Map.entry("model", Set.of("api")),
            Map.entry("session", Set.of("api")),
            Map.entry("storage", Set.of("api", "support", "fileserve")),
            Map.entry("vectorstore", Set.of("api")),
            Map.entry("websearch", Set.of("api")));

    @Test
    @DisplayName("无过滤 verify() 通过，且 17 域依赖/公开面与台账精确一致")
    void verifiesWithoutFilter() {
        var modules = BusinessApplicationModules.of();

        assertThatCode(modules::verify).doesNotThrowAnyException();

        var actualDomains = modules.stream()
                .map(module -> module.getIdentifier().toString())
                .collect(Collectors.toCollection(TreeSet::new));
        assertThat(actualDomains).containsExactlyInAnyOrderElementsOf(BusinessApplicationModules.EXPECTED_DOMAINS);
        assertThat(actualDomains).hasSize(17);

        for (var module : modules) {
            String name = module.getIdentifier().toString();
            ApplicationModule annotation = module.getBasePackage()
                    .findAnnotation(ApplicationModule.class)
                    .orElseThrow(() -> new AssertionError("缺少 @ApplicationModule：" + name));

            assertThat(module.isOpen()).isFalse();
            assertThat(module.getBasePackage().stream().count()).isPositive();
            assertThat(Set.of(annotation.allowedDependencies()))
                    .as(name + " 的 allowedDependencies")
                    .isEqualTo(EXPECTED_DEPENDENCIES.get(name));
            assertThat(annotation.allowedDependencies()).noneMatch(dep -> dep.contains(":: *"));

            assertThat(namedInterfaceNames(module))
                    .as(name + " 的 Named Interface")
                    .isEqualTo(EXPECTED_INTERFACES.get(name));
            assertThat(module.getNamedInterfaces().getUnnamedInterface().asJavaClasses())
                    .as(name + " 不得有 unnamed root 公开类型")
                    .isEmpty();
            assertNoForbiddenPackageExposed(module);
        }
    }

    @Test
    @DisplayName("测试源码没有违例过滤，也没有 Modulith 违例基线文件")
    void noFilterOrViolationBaseline() {
        Path archDir = Path.of("backend/app/src/test/java/com/ragagent/arch");
        try (var files = Files.list(archDir)) {
            var filtered = files
                    .filter(path -> path.toString().endsWith(".java"))
                    .filter(BusinessApplicationModulesVerifyTest::containsViolationFilter)
                    .toList();
            assertThat(filtered).isEmpty();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }

        assertThat(Files.exists(Path.of("backend/app/src/test/resources/modulith-violations-baseline.json")))
                .isFalse();
    }

    private static boolean containsViolationFilter(Path path) {
        try {
            return Files.readString(path).contains("detectViolations()." + "filter");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Set<String> namedInterfaceNames(org.springframework.modulith.core.ApplicationModule module) {
        return module.getNamedInterfaces().stream()
                .filter(NamedInterface::isNamed)
                .map(NamedInterface::getName)
                .collect(Collectors.toSet());
    }

    private static void assertNoForbiddenPackageExposed(org.springframework.modulith.core.ApplicationModule module) {
        ApplicationModuleIdentifier identifier = module.getIdentifier();
        String prefix = "com.ragagent." + identifier + ".";
        for (NamedInterface namedInterface : module.getNamedInterfaces()) {
            if (!namedInterface.isNamed()) {
                continue;
            }
            for (JavaClass type : namedInterface) {
                String pkg = type.getPackageName();
                assertThat(pkg).startsWith(prefix);
                String top = pkg.substring(prefix.length()).split("\\.", 2)[0];
                assertThat(FORBIDDEN_EXPOSED_PACKAGES)
                        .as(identifier + " 的 " + namedInterface.getName() + " 暴露了实现包 " + pkg)
                        .doesNotContain(top);
            }
        }
    }
}
