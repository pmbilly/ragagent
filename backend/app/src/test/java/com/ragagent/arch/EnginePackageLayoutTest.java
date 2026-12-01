package com.ragagent.arch;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** P3：三引擎包布局棘轮——已收敛的目录不得回退。 */
class EnginePackageLayoutTest {

    private static final Path REPO = findRepoRoot();
    private static final Path AGENT = REPO.resolve("backend/agent-engine/src/main/java/com/ragagent/agentengine");
    private static final Path MODEL = REPO.resolve("backend/model-runtime/src/main/java/com/ragagent/modelruntime");
    private static final Path RETRIEVAL = REPO.resolve("backend/retrieval-engine/src/main/java/com/ragagent/retrieval");

    @Test
    @DisplayName("两个 domain 包与 adapter.provider 双树已删除")
    void removedPackagesStayRemoved() {
        assertThat(AGENT.resolve("domain")).doesNotExist();
        assertThat(MODEL.resolve("domain")).doesNotExist();
        assertThat(MODEL.resolve("adapter/provider")).doesNotExist();
    }

    @Test
    @DisplayName("agent 根包只留模块装配入口")
    void agentRootOnlyKeepsFactory() throws Exception {
        Set<String> root = new TreeSet<>();
        try (var files = Files.list(AGENT)) {
            files.filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> !p.getFileName().toString().equals("package-info.java"))
                    .forEach(p -> root.add(p.getFileName().toString()));
        }
        assertThat(root).containsExactly("AgentEngineFactoryImpl.java");
    }

    @Test
    @DisplayName("retrieval 根包不堆 Hybrid 服务，SearchTextUtil 在 api.support")
    void retrievalRootAndApiAreClean() throws Exception {
        try (var files = Files.list(RETRIEVAL)) {
            List<String> root = files.filter(p -> p.toString().endsWith(".java"))
                    .map(p -> p.getFileName().toString()).toList();
            assertThat(root).noneMatch(n -> n.startsWith("Hybrid"));
        }
        assertThat(RETRIEVAL.resolve("api/SearchTextUtil.java")).doesNotExist();
        assertThat(RETRIEVAL.resolve("api/support/SearchTextUtil.java")).doesNotExist();
        assertThat(REPO.resolve("backend/framework/src/main/java/com/ragagent/framework/text/SearchTextUtil.java"))
                .exists();
    }

    @Test
    @DisplayName("三种启用检索驱动包结构对称；model provider 只有一棵树")
    void engineAndProviderTreesAreSymmetric() {
        assertThat(RETRIEVAL.resolve("engine/pgvector/PgVectorRetrieveRepository.java")).exists();
        assertThat(RETRIEVAL.resolve("engine/pgvector/PgVectorEngineRepository.java")).exists();
        assertThat(RETRIEVAL.resolve("engine/elasticsearch/ElasticsearchV8RetrieveRepository.java")).exists();
        assertThat(RETRIEVAL.resolve("engine/milvus/MilvusRetrieveRepository.java")).exists();
        assertThat(MODEL.resolve("adapter")).doesNotExist();
        assertThat(AGENT.resolve("spi/SkillRecord.java")).exists();
        assertThat(MODEL.resolve("provider/chat")).exists();
        assertThat(MODEL.resolve("provider/anthropic")).exists();
        assertThat(MODEL.resolve("provider/asr")).exists();
        assertThat(MODEL.resolve("provider/vlm")).exists();
    }

    @Test
    @DisplayName("agent SPI 与 retrieval SPI 存在")
    void spiPackagesExist() {
        assertThat(AGENT.resolve("spi")).exists();
        assertThat(RETRIEVAL.resolve("spi")).exists();
        assertThat(AGENT.resolve("react/AgentEngine.java")).exists();
        assertThat(AGENT.resolve("context")).exists();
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
