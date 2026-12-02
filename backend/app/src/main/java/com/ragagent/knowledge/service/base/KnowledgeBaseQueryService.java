package com.ragagent.knowledge.service.base;

import com.ragagent.audit.api.KnowledgeBaseFacts;
import com.ragagent.audit.api.KnowledgeBaseGateway;
import com.ragagent.framework.config.RetrievalDriverProperties;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.security.UserNameLookup;
import com.ragagent.framework.tenant.TenantAPIKeyScope;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantRole;
import com.ragagent.knowledge.api.KnowledgeCode;
import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.domain.KnowledgeBaseIndexingStrategy;
import com.ragagent.knowledge.domain.KnowledgeTenants;
import com.ragagent.knowledge.domain.UserKbPin;
import com.ragagent.knowledge.dto.KnowledgeBaseAccess;
import com.ragagent.knowledge.repository.ChunkRepository;
import com.ragagent.knowledge.repository.KnowledgeBaseRepository;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import com.ragagent.knowledge.repository.UserKbPinRepository;
import com.ragagent.knowledge.service.access.KnowledgeAccessGuard;
import com.ragagent.retrieval.api.KnowledgeBaseSearchFacts;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * KB 查询面：详情、列表、计数回填、移动目标与读侧访问判定。
 *
 * <p>隐藏 KB、{@code creator=mine/others}、分页/排序和计数口径与原实现逐字一致；
 * 不承担创建、更新、删除或绑定写入。</p>
 */
@Service
public class KnowledgeBaseQueryService implements KnowledgeBaseGateway {

    private final KnowledgeBaseRepository kbRepository;
    private final KnowledgeRepository knowledgeRepository;
    private final ChunkRepository chunkRepository;
    private final UserKbPinRepository pinRepository;
    private final UserNameLookup userNameLookup;
    private final KnowledgeAccessGuard accessGuard;
    private final String retrieveDriver;

    public KnowledgeBaseQueryService(KnowledgeBaseRepository kbRepository,
                                     KnowledgeRepository knowledgeRepository,
                                     ChunkRepository chunkRepository,
                                     UserKbPinRepository pinRepository,
                                     UserNameLookup userNameLookup,
                                     KnowledgeAccessGuard accessGuard,
                                     RetrievalDriverProperties driverProperties) {
        this.kbRepository = kbRepository;
        this.knowledgeRepository = knowledgeRepository;
        this.chunkRepository = chunkRepository;
        this.pinRepository = pinRepository;
        this.userNameLookup = userNameLookup;
        this.accessGuard = accessGuard;
        String env = driverProperties.driver();
        this.retrieveDriver = env == null || env.isBlank() ? "postgres" : env;
    }

    public String retrieveDriver() {
        return retrieveDriver;
    }

    /** KB 访问闸门（404/403 语义与知识库路由一致）。 */
    public KnowledgeBase requireKbAccess(String kbId) {
        return accessGuard.requireKbAccess(kbId);
    }

    // ── 查询 ─────────────────────────────────────────────────────────────

    /** 本租户 + 未删除 */
    public KnowledgeBase getById(long tid, long id) {
        return kbRepository.findById(id);
    }

    /** 按 id 取未软删行（原始读，不做 defaults 回填）。 */
    public KnowledgeBase findByIdOnly(long id) {
        return kbRepository.findByIdOnly(id);
    }

    /** clone 目标预检：按 id 取两侧行后做兼容性判定。 */
    public void validateCloneCompatibilityByIds(long sourceId, long targetId) {
        KnowledgeBase source = getAllTenantById(sourceId);
        KnowledgeBase target = getAllTenantById(targetId);
        if (source == null || target == null) {
            throw BizException.of(KnowledgeCode.KB_NOT_FOUND, 404);
        }
        KnowledgeBaseCompatibility.validateCloneCompatibility(source, target);
    }

    /**
     * 跨域只读端口的实现（{@link KnowledgeBaseGateway}）。
     *
     * <p>只回填归属事实，**不**调用 {@code ensureDefaults}——那是本域内部语义（字段回填），
     * 端口调用方（audit 的归属守卫、auth 的跨租户校验）不需要，保持与它们原先的裸查询等价。</p>
     */
    @Override
    public KnowledgeBaseFacts findFacts(String knowledgeBaseId) {
        KnowledgeBase kb = kbRepository.findByIdOnly(IdCodec.required(knowledgeBaseId, "knowledge_base_id"));
        return kb == null ? null : new KnowledgeBaseFacts(kb.getTenantId(),
                IdCodec.format(kb.getCreatorId()));
    }

