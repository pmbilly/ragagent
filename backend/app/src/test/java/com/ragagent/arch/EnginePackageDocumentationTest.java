package com.ragagent.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** P3：三引擎 package-info 的链接有效性与过期路径棘轮。 */
class EnginePackageDocumentationTest {

    private static final Path REPO = findRepoRoot();
    private static final Path MAIN_JAVA = REPO.resolve("backend");
    private static final Pattern PACKAGE = Pattern.compile("^package\\s+([\\w.]+);", Pattern.MULTILINE);
    private static final Pattern LINK = Pattern.compile("\\{@link(?:plain)?\\s+(com\\.ragagent\\.[\\w.$#]+)");
    private static final List<String> FORBIDDEN = List.of(
            "com.ragagent.agentengine.domain",
            "com.ragagent.modelruntime.domain",
            "com.ragagent.modelruntime.adapter.provider",
            "com.ragagent.agentengine.skills",
            "com.ragagent.modelcontext",
            "com.ragagent.retrieval.api.support");

    @Test
    @DisplayName("package-info 声明与路径一致，FQN 链接可解析，无过期包路径")
    void packageInfoMatchesSources() throws Exception {
        List<String> problems = new ArrayList<>();
        for (Path file : packageInfos()) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            String pkg = packageOf(text);
            Path expected = MAIN_JAVA.relativize(file.getParent());
            String actualPath = expected.toString().replace('\\', '/').replace('/', '.');
            if (pkg == null || !actualPath.endsWith(pkg)) {
                problems.add(file + " package/path mismatch: " + pkg + " vs " + actualPath);
            }
            for (String bad : FORBIDDEN) {
                if (text.contains(bad)) {
                    problems.add(file + " references removed package " + bad);
                }
            }
            Matcher m = LINK.matcher(text);
            while (m.find()) {
                String target = m.group(1).split("#", 2)[0];
                String last = target.substring(target.lastIndexOf('.') + 1);
                if (!last.isEmpty() && Character.isUpperCase(last.charAt(0)) && !resolves(target)) {
                    problems.add(file + " broken link " + target);
                }
            }
        }
        assertThat(problems).as("package-info 漂移").isEmpty();
    }

    @Test
    @DisplayName("本轮关键说明已改写，不保留旧结构叙事")
    void knownStaleNarrativesAreGone() throws Exception {
        assertThat(read("backend/agent-engine/src/main/java/com/ragagent/agentengine/package-info.java"))
                .doesNotContain("仍留根包");
        assertThat(read("backend/model-runtime/src/main/java/com/ragagent/modelruntime/api/package-info.java"))
                .doesNotContain("llm 命名空间");
        assertThat(read("backend/retrieval-engine/src/main/java/com/ragagent/retrieval/api/package-info.java"))
                .doesNotContain("contract");
        assertThat(read("backend/agent-engine/src/main/java/com/ragagent/agentengine/tool/package-info.java"))
                .doesNotContain("contract.pipeline");
    }

    private static List<Path> packageInfos() throws IOException {
        List<Path> out = new ArrayList<>();
        for (String module : List.of("agent-engine", "model-runtime", "retrieval-engine")) {
            Path root = REPO.resolve("backend/" + module + "/src/main/java");
            try (var files = Files.walk(root)) {
                files.filter(p -> p.getFileName().toString().equals("package-info.java")).forEach(out::add);
            }
        }
        return out;
    }

    private static String packageOf(String text) {
        Matcher m = PACKAGE.matcher(text);
        return m.find() ? m.group(1) : null;
    }

    private static boolean resolves(String fqn) {
        String rel = fqn.replace('.', '/');
        List<Path> roots = List.of(
                REPO.resolve("backend/framework/src/main/java"),
                REPO.resolve("backend/model-runtime/src/main/java"),
                REPO.resolve("backend/retrieval-engine/src/main/java"),
                REPO.resolve("backend/agent-engine/src/main/java"),
                REPO.resolve("backend/app/src/main/java"));
        while (true) {
            for (Path root : roots) {
                if (Files.exists(root.resolve(rel + ".java"))) {
                    return true;
                }
            }
            int cut = rel.lastIndexOf('/');
            if (cut <= 0) {
                return false;
            }
            rel = rel.substring(0, cut);
        }
    }

    private static String read(String relative) throws IOException {
        return Files.readString(REPO.resolve(relative), StandardCharsets.UTF_8);
    }

    private static Path findRepoRoot() {
        Path current = Path.of("").toAbsolutePath();
        while (current != null && !Files.exists(current.resolve("backend/app/pom.xml"))) {
            current = current.getParent();
        }
        if (current == null) {
            throw new IllegalStateException("repo root not found");
        }
        return current;
    }
}
