package com.ragagent.knowledge.adapter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.pagination.PageResult;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.api.catalog.ChunkFaqReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeBaseReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeBaseWritePort;
import com.ragagent.knowledge.api.catalog.KnowledgeContentWritePort;
import com.ragagent.knowledge.api.catalog.KnowledgeDeletePort;
import com.ragagent.knowledge.api.catalog.KnowledgeEntryReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeIngestLookupPort;
import com.ragagent.knowledge.api.chunk.ChunkPageView;
import com.ragagent.knowledge.api.chunk.ChunkRowView;
import com.ragagent.knowledge.api.chunk.FaqEntryPageView;
import com.ragagent.knowledge.api.chunk.FaqEntryView;
import com.ragagent.knowledge.api.chunk.KnowledgeRowView;
import com.ragagent.knowledge.api.chunk.KnowledgeTagView;
import com.ragagent.knowledge.api.kb.KnowledgeBaseRowView;
import com.ragagent.knowledge.api.kb.KnowledgePageView;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.domain.KnowledgeTag;
import com.ragagent.knowledge.dto.faq.FaqEntry;
import com.ragagent.knowledge.repository.ChunkRepository;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import com.ragagent.knowledge.repository.KnowledgeTagRepository;
import com.ragagent.knowledge.service.base.KnowledgeBaseCommandService;
import com.ragagent.knowledge.service.base.KnowledgeBaseQueryService;
import com.ragagent.knowledge.service.document.DocumentImportService;
import com.ragagent.knowledge.service.document.DocumentQueryService;
import com.ragagent.knowledge.service.document.KnowledgeRecycleService;
import com.ragagent.knowledge.service.faq.FaqEntryQueryService;
import com.ragagent.knowledge.service.management.KnowledgeTagService;
import com.ragagent.knowledge.storage.TenantFileStorage;
import com.ragagent.knowledge.support.ChunkRowViews;
import com.ragagent.knowledge.support.KnowledgeBaseRowViews;
import com.ragagent.knowledge.support.KnowledgeRowViews;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * knowledge 目录窄端口的域侧实现：读写逐字转发域内用例服务与仓储，
 * 不新增缓冲、不改异常口径（409 重复冲突等由服务原样抛出）。
 */
