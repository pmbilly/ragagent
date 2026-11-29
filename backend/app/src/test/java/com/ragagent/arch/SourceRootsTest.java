package com.ragagent.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@link SourceRoots} 扫描模块 ↔ 根 pom {@code <modules>} 的双向对账（WP3）。
 *
 * <p><b>为什么需要</b>：Gradle→Maven 迁移后 SourceRoots 清单漂成旧模块名，
 * {@link #backend} 对不存在目录按"跳过"处理，A5/A9 等规则静默空扫（真空绿）。
 * 只比较数量不够——数量碰巧相等时新增+漏配会互相掩盖，必须集合对账。</p>
 *
 * <p><b>解析口径</b>：不引入 XML/Maven Model 依赖，轻量文本解析**只读根 pom 的
 * 第一个 {@code <modules>} 区块**（剥掉注释，防误读插件配置里的 {@code <module>}）。</p>
 */
class SourceRootsTest {

    /**
     * 根 pom 中存在但允许不被架构规则扫描的模块（显式豁免，**必须带理由**）。
     * 新增非后端模块（如文档/工具聚合模块）登记到这里；业务模块不豁免——
     * 落在豁免名单外又不进 SourceRoots 的模块即红。
     */
    private static final Map<String, String> NON_SCANNED_EXEMPT = Map.of();

    private static final Pattern MODULE_ENTRY = Pattern.compile("<module>([^<]+)</module>");

    /** 只取根 pom 第一个 {@code <modules>} 区块内的模块路径（剥注释）。 */
    static Set<String> rootPomModules() {
        Path root = SourceRoots.repoRoot().resolve("pom.xml");
        String pom;
        try {
            pom = Files.readString(root);
        } catch (IOException e) {
            throw new IllegalStateException("读取根 pom 失败: " + root, e);
        }
        int start = pom.indexOf("<modules>");
        int end = pom.indexOf("</modules>");
        if (start < 0 || end < 0 || end < start) {
            throw new IllegalStateException("根 pom 缺 <modules> 区块: " + root);
        }
        String block = pom.substring(start + "<modules>".length(), end)
                .replaceAll("<!--.*?-->", "");
        Set<String> modules = new TreeSet<>();
        Matcher matcher = MODULE_ENTRY.matcher(block);
        while (matcher.find()) {
            String module = matcher.group(1).trim();
            if (!module.isEmpty()) {
                modules.add(module);
            }
        }
        return modules;
    }

    static Set<String> scannedModules() {
        Set<String> modules = new TreeSet<>();
        for (String module : SourceRoots.MODULES) {
            modules.add(module);
        }
        return modules;
    }

    @Test
    @DisplayName("对账：SourceRoots 扫描模块集合 ↔ 根 pom <modules> 集合（双向集合对账）")
    void scannedModulesMatchRootPomModules() {
        Set<String> pomModules = rootPomModules();
        Set<String> scanned = scannedModules();

        Set<String> unscanned = new TreeSet<>(pomModules);
        unscanned.removeAll(scanned);
        Set<String> unexempted = new TreeSet<>(unscanned);
        unexempted.removeAll(NON_SCANNED_EXEMPT.keySet());
        assertThat(unexempted)
                .as("根 pom 新增模块未进 SourceRoots 扫描清单（也不在豁免名单）——"
                        + "架构规则会静默少扫该模块；登记进 SourceRoots.MODULES 或带理由豁免")
                .isEmpty();
        unscanned.retainAll(NON_SCANNED_EXEMPT.keySet());
        for (String module : unscanned) {
            assertThat(NON_SCANNED_EXEMPT.get(module))
                    .as("豁免模块 %s 必须带登记理由", module)
                    .isNotBlank();
        }

        Set<String> stale = new TreeSet<>(scanned);
        stale.removeAll(pomModules);
        assertThat(stale)
                .as("SourceRoots 扫描清单含根 pom 已不存在的模块（旧名残留）")
                .isEmpty();
    }

    @Test
    @DisplayName("扫描模块的 src/main/java 必须真实存在——目录缺失不得静默跳过")
    void scannedModulesHaveMainSourceRoots() {
        Path repoRoot = SourceRoots.repoRoot();
        List<String> missing = new java.util.ArrayList<>();
        for (String module : scannedModules()) {
            Path mainJava = repoRoot.resolve(module).resolve("src/main/java");
            if (!Files.isDirectory(mainJava)) {
                missing.add(module + " → " + mainJava + " 不存在");
            }
        }
        assertThat(missing)
                .as("扫描清单中主源码目录已失效的模块（backend() 会静默跳过它们）")
                .isEmpty();
    }

    @Test
    @DisplayName("backend(\"main\") 返回的每个源码根真实存在且落在预期模块内；无静默缺漏")
    void backendMainRootsExistAndStayInsideScannedModules() {
        Path repoRoot = SourceRoots.repoRoot();
        List<Path> roots = SourceRoots.backend("main");
        assertThat(roots).as("五个扫描模块都有 main 源码根，backend() 不得静默少返回")
                .hasSameSizeAs(scannedModules());
        for (Path root : roots) {
            assertThat(root).as("源码根存在").isDirectory();
            boolean inside = scannedModules().stream()
                    .anyMatch(module -> root.equals(repoRoot.resolve(module)
                            .resolve("src/main/java")));
            assertThat(inside).as("源码根 %s 必须位于扫描清单内的模块", root).isTrue();
        }
    }
}
