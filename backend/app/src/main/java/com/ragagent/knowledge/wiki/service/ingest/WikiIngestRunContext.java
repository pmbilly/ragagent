package com.ragagent.knowledge.wiki.service.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.api.chunk.KnowledgeSpanPort;
import com.ragagent.knowledge.api.kb.KnowledgeBaseView;
import com.ragagent.knowledge.wiki.WikiConstants;
import com.ragagent.knowledge.wiki.domain.WikiConfig;
import com.ragagent.knowledge.wiki.domain.WikiExtractionGranularity;
import com.ragagent.knowledge.wiki.domain.page.WikiPageLite;
import com.ragagent.knowledge.wiki.repository.TaskPendingOpsRepository;
import com.ragagent.knowledge.wiki.repository.ingest.WikiFinalizeLock;
import com.ragagent.knowledge.wiki.service.WikiModelResolver;
import com.ragagent.knowledge.wiki.service.ingest.support.WikiBatchContext;
import com.ragagent.knowledge.wiki.service.page.WikiPageService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * run/finalize 共享的运行上下文：在阶段上下文之外补上模型解析、待办仓储与 finalize 锁，
 * 并提供批次懒加载视图的构造。
 *
 * <p>构造器只收真实协作者（不装 handler 的全部字段）；map/reduce 仍只依赖
 * {@link WikiIngestStageContext}。</p>
 */
final class WikiIngestRunContext {

    private static final Logger log = LoggerFactory.getLogger(WikiIngestRunContext.class);

    final WikiIngestStageContext stage;
    final WikiIngestService ingestService;
    final WikiPageService wikiService;
    final WikiIngestCitePipeline citePipeline;
    final WikiIngestDedupService dedupService;
    final KnowledgeSpanPort spans;
    final WikiIngestTaxonomy taxonomy;
    final WikiModelResolver modelResolver;
    final TaskPendingOpsRepository pendingRepo;
    final WikiFinalizeLock finalizeLock;

    WikiIngestRunContext(WikiIngestStageContext stage, WikiIngestTaxonomy taxonomy,
            WikiModelResolver modelResolver, TaskPendingOpsRepository pendingRepo,
            WikiFinalizeLock finalizeLock) {
        this.stage = stage;
        this.ingestService = stage.ingestService;
        this.wikiService = stage.wikiService;
        this.citePipeline = stage.citePipeline;
        this.dedupService = stage.dedupService;
        this.spans = stage.spans;
        this.taxonomy = taxonomy;
        this.modelResolver = modelResolver;
        this.pendingRepo = pendingRepo;
        this.finalizeLock = finalizeLock;
    }

    KnowledgeBaseView getKnowledgeBaseByIdOnly(String kbId) {
        return stage.getKnowledgeBaseByIdOnly(kbId);
    }

    /**
     * 构造本次运行使用的<b>懒加载</b> fetcher。
     *
     * <p>这些取代了旧的"先全量 ListAllPages 转储"：不再一上来就把约 100MB 的行
     * 拉进内存（然后再遍历好几遍），调用方只为它<b>真正碰过</b>的 slug / knowledge id
     * 付费。缓存命中让单次运行内的重复查询免费。缓存是<b>逐次调用</b>的
     * （用锁保证并发安全），因此每个任务拿到一份全新、隔离的视图。</p>
     */
    public WikiBatchContext newWikiBatchContext(String kbId, WikiConfig wikiConfig) {
        Object fetchMu = new Object();
        // slug -> title；"" 表示"确认查无此页"
        Map<String, String> slugTitleCache = new LinkedHashMap<>();
        // kid -> content；"" 表示"确认查无摘要"
        Map<String, String> summaryKidCache = new LinkedHashMap<>();

        WikiBatchContext batchCtx = new WikiBatchContext();
        batchCtx.setSlugTitle(slug -> {
            Map<String, String> m = resolveSlugs(kbId, List.of(slug), slugTitleCache, fetchMu);
            return m.getOrDefault(slug, "");
        });
        batchCtx.setSlugTitleMany(slugs -> resolveSlugs(kbId, slugs, slugTitleCache, fetchMu));
        batchCtx.setSummaryContentByKnowledgeId(kid -> {
            Map<String, String> m = resolveSummaries(kbId, List.of(kid), summaryKidCache, fetchMu);
            return m.getOrDefault(kid, "");
        });

        String granularity = WikiExtractionGranularity.STANDARD.value();
        String contentInstructions = "";
        String extractionInstructions = "";
        if (wikiConfig != null) {
            granularity = wikiConfig.normalizedExtractionGranularity();
            contentInstructions = wikiConfig.getContentInstructions();
            extractionInstructions = wikiConfig.getExtractionInstructions();
        }
        batchCtx.setExtractionGranularity(granularityFrom(granularity));
        batchCtx.setContentInstructions(contentInstructions);
        batchCtx.setExtractionInstructions(extractionInstructions);
        return batchCtx;
    }