@Component
public class KnowledgeCatalogAdapter implements KnowledgeEntryReadPort, ChunkFaqReadPort,
        KnowledgeBaseReadPort, KnowledgeBaseWritePort, KnowledgeIngestLookupPort,
        KnowledgeContentWritePort, KnowledgeDeletePort {

    private static final ObjectMapper METADATA_MAPPER = JsonMappers.lenient();


    private final DocumentQueryService documentQuery;
    private final DocumentImportService documentImport;
    private final KnowledgeBaseQueryService kbQueryService;
    private final KnowledgeBaseCommandService kbCommandService;
    private final KnowledgeRepository knowledgeRepository;
    private final KnowledgeTagService knowledgeTagService;
    private final KnowledgeTagRepository knowledgeTagRepository;
    private final TenantFileStorage tenantFileStorage;
    private final ChunkRepository chunkRepository;
    private final FaqEntryQueryService faqEntryQueryService;
    private final KnowledgeRecycleService recycleService;

    public KnowledgeCatalogAdapter(DocumentQueryService documentQuery,
                                   DocumentImportService documentImport,
                                   KnowledgeBaseQueryService kbQueryService,
                                   KnowledgeBaseCommandService kbCommandService,
                                   KnowledgeRepository knowledgeRepository,
                                   KnowledgeTagService knowledgeTagService,
                                   KnowledgeTagRepository knowledgeTagRepository,
                                   TenantFileStorage tenantFileStorage,
                                   ChunkRepository chunkRepository,
                                   FaqEntryQueryService faqEntryQueryService,
                                   KnowledgeRecycleService recycleService) {
        this.documentQuery = documentQuery;
        this.documentImport = documentImport;
        this.kbQueryService = kbQueryService;
        this.kbCommandService = kbCommandService;
        this.knowledgeRepository = knowledgeRepository;
        this.knowledgeTagService = knowledgeTagService;
        this.knowledgeTagRepository = knowledgeTagRepository;
        this.tenantFileStorage = tenantFileStorage;
        this.chunkRepository = chunkRepository;
        this.faqEntryQueryService = faqEntryQueryService;
        this.recycleService = recycleService;
    }

    @Override
    public KnowledgeRowView getKnowledgeByIdOnly(String id) {
        return KnowledgeRowViews.rowView(documentQuery.getKnowledgeByIdOnly(id));
    }

    @Override
    public List<KnowledgeRowView> getKnowledgeBatch(long tenantId, List<String> ids) {
        return KnowledgeRowViews.rowViews(documentQuery.getKnowledgeBatch(tenantId, ids));
    }

    @Override
    public List<KnowledgeRowView> getKnowledgeBatchWithSharedAccess(long tenantId, List<String> ids) {
        return KnowledgeRowViews.rowViews(documentQuery.getKnowledgeBatchWithSharedAccess(tenantId, ids));
    }

    @Override
    public KnowledgeRowView getKnowledgeInTenant(long tenantId, String id) {
        return KnowledgeRowViews.rowView(documentQuery.getKnowledgeInTenant(tenantId, id));
    }

    @Override
    public List<String> listKnowledgeIdsByTagIds(long tenantId, String kbId, List<String> tagIds) {
        if (tagIds == null || tagIds.isEmpty()) {
            return List.of();
        }
        return knowledgeTagRepository.listKnowledgeIdsByTagIds(tenantId, kbId, tagIds);
    }

    @Override
    public KnowledgePageView listKnowledge(String kbId, long page, long pageSize,
            String keyword, String parseStatus, String fileType,
            String folderPath, boolean folderPresent) {
        return KnowledgeRowViews.pageView(documentQuery.listKnowledge(kbId, page, pageSize, keyword, parseStatus,
                fileType, folderPath, folderPresent));
    }

    @Override
    public String deleteKnowledge(String id) {
        return recycleService.recycleOne(id);
    }

    @Override
    public KnowledgeRowView createFromPassageSync(String kbId, List<String> passages, String channel) {
        return KnowledgeRowViews.rowView(documentImport.createFromPassageSync(kbId, passages, channel));
    }

    @Override
    public KnowledgeRowView createFromFile(String kbId, byte[] fileContent, String fileName,
            String displayName, Object customMetadata, String channel) {
        return KnowledgeRowViews.rowView(documentImport.createFromFile(kbId, fileContent, fileName,
                displayName, JsonMappers.toJsonNode(customMetadata), channel));
    }

    @Override
    public ChunkRowView getChunkByIdOnly(String id) {
        return ChunkRowViews.rowView(chunkRepository.getChunkByIdOnly(id));
    }

    @Override
    public List<ChunkRowView> listChunksById(List<String> ids) {
        return ChunkRowViews.rowViews(chunkRepository.listChunksById(ids));
    }

    @Override
    public List<ChunkRowView> listChunkByParentId(String parentId) {
        return ChunkRowViews.rowViews(chunkRepository.listChunkByParentId(parentId));
    }

    @Override
    public List<ChunkRowView> listChunksByParentIDs(List<String> parentIds) {
        return ChunkRowViews.rowViews(chunkRepository.listChunksByParentIDs(parentIds));
    }

    @Override
    public ChunkPageView listPagedChunksByKnowledgeId(long tenantId, String knowledgeId,
            int offset, int limit, List<String> chunkTypes, List<String> tagIds,
            String keyword, String searchField, String sortOrder,
            String knowledgeType, Boolean isEnabled) {
        return ChunkRowViews.pageView(chunkRepository.listPagedChunksByKnowledgeId(tenantId, knowledgeId,
                offset, limit, chunkTypes, tagIds, keyword, searchField, sortOrder,
                knowledgeType, isEnabled));
    }

    @Override
    public FaqEntryPageView listFaqEntries(String kbId, int page, int pageSize,
            List<String> tagUuids, long legacyTagSeqId,
            String keyword, String searchField, String sortOrder, Boolean isEnabled) {
        PageResult<FaqEntry> domain = faqEntryQueryService.listEntries(kbId, page, pageSize, tagUuids,
                legacyTagSeqId, keyword, searchField, sortOrder, isEnabled);
        if (domain == null) {
            return null;
        }
        List<FaqEntryView> items = domain.items() == null ? null
                : domain.items().stream().map(KnowledgeCatalogAdapter::toFaqEntryView).toList();
        return new FaqEntryPageView(items, domain.page(), domain.pageSize(), domain.total());
    }

    /** 域内 FAQ 条目 dto → 契约视图（字段＝契约面实际用度；null 透传）。 */
    static FaqEntryView toFaqEntryView(FaqEntry e) {
        if (e == null) {
            return null;
        }
        return new FaqEntryView(e.chunkId(), e.knowledgeBaseId(), e.knowledgeId(),
                e.standardQuestion(), e.similarQuestions(), e.answers(), e.createdAt());
    }

    @Override
    public byte[] readKnowledgeFile(long tenantId, String filePath) {
        return tenantFileStorage.read(tenantId, filePath);
    }

    @Override
    public KnowledgeBaseRowView getKnowledgeBase(String id) {
        return KnowledgeBaseRowViews.rowView(kbQueryService.getKnowledgeBase(id));
    }

    @Override
    public KnowledgeBaseRowView createKnowledgeBase(KnowledgeBaseRowView kb) {
        KnowledgeBase saved = kbCommandService.createKnowledgeBase(KnowledgeBaseRowViews.toEntity(kb));
        KnowledgeBaseRowViews.copyInto(kb, saved);
        return KnowledgeBaseRowViews.rowView(saved);
    }

    @Override
    public List<KnowledgeBaseRowView> listKnowledgeBases(String creator) {
        return KnowledgeBaseRowViews.rowViews(kbQueryService.listKnowledgeBases(creator));
    }

    @Override
    public KnowledgeBaseRowView getAllTenantById(String id) {
        return KnowledgeBaseRowViews.rowView(kbQueryService.getAllTenantById(id));
    }

    @Override
    public void deleteKnowledgeBase(String id) {
        kbCommandService.deleteKnowledgeBase(id);
    }

    @Override
    public KnowledgeBaseRowView requireKbAccess(String kbId) {
        return KnowledgeBaseRowViews.rowView(kbQueryService.requireKbAccess(kbId));
    }

    @Override
    public String retrieveDriver() {
        return kbQueryService.retrieveDriver();
    }

    @Override
    public void updateKnowledgeBase(KnowledgeBaseRowView kb) {
        kbCommandService.updateKnowledgeBaseEntity(KnowledgeBaseRowViews.toEntity(kb));
    }

    @Override
    public boolean hasFiles(String kbId) {
        return knowledgeRepository.hasActiveByKnowledgeBaseId(kbId, TenantContext.currentTenantId());
    }

    // ── 摄取写面（SQL 与查询口径自 datasource 侧 verbatim 搬入） ──

    @Override
    public KnowledgeBaseRowView findKnowledgeBaseRow(String kbId) {
        return KnowledgeBaseRowViews.rowView(kbQueryService.findByIdOnly(kbId));
    }

    @Override
    public KnowledgeRowView findKnowledgeByExternalId(long tenantId, String kbId, String dataSourceId, String externalId) {
        return KnowledgeRowViews.rowView(
                knowledgeRepository.findByExternalId(tenantId, kbId, dataSourceId, externalId));
    }

    @Override
    public List<KnowledgeRowView> listKnowledgeByMetadataPrefix(long tenantId, String kbId,
            String metadataKey, String rawPrefix) {
        return KnowledgeRowViews.rowViews(
                knowledgeRepository.listByMetadataPrefix(tenantId, kbId, metadataKey, rawPrefix));
    }

    @Override
    public List<KnowledgeRowView> listKnowledgeLive(long tenantId, String kbId) {
        return KnowledgeRowViews.rowViews(knowledgeRepository.listLive(tenantId, kbId));
    }

    @Override
    public KnowledgeRowView findKnowledgeByHash(String kbId, String fileHash, String fileType) {
        return KnowledgeRowViews.rowView(knowledgeRepository.findByHash(kbId, fileHash, fileType));
    }

    @Override
    public void insertKnowledge(KnowledgeRowView knowledge) {
        knowledgeRepository.insert(KnowledgeRowViews.toEntity(knowledge));
    }

    @Override
    public String saveKnowledgeFile(long tenantId, String knowledgeId, String fileName, byte[] content) {
        return tenantFileStorage.save(tenantId, knowledgeId, fileName, content);
    }

    @Override
    public void deleteKnowledgeFile(long tenantId, String knowledgeId, String filePath) {
        tenantFileStorage.delete(tenantId, knowledgeId, filePath);
    }

    @Override
    public void updateKnowledgeMetadataRow(KnowledgeRowView knowledge, Map<String, String> metadata) {
        knowledgeRepository.updateMetadataRow(knowledge.getId(), knowledge.getTenantId(),
                metadataNode(metadata));
    }

    @Override
    public void softDeleteKnowledgeFull(String knowledgeId, long tenantId, OffsetDateTime now) {
        // 同步 worker 没有租户上下文，走显式租户的回收用例（软删 + 文件/图片/索引清理）。
        recycleService.recycleForTenant(tenantId, knowledgeId, now);
    }

    @Override
    public void hardDeleteKnowledge(String knowledgeId, long tenantId) {
        recycleService.recycleForTenant(tenantId, knowledgeId, OffsetDateTime.now(ZoneOffset.UTC));
        knowledgeRepository.hardDelete(knowledgeId, tenantId);
    }

    @Override
    public void hardDeleteKnowledgeBatch(long tenantId, List<String> knowledgeIds) {
        if (knowledgeIds != null) {
            OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
            for (String id : knowledgeIds) {
                recycleService.recycleForTenant(tenantId, id, now);
            }
        }
        knowledgeRepository.hardDeleteBatch(tenantId, knowledgeIds);
    }

    @Override
    public KnowledgeTagView createKnowledgeTag(String kbId, String name, String color, int sortOrder) {
        return tagView(knowledgeTagService.createTag(kbId, name, color, sortOrder));
    }

    /** 实体 → L1 视图（域内投影；空透传）。 */
    private static KnowledgeTagView tagView(KnowledgeTag t) {
        if (t == null) {
            return null;
        }
        return new KnowledgeTagView(t.getId(), t.getKnowledgeBaseId(), t.getTenantId(),
                t.getName(), t.getColor(), t.getSortOrder());
    }

    @Override
    public KnowledgeTagView findKnowledgeTagByName(long tenantId, String kbId, String name) {
        return tagView(knowledgeTagRepository.getByName(tenantId, kbId, name));
    }

    /** metadata map → JSON 节点（自 datasource 侧 verbatim 搬入）。 */
    private static JsonNode metadataNode(Map<String, String> metadata) {
        ObjectNode node = METADATA_MAPPER.createObjectNode();
        if (metadata != null) {
            for (Map.Entry<String, String> e : metadata.entrySet()) {
                node.put(e.getKey(), e.getValue() == null ? "" : e.getValue());
            }
        }
        return node;
    }


}
