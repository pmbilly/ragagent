package com.ragagent.knowledge.service.management;

import com.ragagent.audit.api.ActivityAuditRecorder;
import com.ragagent.audit.api.AuditAction;
import com.ragagent.audit.api.AuditWritePort;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.pagination.PageResult;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantContextSnapshot;
import com.ragagent.framework.tenant.TenantScope;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.domain.Chunk;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.domain.KnowledgeTag;
import com.ragagent.knowledge.domain.KnowledgeTagReferenceCount;
import com.ragagent.knowledge.dto.tag.KnowledgeTagWithStats;
import com.ragagent.knowledge.index.KnowledgeVectorWrites;
import com.ragagent.knowledge.repository.ChunkRepository;
import com.ragagent.knowledge.repository.FaqChunkRepository;
import com.ragagent.knowledge.repository.KnowledgeTagRepository;
import com.ragagent.knowledge.service.base.KnowledgeBaseQueryService;
import com.ragagent.knowledge.service.dispatch.KnowledgeTaskRunner;
import com.ragagent.modelruntime.api.ModelRuntime;
import com.ragagent.retrieval.api.IndexEngine;
import com.ragagent.retrieval.api.VectorIndexStore;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * <h2>路由链与 Java 落地</h2>
 * GET = g.Viewer() + KBAccessRead；POST/PUT/DELETE = g.OwnedKBOrAdmin +
 * KBAccessWrite（**无角色门**）。路由级守卫在 {@link com.ragagent.knowledge.service.access.ChunkAccessGuard}
 * （{@code requireKbAccess} / {@code requireOwnedKbInCallerSpace}，控制器调用）；
 * 本类只承担 service 层语义。
 * <ul>
 *   <li>service 层 AppError → 信封（BizException 直通）：重复名 409 "标签名称已存在"、
 *       空名 400 "标签名称不能为空"、requireKBWrite 403 "无权修改该知识库"、
 *       标签不属于当前知识库 403 "标签不属于当前知识库"、
 *       force 删除仍有引用 400 "标签仍有知识或FAQ条目引用，无法删除"、
 *       排除项校验族（仅 FAQ 型 400 / 跨库 403 / 缺失 404）。</li>
 *       {@link IllegalStateException} → 控制器本地 handler 输出 500 code=1007
 *       "Internal server error" 无 details 键（FAQ 同款，契约样例锁定）。</li>
 * </ul>
 * <h2>实现边界</h2>
 * <ul>
 *       （TypeKnowledgeListDelete / TypeIndexDelete）：Java 侧索引删除 no-op
 *       （向量索引随检索引擎批），document 型 KB 的 knowledge 文件异步删除同样
 *       不落地——HTTP 契约（{"success":true}）与 FAQ 型 chunk 的同步删除路径一致。</li>
 *   <li>org-share / shared-agent 授予路径未实现（见 HANDOFF 11.1 第 1 条）。</li>
 * </ul>
 */
