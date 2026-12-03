package com.ragagent.knowledge.repository;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.ragagent.framework.persistence.DatabaseDialects;
import com.ragagent.framework.text.CleanInvalidUtf8;
import com.ragagent.knowledge.domain.KnowledgeProcessingSpan;
import com.ragagent.knowledge.mapper.KnowledgeSpanMapper;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * 每次尝试一棵 span 树的持久化（Task 8：SQL 迁入 {@link KnowledgeSpanMapper} XML）。
 *
 * <ul>
 *   <li>{@code upsert} 覆盖 Begin/End/Fail/Skip 的全部状态迁移；input/output/metadata
 *       仅当非 null 时写入（EndSpan 只写 output，不冲掉 Begin 的 input）；</li>
 *   <li>{@code nextAttempt} 为重新解析分配新 attempt；</li>
 *   <li>{@code listByAttempt} 是唯一读路径；</li>
 *   <li>cancel 族为级联取消与被取消路径服务。</li>
 * </ul>
 */
@Repository
public class KnowledgeSpanRepository {

    private final KnowledgeSpanMapper mapper;
    private final boolean postgres;

    public KnowledgeSpanRepository(KnowledgeSpanMapper mapper, JdbcTemplate jdbc) {
        this.mapper = mapper;
        this.postgres = DatabaseDialects.isPostgres(jdbc);
    }

    public void upsert(KnowledgeProcessingSpan row) {
        if (row == null || row.getKnowledgeId() <= 0 || row.getSpanId().isEmpty()) {
            throw new IllegalArgumentException(
                    "knowledgeSpanRepository.Upsert: knowledge_id and span_id required");
        }
        if (row.getAttempt() == 0) {
            row.setAttempt(1);
        }
        row.setErrorCode(CleanInvalidUtf8.clean(row.getErrorCode()));
        row.setErrorMessage(CleanInvalidUtf8.clean(row.getErrorMessage()));
        row.setErrorDetail(CleanInvalidUtf8.clean(row.getErrorDetail()));
        if (row.getTenantId() <= 0) {
            row.setTenantId(resolveTenantId(row.getKnowledgeId()));
        }
        row.setId(IdWorker.getId());

        if (postgres) {
            mapper.upsertPostgres(row);
            return;
        }
        int existing = mapper.countByKey(row.getKnowledgeId(), row.getAttempt(), row.getSpanId());
        if (existing > 0) {
            mapper.updateDynamic(row, OffsetDateTime.now(ZoneOffset.UTC));
            return;
        }
        mapper.insertRow(row);
    }

    /** MAX(attempt)+1。 */
    public int nextAttempt(long knowledgeId) {
        return mapper.maxAttempt(knowledgeId) + 1;
    }

    public int latestAttempt(long knowledgeId) {
        return mapper.maxAttempt(knowledgeId);
    }

    /** id ASC 保插入序（fan-out 子 span 的稳定渲染序）。 */
    public List<KnowledgeProcessingSpan> listByAttempt(long knowledgeId, int attempt) {
        if (knowledgeId <= 0) {
            return List.of();
        }
        return mapper.listByAttempt(knowledgeId, attempt);
    }

    /** 不存在返回 null。 */
    public KnowledgeProcessingSpan getSpan(long knowledgeId, int attempt, String spanId) {
        return mapper.getSpan(knowledgeId, attempt, spanId);
    }

    /** 逐层 BFS（每层把 frontier 的 pending/running 子行翻 cancelled），深度上限 16。 */
    public long cancelDescendants(long knowledgeId, int attempt, String parentSpanId,
                                  String reason) {
        String cleanReason = CleanInvalidUtf8.clean(reason);
        List<String> frontier = new ArrayList<>(List.of(parentSpanId));
        long totalAffected = 0;
        for (int depth = 0; depth < 16 && !frontier.isEmpty(); depth++) {
            List<KnowledgeProcessingSpan> children = mapper.listActiveChildren(
                    knowledgeId, attempt, frontier,
                    KnowledgeProcessingSpan.STATUS_PENDING,
                    KnowledgeProcessingSpan.STATUS_RUNNING);
            if (children.isEmpty()) {
                break;
            }
            List<String> ids = new ArrayList<>(children.size());
            List<String> nextFrontier = new ArrayList<>(children.size());
            for (KnowledgeProcessingSpan c : children) {
                ids.add(c.getSpanId());
                nextFrontier.add(c.getSpanId());
            }
            totalAffected += mapper.cancelByIds(knowledgeId, attempt, ids,
                    "UPSTREAM_FAILED", cleanReason);
            frontier = nextFrontier;
        }
        return totalAffected;
    }

    /** 不设 duration_ms（保持可观察）。 */
    public long cancelAllOpenSpans(long knowledgeId, int attempt, String errorCode,
                                   String reason) {
        return mapper.cancelAllOpen(knowledgeId, attempt,
                CleanInvalidUtf8.clean(errorCode), CleanInvalidUtf8.clean(reason),
                OffsetDateTime.now(ZoneOffset.UTC),
                KnowledgeProcessingSpan.STATUS_PENDING,
                KnowledgeProcessingSpan.STATUS_RUNNING);
    }

    /** 重开同名子 span 前清掉残留的 pending/running 行。 */
    public long cancelOpenSpansByName(long knowledgeId, int attempt, String name,
                                      String errorCode, String reason) {
        if (knowledgeId <= 0 || attempt <= 0 || name == null || name.isEmpty()) {
            return 0;
        }
        return mapper.cancelOpenByName(knowledgeId, attempt, name,
                CleanInvalidUtf8.clean(errorCode), CleanInvalidUtf8.clean(reason),
                OffsetDateTime.now(ZoneOffset.UTC),
                KnowledgeProcessingSpan.STATUS_PENDING,
                KnowledgeProcessingSpan.STATUS_RUNNING);
    }

    /** 调用方未携带租户时的兜底解析；父行缺失返回 0。 */
    private long resolveTenantId(long knowledgeId) {
        try {
            Long tenantId = mapper.resolveTenantId(knowledgeId);
            return tenantId == null ? 0 : tenantId;
        } catch (RuntimeException e) {
            return 0;
        }
    }
}