    /**
     * 跨域只读端口的实现（{@link com.ragagent.retrieval.spi.KnowledgeSearchSource}）：检索引擎编排按 id 取
     * KB 的检索配置。
     *
     * <p>走 {@link #getAllTenantById}（含 {@code ensureDefaults} 的字段回填），
     * 保证"索引策略零值 → vector+keyword 默认"的既有检索行为不变。</p>
     */
    public KnowledgeBaseSearchFacts findSearchFacts(String knowledgeBaseId) {
        KnowledgeBase kb = getAllTenantById(IdCodec.required(knowledgeBaseId, "knowledge_base_id"));
        if (kb == null) {
            return null;
        }
        KnowledgeBaseIndexingStrategy strategy = kb.getIndexingStrategy();
        return new KnowledgeBaseSearchFacts(
                IdCodec.format(kb.getId()),
                kb.getTenantId(),
                kb.getType() == null ? "" : kb.getType(),
                IdCodec.format(kb.getEmbeddingModelId()),
                IdCodec.format(kb.getVectorStoreId()),
                strategy != null && strategy.isVectorEnabled(),
                strategy != null && strategy.isKeywordEnabled());
    }

    /** 多库检索：白名单 + 租户归属校验后返回可用 id 列表。 */
    public List<String> validatedSearchKbIds(String primaryId, List<String> requested) {
        List<String> ids = requested != null && !requested.isEmpty()
                ? new ArrayList<>(requested) : List.of(primaryId);
        TenantAPIKeyScope.authorizeKnowledgeBases(ids);
        List<Long> parsedIds = ids.stream().map(id -> IdCodec.required(id, "knowledge_base_id")).toList();
        List<KnowledgeBase> rows = new ArrayList<>();
        for (Long kbId : parsedIds) {
            KnowledgeBase row = getAllTenantById(kbId);
            if (row != null) {
                rows.add(row);
            }
        }
        if (rows.isEmpty()) {
            throw BizException.of(KnowledgeCode.KB_NOT_FOUND, 404);
        }
        Long caller = TenantContext.currentTenantId();
        for (KnowledgeBase row : rows) {
            if (row.getTenantId() == null || !row.getTenantId().equals(caller)) {
                throw BizException.of(KnowledgeCode.KB_NOT_FOUND, 404);
            }
        }
        long primary = IdCodec.required(primaryId, "knowledge_base_id");
        boolean primaryFound = rows.stream().anyMatch(row -> row.getId() != null && row.getId() == primary);
        if (!primaryFound) {
            throw BizException.of(KnowledgeCode.KB_NOT_FOUND, 404);
        }
        return ids;
    }

    public KnowledgeBaseAccess resolveAccess(String kbId) {
        if (kbId == null || kbId.isEmpty()) {
            throw BizException.of(KnowledgeCode.KB_ID_REQUIRED, 400);
        }
        long id = IdCodec.required(kbId, "knowledge_base_id");
        TenantAPIKeyScope.authorizeKnowledgeBases(List.of(IdCodec.format(id)));
        KnowledgeBase kb = getAllTenantById(id);
        if (kb == null) {
            throw BizException.of(KnowledgeCode.KB_NOT_FOUND, 404);
        }
        Long caller = TenantContext.currentTenantId();
        if (kb.getTenantId() == null || caller == null || !kb.getTenantId().equals(caller)) {
            throw BizException.of(KnowledgeCode.KB_ACCESS_DENIED, 403);
        }
        return new KnowledgeBaseAccess(IdCodec.format(kb.getId()), kb.getTenantId(),
                IdCodec.format(kb.getCreatorId()));
    }

    public void checkOwnership(long kbId) {
        KnowledgeBase kb = getKnowledgeBase(kbId);
        String role = TenantContext.currentRole();
        String uid = TenantContext.currentUserId();
        boolean admin = TenantRole.fromString(role).hasPermission(TenantRole.ADMIN);
        if (!admin && (kb.getCreatorId() == null || !kb.getCreatorId().equals(parseUserId(uid)))) {
            throw BizException.of(KnowledgeCode.KB_OWNERSHIP_REQUIRED, 403);
        }
    }

    public KnowledgeBase getAllTenantById(long id) {
        KnowledgeBase kb = kbRepository.findByIdOnly(id);
        if (kb != null) {
            KnowledgeBaseBindingService.ensureDefaults(kb);
        }
        return kb;
    }

    /** 带计数回填 */
    public KnowledgeBase getKnowledgeBase(long id) {
        KnowledgeBase kb = getById(KnowledgeTenants.tenantId(), id);
        if (kb == null) {
            throw BizException.of(KnowledgeCode.KB_NOT_FOUND, 404);
        }
        fillCounts(kb);
        fillPin(kb, TenantContext.currentUserId());
        return kb;
    }

    /**
     * tenant 全量 + is_temporary=false + created_at DESC。不回填 pin/creator_name/
     * share_count（该路径不做）；计数只覆盖类型相关字段（document→
     * knowledge_count、faq→chunk_count），processing 状态只算 pending/processing。
     */
    public List<KnowledgeBase> listKnowledgeBasesByTenantId(long tenantId) {
        List<KnowledgeBase> all = kbRepository.listActive();
        for (KnowledgeBase kb : all) {
            // 对零值策略原样返回（capabilities 全假），见 W5sSharedAgentContractTest.kbListAgentBranch。
            fillCountsForSharedList(kb);
        }
        return all;
    }