@Service
public class KnowledgeTagService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeTagService.class);
    /** 未打标签的 FAQ 条目统一显示名。 */
    public static final String UNTAGGED_TAG_NAME = "未分类";

    private static final String SCOPE_KNOWLEDGE_BASE = "knowledge_base";

    private final KnowledgeBaseQueryService kbService;
    private final KnowledgeTagRepository tagRepo;
    private final FaqChunkRepository faqChunkRepository;
    private final ChunkRepository chunkRepo;
    private final ActivityAuditRecorder activityAudit;
    /** 向量索引回收。 */
    private final VectorIndexStore vectorStore;
    /** 绑定 store 的向量写路由（绑定 KB 的索引清理走引擎口）。 */
    private final KnowledgeVectorWrites vectorWrites;
    /** 引擎路径删除需要的维度解析（照 deleteKnowledgeVectors 的取数口径）。 */
    private final ModelRuntime modelRuntimeAssembler;
    /** 标签下文档的批量删除：直接依赖 {@code KnowledgeBatchOpsService}。 */
    private final KnowledgeBatchOpsService batchOpsService;

    private static final int INDEX_DELETE_BATCH_SIZE = 100;
    /** 后台任务执行器（统一命名与关停）。 */
    private final KnowledgeTaskRunner taskExecutor;


    public KnowledgeTagService(FaqChunkRepository faqChunkRepository,
                               KnowledgeTaskRunner taskExecutor, KnowledgeBaseQueryService kbService,
                               KnowledgeTagRepository tagRepo,
                               ChunkRepository chunkRepo,
                               AuditWritePort auditWriter,
                               VectorIndexStore vectorStore,
                               KnowledgeVectorWrites vectorWrites,
                               ModelRuntime modelRuntimeAssembler,
                               KnowledgeBatchOpsService batchOpsService) {
        this.faqChunkRepository = faqChunkRepository;

        this.taskExecutor = taskExecutor;
        this.kbService = kbService;
        this.tagRepo = tagRepo;
        this.chunkRepo = chunkRepo;
        this.activityAudit = new ActivityAuditRecorder(auditWriter);
        this.vectorStore = vectorStore;
        this.vectorWrites = vectorWrites;
        this.modelRuntimeAssembler = modelRuntimeAssembler;
        this.batchOpsService = batchOpsService;
    }

    // ── 读：ListTags（tag） ──────────────────────────────────────

    /**
     * @return PageResult 形态 {total, page, page_size, data:[tag+stats]}
     */
    public PageResult<KnowledgeTagWithStats> listTags(String kbId, Integer page, Integer pageSize, String keyword) {
        if (kbId == null || kbId.isEmpty()) {
            throw BizException.of(KnowledgeCode.KB_ID_REQUIRED, 400);
        }
        String trimmedKeyword = keyword == null ? "" : keyword.strip();
        KnowledgeBase kb = requireKb(IdCodec.required(kbId, "knowledge_base_id"));
        // resolveKBReadTenant：路由级 KBAccessRead 已放行 → 同租户必过
        //（org-share 分支未实现，见类注释）；requireKBWrite 同理。
        long tenantId = TenantContext.currentTenantId() == null ? 0 : TenantContext.currentTenantId();

        PageResult<KnowledgeTag> result = tagRepo.listByKb(tenantId, kb.getId(), page, pageSize, trimmedKeyword);
        List<KnowledgeTagWithStats> data = new ArrayList<>();
        if (!result.items().isEmpty()) {
            List<Long> tagIds = new ArrayList<>(result.items().size());
            for (KnowledgeTag t : result.items()) {
                if (t != null) {
                    tagIds.add(t.getId());
                }
            }
            Map<Long, KnowledgeTagReferenceCount> counts =
                    tagRepo.batchCountReferences(tenantId, kb.getId(), tagIds);
            for (KnowledgeTag t : result.items()) {
                if (t == null) {
                    continue;
                }
                KnowledgeTagReferenceCount c =
                        counts.getOrDefault(t.getId(), KnowledgeTagReferenceCount.ZERO);
                data.add(KnowledgeTagWithStats.from(t, c.knowledgeCount(), c.chunkCount()));
            }
        }
        return PageResult.of(data, result.total(), result.page(), result.pageSize());
    }

    // ── 写：CreateTag（tag） ────────────────────────────────────

    public KnowledgeTag createTag(String kbId, String name, String color, int sortOrder) {
        String trimmedName = name == null ? "" : name.strip();
        if (kbId == null || kbId.isEmpty() || trimmedName.isEmpty()) {
            throw BizException.of(KnowledgeCode.TAG_KB_AND_NAME_REQUIRED, 400);
        }
        KnowledgeBase kb = requireKb(IdCodec.required(kbId, "knowledge_base_id"));
        requireKbWrite(kb);
        long tenantId = kb.getTenantId();

        KnowledgeTag existing = tagRepo.getByName(tenantId, kb.getId(), trimmedName);
        if (existing != null) {
            throw BizException.of(KnowledgeCode.TAG_NAME_EXISTS, 409);
        }

        // "未分类" 标签排最前
        if (UNTAGGED_TAG_NAME.equals(trimmedName)) {
            sortOrder = -1;
        }
        KnowledgeTag tag = tagRepo.createTag(tenantId, kb.getId(), trimmedName,
                color == null ? "" : color.strip(), sortOrder);
        recordKbActivity(tenantId, IdCodec.format(tag.getKnowledgeBaseId()), AuditAction.TAG_CREATED,
                "knowledge_tag", IdCodec.format(tag.getId()), details("name", tag.getName()));
        return tag;
    }

    // ── 写：UpdateTag（tag） ────────────────────────────────────

    public KnowledgeTag updateTag(String id, String name, String color, Integer sortOrder) {
        if (id == null || id.isEmpty()) {
            throw BizException.of(KnowledgeCode.TAG_ID_REQUIRED, 400);
        }
        long tenantId = currentTenantIdOrForbidden();
        KnowledgeTag tag = loadTagOrInternal(tenantId, IdCodec.required(id, "tag_id"));
        requireTagWrite(tag);

        if (name != null) {
            String newName = name.strip();
            if (newName.isEmpty()) {
                throw BizException.of(KnowledgeCode.TAG_NAME_REQUIRED, 400);
            }
            tag.setName(newName);
        }
        if (color != null) {
            tag.setColor(color.strip());
        }
        if (sortOrder != null) {
            tag.setSortOrder(sortOrder);
        }
        tag.setUpdatedAt(OffsetDateTime.now());
        tagRepo.update(tag);
        recordKbActivity(tag.getTenantId(), IdCodec.format(tag.getKnowledgeBaseId()),
                AuditAction.TAG_UPDATED, "knowledge_tag", IdCodec.format(tag.getId()),
                details("name", tag.getName()));
        return tag;
    }


    /**
     * @param excludeUUIDs handler 已校验并换算过的 chunk UUID（可为空）
     */
    public void deleteTag(String id, boolean force, boolean contentOnly, List<String> excludeUUIDs) {
        if (id == null || id.isEmpty()) {
            throw BizException.of(KnowledgeCode.TAG_ID_REQUIRED, 400);
        }
        long tenantId = currentTenantIdOrForbidden();
        long tagId = IdCodec.required(id, "tag_id");
        KnowledgeTag tag = loadTagOrInternal(tenantId, tagId);
        KnowledgeBase kb = requireTagWrite(tag);
        // validateTagDeleteExclusions 的 tag 侧等价校验已在 controller 完成（排除项
        // 按 URL :id 绑定 KB）；这里只需要 UUID 清单。

        KnowledgeTagReferenceCount counts =
                tagRepo.countReferences(tenantId, tag.getKnowledgeBaseId(), tag.getId());
        long kCount = counts.knowledgeCount();
        long cCount = counts.chunkCount();

        // contentOnly：只清内容保标签。document 型走异步 knowledge 列表删除
        if (contentOnly) {
            if (isDocument(kb) && kCount > 0) {
                deleteKnowledgeListUnderTag(kb, tag);
            } else if (cCount > 0) {
                deleteChunksAndNoopIndex(tenantId, kb, tag, excludeUUIDs);
            }
            recordKbActivity(tenantId, IdCodec.format(tag.getKnowledgeBaseId()),
                    AuditAction.TAG_UPDATED, "knowledge_tag", IdCodec.format(tag.getId()),
                    details("name", tag.getName(), "contentCleared", true,
                            "excludedCount", excludeUUIDs.size()));
            return;
        }

        if (!force && (kCount > 0 || cCount > 0)) {
            throw BizException.of(KnowledgeCode.TAG_IN_USE, 400);
        }
        if (force) {
            if (isDocument(kb) && kCount > 0) {
                deleteKnowledgeListUnderTag(kb, tag);
            } else if (cCount > 0) {
                deleteChunksAndNoopIndex(tenantId, kb, tag, excludeUUIDs);
            }
        }
        if (!excludeUUIDs.isEmpty()) {
            recordKbActivity(tenantId, IdCodec.format(tag.getKnowledgeBaseId()),
                    AuditAction.TAG_UPDATED, "knowledge_tag", IdCodec.format(tag.getId()),
                    details("name", tag.getName(), "contentCleared", true,
                            "excludedCount", excludeUUIDs.size()));
            return;
        }
        tagRepo.delete(tenantId, tagId);
        recordKbActivity(tenantId, IdCodec.format(tag.getKnowledgeBaseId()), AuditAction.TAG_DELETED,
                "knowledge_tag", IdCodec.format(tag.getId()),
                details("name", tag.getName(), "force", force));
    }

    // ── 内部 ────────────────────────────────────────────────────────────────

    private static boolean isDocument(KnowledgeBase kb) {
        return "document".equals(kb.getType());
    }

    /** 非 AppError → 控制器 plain-500 分支。 */
    private KnowledgeTag loadTagOrInternal(long tenantId, long id) {
        KnowledgeTag tag = tagRepo.getById(tenantId, id);
        if (tag == null) {
            throw new IllegalStateException("record not found");
        }
        return tag;
    }

    private static long currentTenantIdOrForbidden() {
        Long tenantId = TenantContext.currentTenantId();
        if (tenantId == null || tenantId == 0) {
            throw BizException.of(KnowledgeCode.TAG_WRITE_FORBIDDEN, 403);
        }
        return tenantId;
    }

    /** 缺失 → 404 "knowledge base not found"。 */
    private KnowledgeBase requireKb(long kbId) {
        KnowledgeBase kb = kbService.getById(
                TenantContext.currentTenantId() == null ? 0 : TenantContext.currentTenantId(), kbId);
        if (kb == null) {
            throw BizException.of(KnowledgeCode.KB_NOT_FOUND, 404);
        }
        return kb;
    }

    /** 同租户即过（org-share 未实现，放行不扩大）。
     *  ⚠️ Long 比较用 equals——10002 超出 Long 缓存区间，`!=` 是引用比较（本仓约定 #6）。 */
    private static void requireKbWrite(KnowledgeBase kb) {
        Long tenantId = TenantContext.currentTenantId();
        if (tenantId == null || kb.getTenantId() == null || !tenantId.equals(kb.getTenantId())) {
            throw BizException.of(KnowledgeCode.KB_WRITE_FORBIDDEN, 403);
        }
    }

    /**
     * tag → KB 读取 →
     * kb.ID/kb.TenantID 与 tag 不一致 → 403 "标签不属于当前知识库" → requireKBWrite。
     * @return 标签所属 KB
     */
    private KnowledgeBase requireTagWrite(KnowledgeTag tag) {
        if (tag == null) {
            throw BizException.of(KnowledgeCode.TAG_NOT_FOUND, 404);
        }
        KnowledgeBase kb = requireKb(tag.getKnowledgeBaseId());
        if (kb.getId() == null || !kb.getId().equals(tag.getKnowledgeBaseId())
                || kb.getTenantId() == null || !kb.getTenantId().equals(tag.getTenantId())) {
            throw BizException.of(KnowledgeCode.TAG_NOT_IN_KB, 403);
        }
        requireKbWrite(kb);
        return kb;
    }

    /** FAQ 型（或 document 无 knowledge 引用）的同步 chunk 删除 + 索引删除 no-op。 */
    private void deleteChunksAndNoopIndex(long tenantId, KnowledgeBase kb, KnowledgeTag tag,
                                          List<String> excludeUUIDs) {
        List<String> deleted;
        try {
            deleted = chunkRepo.deleteChunksByTagId(kb.getId(), tag.getId(),
                    excludeUUIDs.stream().map(id -> IdCodec.required(id, "chunk_id")).toList())
                    .stream().map(IdCodec::format).toList();
        } catch (RuntimeException e) {
            // 仓储删除失败 → 500「删除标签下的数据失败」
            throw BizException.of(KnowledgeCode.TAG_DELETE_FAILED, 500);
        }
        if (!deleted.isEmpty()) {
            // 索引删除异步执行（可重试语义由虚拟线程 + 异常日志承担）
            scheduleIndexDelete(kb, deleted);
        }
        log.info("Deleted {} chunks under tag {}", deleted.size(), tag.getId());
    }

    /**
     * 绑定外部 store 的 KB：向量行在外部店，走引擎口删除；
     * 引擎与维度在请求线程上解析（TenantContext 只在这里有效），解析失败只 WARN。
     */
    private void scheduleIndexDelete(KnowledgeBase kb, List<String> chunkIds) {
        List<String> ids = List.copyOf(chunkIds);
        IndexEngine boundEngine = null;
        int dim = 0;
        try {
            boundEngine = vectorWrites.boundEngine(kb, TenantContext.currentTenantId());
            if (boundEngine != null) {
                dim = modelRuntimeAssembler.getEmbeddingModel(
                        IdCodec.format(kb.getEmbeddingModelId())).getDimensions();
            }
        } catch (Exception e) {
            log.warn("[tag] bound engine resolve failed, external index rows not deleted (kb={}, chunks={})", kb.getId(), ids.size(), e);
            return;
        }
        if (boundEngine != null) {
            final IndexEngine engine = boundEngine;
            final int dimensions = dim;
            final String kbType = kb.getType();
            taskExecutor.submit("tag-index-delete", () -> {
                try {
                    engine.deleteByChunkIdList(ids, dimensions, kbType);
                    log.info("[tag] deleted index rows for {} chunks (kb={}, engine)", ids.size(), kb.getId());
                } catch (Exception e) {
                    log.warn("[tag] index delete failed (kb={}, chunks={})", kb.getId(), ids.size(), e);
                }
            });
            return;
        }
        taskExecutor.submit("tag-index-delete", () -> {
            try {
                for (int i = 0; i < ids.size(); i += INDEX_DELETE_BATCH_SIZE) {
                    int end = Math.min(i + INDEX_DELETE_BATCH_SIZE, ids.size());
                    vectorStore.deleteByChunkId(ids.subList(i, end));
                }
                log.info("[tag] deleted index rows for {} chunks (kb={})", ids.size(), kb.getId());
            } catch (RuntimeException e) {
                log.warn("[tag] index delete failed (kb={}, chunks={})", kb.getId(), ids.size(), e);
            }
        });
    }

    /**
     * （MaxRetry 3、Timeout 2h）；Java 侧用虚拟线程异步执行等价清理（批量删除可能
     * 很慢，同步会拖住标签删除请求），失败只 WARN。
     */
    private void deleteKnowledgeListUnderTag(KnowledgeBase kb, KnowledgeTag tag) {
        List<Long> knowledgeIds = tagRepo.listKnowledgeIdsByTagIds(
                tag.getTenantId(), tag.getKnowledgeBaseId(), List.of(tag.getId()));
        if (knowledgeIds.isEmpty()) {
            return;
        }
        // 派生线程没有 ThreadLocal：回放提交方租户快照，否则回收批量按 tenant 过滤 0 行
        final TenantContextSnapshot deleteTenant = TenantContextSnapshot.capture();
        taskExecutor.submit("tag-knowledge-delete", () -> TenantScope.run(deleteTenant, () -> {
            try {
                batchOpsService.batchDeleteKnowledge(IdCodec.format(kb.getId()),
                        knowledgeIds.stream().map(IdCodec::format).toList());
                log.info("[tag] deleted {} knowledge under tag {}", knowledgeIds.size(), tag.getId());
            } catch (RuntimeException e) {
                log.warn("[tag] knowledge list delete failed (kb={}, tag={}, count={})", kb.getId(), tag.getId(), knowledgeIds.size(), e);
            }
        }));
    }

    private static Map<String, Object> details(Object... keyValues) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            m.put((String) keyValues[i], keyValues[i + 1]);
        }
        return m;
    }

    /** 尽力而为的 KB 活动审计；写入规则见 {@link ActivityAuditRecorder}。 */
    private void recordKbActivity(long tenantId, String kbId, String action,
                                  String targetType, String targetId, Map<String, Object> details) {
        activityAudit.record(tenantId, SCOPE_KNOWLEDGE_BASE, kbId, action, targetType, targetId, details);
    }

    /**
     * tag_id 是整数 → 先按显示序列 seq_id 解析，再回落到对象主键；都查不到 → 404「标签不存在」。
     * 非整数（历史 UUID 形态）原样透传，由下游按对象 ID 校验。
     */
    public String resolveTagId(String raw) {
        try {
            long numeric = Long.parseLong(raw);
            long tenantId = TenantContext.currentTenantId();
            KnowledgeTag tag = tagRepo.getBySeqId(tenantId, numeric);
            if (tag == null) {
                // 对象主键也是数字：显示序列未命中时按 bigint id 再试一次。
                tag = tagRepo.getById(tenantId, numeric);
            }
            if (tag == null) {
                throw BizException.of(KnowledgeCode.TAG_NOT_FOUND, 404);
            }
            return IdCodec.format(tag.getId());
        } catch (NumberFormatException e) {
            return raw;
        }
    }

    /**
     * 校验排除条目：非法 ID → 400、他库/他租户/非 FAQ chunk → 403、缺失 → 404；
     * 返回可用的 chunk UUID 列表。
     */
    public List<String> resolveExcludeUUIDs(String kbId, List<Long> excludeIds) {
        List<String> excludeUUIDs = new ArrayList<>();
        if (excludeIds == null || excludeIds.isEmpty()) {
            return excludeUUIDs;
        }
        long tenantId = TenantContext.currentTenantId();
        Map<Long, Boolean> wanted = new HashMap<>();
        for (Long seqId : excludeIds) {
            if (seqId == null || seqId <= 0) {
                throw BizException.of(KnowledgeCode.EXCLUDE_ID_INVALID, 400);
            }
            wanted.put(seqId, Boolean.TRUE);
        }
        List<Chunk> chunks = faqChunkRepository.listChunksBySeqId(excludeIds);
        for (Chunk chunk : chunks) {
            if (chunk == null || chunk.getSeqId() == null || !wanted.containsKey(chunk.getSeqId())) {
                continue;
            }
            if (chunk.getTenantId() == null || chunk.getTenantId() != tenantId
                    || !kbId.equals(chunk.getKnowledgeBaseId())
                    || !"faq".equals(chunk.getChunkType())) {
                throw BizException.of(KnowledgeCode.EXCLUDE_ENTRY_OUTSIDE_KB, 403);
            }
            excludeUUIDs.add(IdCodec.format(chunk.getId()));
            wanted.remove(chunk.getSeqId());
        }
        if (!wanted.isEmpty()) {
            throw BizException.of(KnowledgeCode.EXCLUDE_ENTRY_NOT_FOUND, 404);
        }
        return excludeUUIDs;
    }
}
