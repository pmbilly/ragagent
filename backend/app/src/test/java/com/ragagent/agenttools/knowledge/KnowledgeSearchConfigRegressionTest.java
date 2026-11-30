package com.ragagent.agenttools.knowledge;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.agentengine.api.ToolRequest;
import com.ragagent.agenttools.knowledge.KnowledgeSearchTool.HybridParams;
import com.ragagent.agenttools.knowledge.KnowledgeSearchTool.RankResult;
import com.ragagent.agenttools.knowledge.KnowledgeSearchTool.SearchConfig;
import com.ragagent.agenttools.knowledge.KnowledgeSearchTool.SearchResultView;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.knowledge.api.SearchTarget;
import com.ragagent.modelruntime.api.ToolResult;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class KnowledgeSearchConfigRegressionTest {

    private static ToolRequest request(String query) {
        var args = JsonMappers.lenient().createObjectNode();
        args.putArray("queries").add(query);
        return ToolRequest.of(args);
    }

    @Test
    void explicitTopKAndZeroRecallThresholdsReachHybridBackend() {
        KnowledgeSearchRecordingTest.FakeBackend backend = KnowledgeSearchRecordingTest.kbSvc();
        AtomicReference<HybridParams> captured = new AtomicReference<>();
        backend.hybridFn = (ignored, params) -> {
            captured.set(params);
            return List.of();
        };
        KnowledgeSearchTool tool = new KnowledgeSearchTool(backend,
                KnowledgeSearchRecordingTest.chunkSvc(), null, null,
                KnowledgeSearchRecordingTest.skb1Targets(),
                new SearchConfig(10, 0.0, 0.0, 3, 0.0, false, 0.0, 0.0));

        ToolResult result = tool.execute(request("What is RAG retrieval?"));

        assertThat(result.isSuccess()).as(result.getError()).isTrue();
        assertThat(captured.get().matchCount()).isEqualTo(10);
        assertThat(captured.get().vectorThreshold()).isZero();
        assertThat(captured.get().keywordThreshold()).isZero();
    }

    @Test
    void rerankTopKLimitsResultsIndependentlyFromEmbeddingTopK() {
        KnowledgeSearchRecordingTest.FakeBackend backend = KnowledgeSearchRecordingTest.kbSvc();
        KnowledgeSearchTool tool = new KnowledgeSearchTool(backend,
                KnowledgeSearchRecordingTest.chunkSvc(), null, null,
                KnowledgeSearchRecordingTest.skb1Targets(),
                new SearchConfig(10, 0.0, 0.0, 2, 0.0, false, 0.0, 0.0));

        ToolResult result = tool.execute(request("What is RAG retrieval?"));

        assertThat(result.isSuccess()).as(result.getError()).isTrue();
        assertThat(result.getData()).isInstanceOf(java.util.Map.class);
        assertThat(((java.util.Map<?, ?>) result.getData()).get("count")).isEqualTo(2);
    }

    @Test
    void zeroAndNegativeRerankThresholdsAreNotReplacedByDefault() {
        for (double threshold : new double[] {0.0, -0.5}) {
            KnowledgeSearchRecordingTest.FakeBackend backend = KnowledgeSearchRecordingTest.kbSvc();
            KnowledgeSearchRecordingTest.FakeReranker reranker =
                    new KnowledgeSearchRecordingTest.FakeReranker(
                            List.of(new RankResult(0, threshold)), null);
            KnowledgeSearchTool tool = new KnowledgeSearchTool(backend,
                    KnowledgeSearchRecordingTest.chunkSvc(), null, reranker,
                    KnowledgeSearchRecordingTest.skb1Targets(),
                    new SearchConfig(10, 0.0, 0.0, 2, threshold, false, 0.0, 0.0));

            ToolResult result = tool.execute(request("What is RAG retrieval?"));

            assertThat(result.isSuccess()).as(result.getError()).isTrue();
            assertThat(((java.util.Map<?, ?>) result.getData()).get("count"))
                    .as("threshold=%s 的边界分必须保留", threshold).isEqualTo(1);
        }
    }

    @Test
    void faqPriorityBoostAndDirectAnswerThresholdAffectToolOutput() {
        KnowledgeSearchRecordingTest.FakeBackend backend = KnowledgeSearchRecordingTest.kbSvc();
        SearchResultView faq = new SearchResultView();
        faq.id = "sf1";
        faq.content = "Press the red button.";
        faq.knowledgeId = "skd2";
        faq.knowledgeBaseId = "skb3";
        faq.knowledgeTitle = "运维 FAQ";
        faq.chunkType = "faq";
        faq.score = 0.5;
        backend.hybrid.put("skb3|pipeline reset", List.of(faq));
        backend.hybrid.put("skb1|pipeline reset", List.of(
                KnowledgeSearchRecordingTest.result("sc1", "skd1", "skb1", "RAG Guide", 0,
                        "Document result", 0.9, 0)));
        SearchTarget.SearchTargets targets = new SearchTarget.SearchTargets(List.of(
                SearchTarget.wholeKb("skb1", 10002), SearchTarget.wholeKb("skb3", 10002)));
        KnowledgeSearchTool tool = new KnowledgeSearchTool(backend,
                KnowledgeSearchRecordingTest.chunkSvc(), null, null, targets,
                new SearchConfig(10, 0.0, 0.0, 5, 0.0, true, 0.55, 1.2));

        ToolResult result = tool.execute(request("pipeline reset"));

        assertThat(result.isSuccess()).as(result.getError()).isTrue();
        assertThat(result.getOutput()).contains("faqId=\"sf1\"", "score=\"0.600\"", "match=\"exact\"");
        assertThat(result.getOutput().indexOf("faqId=\"sf1\""))
                .as("FAQ 优先开启后排在文档结果前")
                .isLessThan(result.getOutput().indexOf("chunkId=\"sc1\""));
    }
}