    /** 只覆盖类型相关计数字段，另一个保留库表原值。 */
    private void fillCountsForSharedList(KnowledgeBase kb) {
        if ("document".equals(kb.getType())) {
            Long kc = knowledgeRepository.countByKnowledgeBaseId(kb.getId());
            kb.setKnowledgeCount(kc == null ? 0 : kc);
        } else if ("faq".equals(kb.getType())) {
            Long cc = chunkRepository.countByKnowledgeBaseId(kb.getId());
            kb.setChunkCount(cc == null ? 0 : cc);
        }
        Long pc = knowledgeRepository.countByParseStatuses(kb.getId(),
                Knowledge.PARSE_PENDING, Knowledge.PARSE_PROCESSING);
        kb.setProcessingCount(pc == null ? 0 : pc);
        kb.setIsProcessing(pc != null && pc > 0);
    }

    /**
     * 全量（无分页）+ 计数/置顶/创建者名回填。
     *
     * <p><b>必须排除隐藏库</b>（{@code is_temporary = false}）：否则
     * 「聊天历史」自动开通的 {@code __chat_history__} 会泄漏进列表与所有复用本方法的
     * 消费面（IM {@code /kb}、建议问题范围、QA 范围）—— 点检实锤。
     * 隐藏库的正当访问路径是按配置里的 id 直查（MessageSearch），不依赖本列表。</p>
     */
    public List<KnowledgeBase> listKnowledgeBases(String creator) {
        // 按 created_at DESC 排序，最新在前
        List<KnowledgeBase> all = kbRepository.listActive();
        String uid = TenantContext.currentUserId();
        List<KnowledgeBase> out = new ArrayList<>(all.size());
        for (KnowledgeBase kb : all) {
            // 线上抓回：缺这一步 ⇒ capabilities() 全假 ⇒ quick-answer 能力过滤
            // 丢弃 KB ⇒ /agents/{id}/suggested-questions 无范围时返回空数组）
            KnowledgeBaseBindingService.ensureDefaults(kb);
            fillCounts(kb);
            fillPin(kb, uid);
            // creator=mine/others 内存过滤：空 CreatorID 的行两边都不出现
            if (creator != null && !creator.isEmpty()) {
                boolean mine = "mine".equals(creator);
                boolean has = kb.getCreatorId() != null;
                if (mine != has) {
                    continue;
                }
            }
            if (kb.getCreatorId() != null) {
                String creatorName = userNameLookup.usernameOf(IdCodec.format(kb.getCreatorId()));
                if (creatorName != null) {
                    kb.setCreatorName(creatorName);
                }
            }
            out.add(kb);
        }
        return out;
    }

    /** knowledge_count/chunk_count/is_processing/processing_count */
    void fillCounts(KnowledgeBase kb) {
        Long kc = knowledgeRepository.countByKnowledgeBaseId(kb.getId());
        Long cc = chunkRepository.countByKnowledgeBaseId(kb.getId());
        Long pc = knowledgeRepository.countByParseStatuses(kb.getId(),
                Knowledge.PARSE_PENDING, Knowledge.PARSE_PROCESSING, Knowledge.PARSE_FINALIZING);
        kb.setKnowledgeCount(kc == null ? 0 : kc);
        kb.setChunkCount(cc == null ? 0 : cc);
        kb.setProcessingCount(pc == null ? 0 : pc);
        kb.setIsProcessing(pc != null && pc > 0);
        kb.setShareCount(0); // 共享（kb_shares）属组织模块，暂未接入，恒为 0
    }

    void fillPin(KnowledgeBase kb, String uid) {
        if (uid == null || uid.isEmpty()) {
            return;
        }
        UserKbPin pin = pinRepository.findByUserAndKb(KnowledgeTenants.tenantId(), uid, kb.getId());
        if (pin != null) {
            kb.setIsPinned(true);
            kb.setPinnedAt(pin.getPinnedAt());
        }
    }

    /** 同 type + 同 embedding_model_id + 非临时 + 排除自身 */
    public List<KnowledgeBase> listMoveTargets(long id) {
        KnowledgeBase source = getById(KnowledgeTenants.tenantId(), id);
        if (source == null) {
            throw BizException.of(KnowledgeCode.KB_NOT_FOUND, 404);
        }
        return kbRepository.listMoveTargets(source.getType(), source.getEmbeddingModelId(), id);
    }

    /** 租户上下文里的 user id 是数字串；非数字（系统主体）视为不匹配。 */
    private static Long parseUserId(String uid) {
        try {
            return uid == null || uid.isBlank() ? null : Long.valueOf(uid.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
