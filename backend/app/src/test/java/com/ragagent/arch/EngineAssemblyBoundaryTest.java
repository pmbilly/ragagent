package com.ragagent.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 三引擎装配与依赖边界（E2 收口）：
 *
 * <ol>
 *   <li><b>enginesAreAssembledOnlyInAppConfig</b>：引擎模块实现类不得带
 *       {@code @Component/@Service/@Configuration} 自装配注解；Bean 统一在 app 的
 *       {@code EngineAssemblyConfig} 创建。</li>
 *   <li><b>enginesDoNotDependOnAppBusinessDomains</b>：三个引擎模块的主码不得 import
 *       app 业务域（knowledge/session/model/…）。</li>
 *   <li><b>enginesExposeOnlyApiAndSpi</b>：app 主码（除 {@code config} 装配层）只许依赖
 *       引擎 {@code api}/{@code spi}；迁移期共享类型（stream/context/support）显式登记，
 *       由 E2.4/E2.5 收口后删除。</li>
 * </ol>
 */
class EngineAssemblyBoundaryTest {

    private static final Path REPO = findRepoRoot();
    private static final String[] ENGINE_MODULES = {"model-runtime", "retrieval-engine", "agent-engine"};

    /** 迁移期共享类型（E2.5 context/support → app 投影；provider/tracing 收窄并入后续 API 批）。 */
    private static final Set<String> TRANSITIONAL_INTERNAL_PACKAGES = Set.of(
            "com.ragagent.modelruntime.context",
            "com.ragagent.modelruntime.limiter",
            "com.ragagent.modelruntime.prompt",
            "com.ragagent.modelruntime.provider",
            "com.ragagent.modelruntime.tracing",
            "com.ragagent.agentengine.skills");

    /** app 业务域顶层包（与 PackageRestructureBoundaryTest.DOMAINS 同源，读不到时用清单兜底）。 */
    private static final Set<String> APP_DOMAINS = Set.of(
            "agentmanagement", "agenttools", "audit", "auth", "channel", "customer", "datasource",
            "favorite", "initialization", "knowledge", "mcp", "memory", "model", "session",
            "storage", "vectorstore", "websearch");

    private static final Pattern PACKAGE = Pattern.compile("^package\\s+([\\w.]+);", Pattern.MULTILINE);
    private static final Pattern IMPORT = Pattern.compile("^import\\s+(?:static\\s+)?(com\\.ragagent\\.[\\w.]+);",
            Pattern.MULTILINE);
    private static final Pattern SELF_ASSEMBLY = Pattern.compile(
            "^@(?:Component|Service|Configuration)(?:\\s*\\([^)]*\\))?\\s*$", Pattern.MULTILINE);

    @Test
    @DisplayName("enginesAreAssembledOnlyInAppConfig：引擎实现不得自装配注解")
    void enginesAreAssembledOnlyInAppConfig() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (String module : ENGINE_MODULES) {
            for (Path file : javaFiles(REPO.resolve("backend/" + module + "/src/main/java"))) {
                String text = Files.readString(file, StandardCharsets.UTF_8);
                if (SELF_ASSEMBLY.matcher(text).find()) {
                    offenders.add(REPO.relativize(file).toString());
                }
            }
        }
        assertThat(offenders)
                .as("引擎实现类带了自装配注解——改为 EngineAssemblyConfig 的 @Bean")
                .isEmpty();
        assertThat(Files.readString(REPO.resolve(
                        "backend/app/src/main/java/com/ragagent/config/EngineAssemblyConfig.java")))
                .contains("@Configuration");
    }

    @Test
    @DisplayName("agentEngineHasNoPersistenceDependencies：agent-engine 主码不碰 MyBatis/JDBC")
    void agentEngineHasNoPersistenceDependencies() throws IOException {
        String[] forbidden = {"com.baomidou.", "org.apache.ibatis.", "org.springframework.jdbc.",
                "javax.sql.", "java.sql."};
        List<String> offenders = new ArrayList<>();
        Path root = REPO.resolve("backend/agent-engine/src/main/java");
        for (Path file : javaFiles(root)) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            Matcher m = IMPORT.matcher(text);
            while (m.find()) {
                for (String prefix : forbidden) {
                    if (m.group(1).startsWith(prefix)) {
                        offenders.add(REPO.relativize(file) + " -> " + m.group(1));
                    }
                }
            }
        }
        assertThat(offenders).as("agent-engine 不得再带持久化依赖").isEmpty();
    }

    @Test
    @DisplayName("enginesDoNotDependOnAppBusinessDomains：引擎主码不 import app 业务域")
    void enginesDoNotDependOnAppBusinessDomains() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (String module : ENGINE_MODULES) {
            for (Path file : javaFiles(REPO.resolve("backend/" + module + "/src/main/java"))) {
                String text = Files.readString(file, StandardCharsets.UTF_8);
                Matcher m = IMPORT.matcher(text);
                while (m.find()) {
                    String target = m.group(1);
                    String top = target.substring("com.ragagent.".length()).split("\\.", 2)[0];
                    if (APP_DOMAINS.contains(top)) {
                        offenders.add(REPO.relativize(file) + " -> " + target);
                    }
                }
            }
        }
        assertThat(offenders).as("引擎依赖了 app 业务域").isEmpty();
    }

    @Test
    @DisplayName("enginesExposeOnlyApiAndSpi：app 业务码只依赖引擎 api/spi（迁移期共享类型已登记）")
    void enginesExposeOnlyApiAndSpi() throws IOException {
        List<String> offenders = new ArrayList<>();
        Path appMain = REPO.resolve("backend/app/src/main/java");
        for (Path file : javaFiles(appMain)) {
            String relative = REPO.relativize(file).toString().replace('\\', '/');
            if (relative.contains("/com/ragagent/config/")) {
                continue; // 装配层是唯一允许触达内部实现的 app 面
            }
            String text = Files.readString(file, StandardCharsets.UTF_8);
            Matcher m = IMPORT.matcher(text);
            while (m.find()) {
                String target = m.group(1);
                if (!isEnginePackage(target)) {
                    continue;
                }
                String[] second = target.substring("com.ragagent.".length()).split("\\.", 3);
                String face = second.length > 1 ? second[1] : "";
                if (("api".equals(face) || "spi".equals(face))) {
                    continue;
                }
                boolean transitional = TRANSITIONAL_INTERNAL_PACKAGES.stream()
                        .anyMatch(p -> target.startsWith(p + "."));
                if (!transitional) {
                    offenders.add(relative + " -> " + target);
                }
            }
        }
        assertThat(offenders)
                .as("app 业务码 import 了引擎内部实现；只许 api/spi（迁移期共享类型见登记）")
                .isEmpty();
    }

    private static boolean isEnginePackage(String target) {
        return target.startsWith("com.ragagent.modelruntime.")
                || target.startsWith("com.ragagent.retrieval.")
                || target.startsWith("com.ragagent.agentengine.");
    }

    private static List<Path> javaFiles(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(p -> p.toString().endsWith(".java")).toList();
        }
    }

    private static Path findRepoRoot() {
        Path p = Path.of("").toAbsolutePath().normalize();
        while (p != null) {
            if (Files.isDirectory(p.resolve("backend/framework")) && Files.isDirectory(p.resolve("backend/app"))) {
                return p;
            }
            p = p.getParent();
        }
        throw new IllegalStateException("找不到仓库根");
    }
}