    private Map<String, String> resolveSlugs(String kbId, List<String> slugs,
            Map<String, String> slugTitleCache, Object fetchMu) {
        List<String> need = new ArrayList<>();
        synchronized (fetchMu) {
            for (String slug : slugs) {
                if (!slugTitleCache.containsKey(slug)) {
                    need.add(slug);
                }
            }
        }

        if (!need.isEmpty()) {
            Map<String, WikiPageLite> pages = Map.of();
            try {
                Map<String, WikiPageLite> fetched = wikiService.listBySlugs(
                        IdCodec.required(kbId, "knowledge_base_id"), need);
                if (fetched != null) {
                    pages = fetched;
                }
            } catch (Exception e) {
                log.warn("wiki ingest: ListBySlugs({} slugs) failed", need.size(), e);
            }
            synchronized (fetchMu) {
                for (String slug : need) {
                    WikiPageLite p = pages.get(slug);
                    if (p != null) {
                        if (WikiConstants.STATUS_ARCHIVED.equals(p.getStatus())
                                || WikiConstants.PAGE_TYPE_INDEX.equals(p.getPageType())) {
                            // 归档 / 系统页在标题解析表里视为"不存在"：
                            // cleanDeadLinks 不该链到它们，也不该把它们当作交叉链接候选。
                            slugTitleCache.put(slug, "");
                            continue;
                        }
                        slugTitleCache.put(slug, p.getTitle());
                    } else {
                        slugTitleCache.put(slug, "");
                    }
                }
            }
        }

        Map<String, String> out = new LinkedHashMap<>();
        synchronized (fetchMu) {
            for (String slug : slugs) {
                String title = slugTitleCache.get(slug);
                if (title != null && !title.isEmpty()) {
                    out.put(slug, title);
                }
            }
        }
        return out;
    }

    private Map<String, String> resolveSummaries(String kbId, List<String> kids,
            Map<String, String> summaryKidCache, Object fetchMu) {
        List<String> need = new ArrayList<>();
        synchronized (fetchMu) {
            for (String kid : kids) {
                if (!summaryKidCache.containsKey(kid)) {
                    need.add(kid);
                }
            }
        }

        if (!need.isEmpty()) {
            Map<String, String> contents = Map.of();
            try {
                Map<String, String> fetched = wikiService.listSummariesByKnowledgeIDs(
                        IdCodec.required(kbId, "knowledge_base_id"), need.stream()
                                .map(kid -> IdCodec.required(kid, "knowledge_id"))
                                .toList());
                if (fetched != null) {
                    contents = fetched;
                }
            } catch (Exception e) {
                log.warn("wiki ingest: ListSummariesByKnowledgeIDs({} kids) failed", need.size(), e);
            }
            synchronized (fetchMu) {
                for (String kid : need) {
                    String c = contents.get(kid);
                    summaryKidCache.put(kid, c == null ? "" : c);
                }
            }
        }

        Map<String, String> out = new LinkedHashMap<>();
        synchronized (fetchMu) {
            for (String kid : kids) {
                String content = summaryKidCache.get(kid);
                if (content != null && !content.isEmpty()) {
                    out.put(kid, content);
                }
            }
        }
        return out;
    }

    /**
     * String → 枚举的取值映射。
     *
     * <p>{@code WikiConfig} 的字段是 String（空串表示未配置），
     * 而 {@link WikiBatchContext} 的字段是枚举（消费方可以假定它是三个合法值之一，
     * 因为 {@code normalizedExtractionGranularity()} 已经归一化过）。
     * 这里做最后一次显式映射，而不是 {@code valueOf(大写)}——后者会让
     * "归一化漏了一处"表现为 {@code IllegalArgumentException} 而不是静默回落。</p>
     */
    static WikiExtractionGranularity granularityFrom(String normalized) {
        for (WikiExtractionGranularity g : WikiExtractionGranularity.values()) {
            if (g.value().equals(normalized)) {
                return g;
            }
        }
        return WikiExtractionGranularity.STANDARD;
    }

    static WikiConfig wikiConfigOf(KnowledgeBaseView kb) {
        JsonNode node = JsonMappers.toJsonNode(kb == null ? null : kb.getWikiConfig());
        if (node == null || node.isNull()) {
            return null;
        }
        return node.isTextual()
                ? WikiConfig.fromJson(node.asText())
                : WikiConfig.fromJson(node.toString());
    }

    static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
