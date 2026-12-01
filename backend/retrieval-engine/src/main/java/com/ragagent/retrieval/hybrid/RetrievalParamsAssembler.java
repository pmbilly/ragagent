package com.ragagent.retrieval.hybrid;

import com.ragagent.retrieval.api.KnowledgeBaseSearchFacts;
import com.ragagent.retrieval.api.SearchParams;
import com.ragagent.retrieval.engine.CompositeRetrieveEngine;
import com.ragagent.retrieval.engine.EngineTypes;
import com.ragagent.retrieval.engine.EngineTypes.RetrieveParams;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;

/**
 * 单个 store 组的基础检索参数装配：FAQ/文档分流按 KB 类型，逐检索器判支持面。
 *
 * <p>查询向量按需现算（经 {@link EmbeddingModelResolver}），组内参数不可变；
 * TopK 覆写由路由层负责，不回写这里的 baseParams。</p>
 */
final class RetrievalParamsAssembler {

    private final BiFunction<String, String, float[]> queryEmbeddings;

    RetrievalParamsAssembler(BiFunction<String, String, float[]> queryEmbeddings) {
        this.queryEmbeddings = queryEmbeddings;
    }

    /**
     * 构建一个 store 组的基础检索参数。FAQ/文档分流是<b>逐 KB</b> 属性（kb.type），
     * 不看主 KB；引擎的 {@code supportRetriever} 决定该组要不要发对应类型。
     */
    List<RetrieveParams> build(CompositeRetrieveEngine engine, KnowledgeBaseSearchFacts primary,
                               List<KnowledgeBaseSearchFacts> groupKbs, SearchParams params,
                               int matchCount) {
        List<RetrieveParams> retrieveParams = new ArrayList<>();

        List<String> faqVectorKbIds = new ArrayList<>();
        List<String> docVectorKbIds = new ArrayList<>();
        List<String> docKeywordKbIds = new ArrayList<>();
        for (KnowledgeBaseSearchFacts kb : groupKbs) {
            boolean kbVector = kb.vectorEnabled();
            boolean kbKeyword = kb.keywordEnabled();
            if (kbVector && !kb.embeddingModelId().isEmpty()) {
                if ("faq".equals(kb.type())) {
                    faqVectorKbIds.add(kb.id());
                } else {
                    docVectorKbIds.add(kb.id());
                }
            }
            // FAQ KB 只走 FAQ 向量索引、没有关键词索引；仅文档型 KB 参与关键词检索。
            if (kbKeyword && !"faq".equals(kb.type())) {
                docKeywordKbIds.add(kb.id());
            }
        }

        if (engine.supportRetriever(EngineTypes.RETRIEVER_VECTOR) && !params.isDisableVectorMatch()
                && (!faqVectorKbIds.isEmpty() || !docVectorKbIds.isEmpty())) {
            float[] embedding = params.getQueryEmbedding() != null
                    && params.getQueryEmbedding().length > 0
                            ? params.getQueryEmbedding()
                            : queryEmbeddings.apply(primary.id(), params.getQueryText());
            // 文档 KB 用默认向量索引；FAQ KB 用 FAQ 索引——各组一份参数，各查各的索引。
            if (!docVectorKbIds.isEmpty()) {
                retrieveParams.add(vectorParams(params, docVectorKbIds, embedding, matchCount, ""));
            }
            if (!faqVectorKbIds.isEmpty()) {
                retrieveParams.add(vectorParams(params, faqVectorKbIds, embedding, matchCount,
                        "faq"));
            }
        }

        if (engine.supportRetriever(EngineTypes.RETRIEVER_KEYWORDS) && !params.isDisableKeywordsMatch()
                && !docKeywordKbIds.isEmpty()) {
            RetrieveParams p = new RetrieveParams();
            p.query = params.getQueryText();
            p.knowledgeBaseIds = docKeywordKbIds;
            p.topK = matchCount;
            p.threshold = params.getKeywordThreshold();
            p.retrieverType = EngineTypes.RETRIEVER_KEYWORDS;
            p.knowledgeIds = params.getKnowledgeIds();
            p.tagIds = params.getTagIds();
            retrieveParams.add(p);
        }
        return retrieveParams;
    }

    private static RetrieveParams vectorParams(SearchParams params, List<String> kbIds,
                                               float[] embedding, int matchCount,
                                               String knowledgeType) {
        RetrieveParams p = new RetrieveParams();
        p.query = params.getQueryText();
        p.embedding = embedding;
        p.knowledgeBaseIds = kbIds;
        p.topK = matchCount;
        p.threshold = params.getVectorThreshold();
        p.retrieverType = EngineTypes.RETRIEVER_VECTOR;
        p.knowledgeIds = params.getKnowledgeIds();
        p.tagIds = params.getTagIds();
        p.knowledgeType = knowledgeType;
        return p;
    }

    /** 所有组的基础检索参数都为空（无可检索管道）。 */
    static boolean allBaseParamsEmpty(List<HybridSearchService.StoreGroup> groups) {
        for (HybridSearchService.StoreGroup g : groups) {
            if (!g.baseParams.isEmpty()) {
                return false;
            }
        }
        return true;
    }
}
