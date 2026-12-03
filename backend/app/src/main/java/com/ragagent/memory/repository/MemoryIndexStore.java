package com.ragagent.memory.repository;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.ragagent.auth.api.MemoryConfig;
import com.ragagent.auth.api.MemoryKeys;
import com.ragagent.auth.api.MemoryKinds;
import com.ragagent.framework.jsonbind.ZeroTimeSerializer;
import com.ragagent.framework.pagination.PageResult;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.memory.api.MemoryMessageCursor;
import com.ragagent.memory.domain.MemoryTopicStat;
import com.ragagent.memory.domain.extraction.MemoryExtractionBatch;
import com.ragagent.memory.domain.extraction.MemoryExtractionFailure;
import com.ragagent.memory.domain.extraction.MemoryExtractionLeaseLostException;
import com.ragagent.memory.domain.extraction.MemoryExtractionSession;
import com.ragagent.memory.domain.item.MemoryItem;
import com.ragagent.memory.domain.scope.MemoryScope;
import com.ragagent.memory.domain.scope.MemorySubject;
import com.ragagent.memory.domain.scope.MemorySubjectMissingException;
import com.ragagent.memory.dto.MemoryDocAffinity;
import com.ragagent.memory.mapper.MemoryDocAffinityMapper;
import com.ragagent.memory.mapper.MemoryExtractionSessionMapper;
import com.ragagent.memory.mapper.MemorySubjectMapper;
import com.ragagent.memory.mapper.MemoryTopicStatMapper;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 记忆索引侧读写：**话题统计、文档亲和、抽取进度**，以及本类与仓储共用的内部工具
 * （{@code applyInsertDefaults}/{@code stampForCreate}/{@code copyInto}，{@link MemoryItemStore}
 * 也在用）。
 *
 * <p>按**表家族**分工：向量面（item_embeddings + pgvector 列探测，含唯一一处裸 JDBC
 * 元数据探测）在 {@link MemoryVectorStore}；本类保留同一批 mapper 上的
 * **索引统计读写**与抽取进度。</p>
 *
 * <p>持有 {@link MemoryRepository} 回引以访问各 mapper 与方言判定；本类不得独立实例化。</p>
 */
final class MemoryIndexStore {


    private final MemorySubjectMapper subjectMapper;
    private final MemoryTopicStatMapper topicMapper;
    private final MemoryDocAffinityMapper affinityMapper;
    private final MemoryExtractionSessionMapper extractionMapper;
    private final boolean postgres;

    MemoryIndexStore(MemorySubjectMapper subjectMapper,
                     MemoryTopicStatMapper topicMapper,
                     MemoryDocAffinityMapper affinityMapper,
                     MemoryExtractionSessionMapper extractionMapper,
                     boolean postgres) {
        this.subjectMapper = subjectMapper;
        this.topicMapper = topicMapper;
        this.affinityMapper = affinityMapper;
        this.extractionMapper = extractionMapper;
        this.postgres = postgres;
    }

    /** 主体行锁后执行读写；事务边界由 Service（{@code MemoryLockedOperations}）开启。 */
    private <T> T withLock(MemoryScope scope, Function<MemorySubject, T> work) {
        return work.apply(MemorySubjectLock.acquire(subjectMapper, scope));
    }

    // ── 话题统计 ───────────────────────────────────────────────────────────

    /**
     * 话题计数一次，并返回累计值。
     *
     * <p>插入-再自增的形状让两个并发轮次不会都认为这个话题是新的。
     * 别名记录在最后：**只在这条说法还没被记过、且它归一化后不等于 key 本身**时才追加，
     * 超过 12 条就只留最近的 12 条。</p>
     */
    public MemoryTopicStat bumpTopic(MemoryScope scope, String topic, String normalizedKey, String alias) {
        if (normalizedKey == null || normalizedKey.isEmpty()) {
            return null;
        }
        OffsetDateTime now = OffsetDateTime.now();
        MemoryTopicStat stat = new MemoryTopicStat();
        stat.setId(IdWorker.getId());
        stat.setTenantId(scope.tenantId());
        stat.setSubjectId(scope.subjectId());
        stat.setNormalizedKey(normalizedKey);
        stat.setTopic(topic == null ? "" : topic);
        stat.setHits(0);
        stat.setLastSeenAt(now);
        stat.setAliases(new ArrayList<>());
        stat.setCreatedAt(now);
        stat.setUpdatedAt(now);

        if (postgres) {
            topicMapper.insertIfAbsentPostgres(stat);
        } else {
            topicMapper.insertIfAbsentOther(stat);
        }
        topicMapper.bumpHits(scope.tenantId(), scope.subjectId(), normalizedKey, now);

        MemoryTopicStat updated = topicMapper.selectByKey(scope.tenantId(), scope.subjectId(), normalizedKey);
        if (updated == null) {
            throw new IllegalStateException("memory topic vanished after upsert");
        }

        // 记下这次到达时的措辞，好让同一种说法下次走精确匹配、不必再裁决一遍。
        if (alias != null && !alias.isEmpty()
                && !updated.hasAlias(alias)
                && !MemoryKeys.normalizeTopicKey(alias).equals(updated.getNormalizedKey())) {
            List<String> aliases = new ArrayList<>(
                    updated.getAliases() == null ? List.of() : updated.getAliases());
            aliases.add(alias);
            if (aliases.size() > 12) {
                aliases = new ArrayList<>(aliases.subList(aliases.size() - 12, aliases.size()));
            }
            topicMapper.updateAliases(scope.tenantId(), scope.subjectId(), normalizedKey, aliases, now);
            updated.setAliases(aliases);
        }
        return updated;
    }

    /**
     * 给一个主题换上更好的规范标签。
     *
     * <p>旧标签变成别名而不是被丢掉：之前的每一次统计都记在它名下，
     * 丢掉它会让那种措辞的下一次出现看起来像个全新主题。
     * 新 key 已经被别的行占用时返回 {@code false}——把两行合并是另一件风险不同的事，
     * 当成重命名的副作用来做会丢计数。</p>
     *
     * @return {@code true} = 真的改了名
     */
    public boolean renameTopic(MemoryScope scope, String oldKey, String newKey, String newLabel) {
        if (oldKey == null || newKey == null || oldKey.isEmpty() || newKey.isEmpty()
                || oldKey.equals(newKey)) {
            return false;
        }
        if (topicMapper.countByKey(scope.tenantId(), scope.subjectId(), newKey) > 0) {
            return false;
        }
        MemoryTopicStat current = topicMapper.selectByKey(scope.tenantId(), scope.subjectId(), oldKey);
        if (current == null) {
            return false;
        }

        List<String> aliases = new ArrayList<>();
        if (current.getAliases() != null) {
            for (String alias : current.getAliases()) {
                // 换名之前，那个"要采纳的新说法"已经被记成别名了。
                // 留着它会把规范标签列成它自己的别名。
                if (MemoryKeys.normalizeTopicKey(alias).equals(newKey)) {
                    continue;
                }
                aliases.add(alias);
            }
        }
        if (!current.getTopic().isEmpty() && !hasAlias(aliases, current.getTopic())) {
            aliases.add(current.getTopic());
        }
        if (aliases.size() > 12) {
            aliases = new ArrayList<>(aliases.subList(aliases.size() - 12, aliases.size()));
        }

        topicMapper.rename(scope.tenantId(), scope.subjectId(), oldKey, newKey, newLabel, aliases,
                OffsetDateTime.now());
        return true;
    }

    /** 某个表层说法是否已归到这个主题（作用在裸列表上，投影前的形态）。 */
    private static boolean hasAlias(List<String> aliases, String surface) {
        String target = MemoryKeys.normalizeTopicKey(surface);
        if (target.isEmpty()) {
            return false;
        }
        for (String alias : aliases) {
            if (target.equals(MemoryKeys.normalizeTopicKey(alias))) {
                return true;
            }
        }
        return false;
    }

    /** 记录提升时刻：别再提升它第二次。 */
    public void markTopicPromoted(MemoryScope scope, String normalizedKey) {
        topicMapper.markPromoted(scope.tenantId(), scope.subjectId(), normalizedKey, OffsetDateTime.now());
    }

    /** 按 key 查主题：不存在时回 {@code null}。 */
    public MemoryTopicStat topicByKey(MemoryScope scope, String normalizedKey) {
        if (normalizedKey == null || normalizedKey.isEmpty()) {
            return null;
        }
        return topicMapper.selectByKey(scope.tenantId(), scope.subjectId(), normalizedKey);
    }

    /** 按 ID 查主题：记忆管理器用来提升/丢弃一个还没变成记忆的主题。 */
    public MemoryTopicStat topicById(MemoryScope scope, Long id) {
        if (id == null) {
            return null;
        }
        return topicMapper.selectScopedById(scope.tenantId(), scope.subjectId(), id);
    }

    /** 最热主题：{@code hits DESC, last_seen_at DESC}。 */
    public List<MemoryTopicStat> topTopics(MemoryScope scope, int limit) {
        return topicMapper.topTopics(scope.tenantId(), scope.subjectId(), limit);
    }

    /** 已计数、尚未变成兴趣的主题（分页）。 */
    public PageResult<MemoryTopicStat> listUnpromotedTopics(MemoryScope scope, int limit, int offset) {
        long total = topicMapper.countUnpromoted(scope.tenantId(), scope.subjectId());
        int effectiveLimit = limit <= 0 ? 50 : limit;
        return PageResult.of(topicMapper.listUnpromoted(scope.tenantId(), scope.subjectId(),
                effectiveLimit, offset), total);
    }

    /** 删掉一条计数，之后若再被问到就从零开始。 */
    public void deleteTopic(MemoryScope scope, Long id) {
        topicMapper.deleteScoped(scope.tenantId(), scope.subjectId(), id);
    }

    /**
     * 清空记忆必须包含这些计数器。
     *
     * <p>否则一个停在 N−1 次的主题会在用户要求"清空一切"之后的**下一个问题**上被提升。</p>
     */
    public void deleteAllTopics(MemoryScope scope) {
        topicMapper.deleteAllInScope(scope.tenantId(), scope.subjectId());
    }

    // ── 文档亲和 ───────────────────────────────────────────────────────────

    /**
     * 文档亲和：逐条"先插后自增"。
     *
     * <p>{@code knowledge_id} 为空的条目跳过；{@code title} 与
     * {@code knowledge_base_id} **只在非空时才覆盖**——一次没带标题的引用
     * 不该把已有标题冲成空串。</p>
     */
    public void bumpDocAffinity(MemoryScope scope, List<MemoryDocAffinity> docs) {
        if (docs == null) {
            return;
        }
        OffsetDateTime now = OffsetDateTime.now();
        for (MemoryDocAffinity doc : docs) {
            if (doc.getKnowledgeId() == null) {
                continue;
            }
            MemoryDocAffinity row = new MemoryDocAffinity();
            row.setId(IdWorker.getId());
            row.setTenantId(scope.tenantId());
            row.setSubjectId(scope.subjectId());
            row.setKnowledgeId(doc.getKnowledgeId());
            row.setKnowledgeBaseId(doc.getKnowledgeBaseId());
            row.setTitle(doc.getTitle());
            row.setHits(0);
            row.setLastUsedAt(now);
            row.setCreatedAt(now);
            row.setUpdatedAt(now);

            if (postgres) {
                affinityMapper.insertIfAbsentPostgres(row);
            } else {
                affinityMapper.insertIfAbsentOther(row);
            }
            affinityMapper.bump(scope.tenantId(), scope.subjectId(), doc.getKnowledgeId(),
                    doc.getTitle(), doc.getKnowledgeBaseId(), now);
        }
    }

    /** 文档亲和映射：交给调用方的是一个 {@code knowledgeId → hits} 的映射。 */
    public Map<String, Integer> docAffinity(MemoryScope scope, List<String> knowledgeIds) {
        if (knowledgeIds == null || knowledgeIds.isEmpty()) {
            return null;
        }
        List<Long> ids = new ArrayList<>(knowledgeIds.size());
        for (String raw : knowledgeIds) {
            Long id = IdCodec.optional(raw, "knowledgeId");
            if (id != null) {
                ids.add(id);
            }
        }
        if (ids.isEmpty()) {
            return null;
        }
        List<MemoryDocAffinity> rows = affinityMapper.selectByKnowledgeIds(scope.tenantId(),
                scope.subjectId(), ids);
        Map<String, Integer> affinity = new HashMap<>();
        for (MemoryDocAffinity row : rows) {
            affinity.put(IdCodec.format(row.getKnowledgeId()), row.getHits());
        }
        return affinity;
    }

    /** 最热文档（限量）。 */
    public List<MemoryDocAffinity> topDocAffinity(MemoryScope scope, int limit) {
        return affinityMapper.topAffinity(scope.tenantId(), scope.subjectId(), limit);
    }

    /** 按 ID 取文档亲和：不存在时回 {@code null}。 */
    public MemoryDocAffinity docAffinityById(MemoryScope scope, Long id) {
        if (id == null) {
            return null;
        }
        return affinityMapper.selectScopedById(scope.tenantId(), scope.subjectId(), id);
    }

    /**
     * 熟悉文档列表：{@code minHits < 1} 时回落到
     * {@code MemoryDocAffinityMinHits}（= 2，一次引用是噪声、两次才是模式）。
     */
    public PageResult<MemoryDocAffinity> listFamiliarDocs(MemoryScope scope, int minHits, int limit, int offset) {
        int effectiveMinHits = minHits < 1 ? MemoryConfig.MEMORY_DOC_AFFINITY_MIN_HITS : minHits;
        long total = affinityMapper.countFamiliar(scope.tenantId(), scope.subjectId(), effectiveMinHits);
        int effectiveLimit = limit <= 0 ? 50 : limit;
        return PageResult.of(affinityMapper.listFamiliar(scope.tenantId(), scope.subjectId(),
                effectiveMinHits, effectiveLimit, offset), total);
    }

    /** 删一条文档亲和。 */
    public void deleteDocAffinity(MemoryScope scope, Long id) {
        affinityMapper.deleteScoped(scope.tenantId(), scope.subjectId(), id);
    }

    /** 清空全部文档亲和。 */
    public void deleteAllDocAffinity(MemoryScope scope) {
        affinityMapper.deleteAllInScope(scope.tenantId(), scope.subjectId());
    }

    // ── 向量 ───────────────────────────────────────────────────────────────

    // ── 抽取进度 ───────────────────────────────────

    /** 是否有待处理的抽取会话。 */
    public boolean hasPendingExtraction(MemoryScope scope) {
        return extractionMapper.countPendingProbe(scope.tenantId(), scope.subjectId()) > 0;
    }

    /**
     * 入队待抽取会话：记下"这个会话有越过游标的轮次"，
     * 并在没有运行中任务时抢下"在途"槽位。
     *
     * @return 更新**之前**的主体快照 + 这次调用是否该负责投递任务。
     *         一串连发的轮次因此产出恰好一个任务，且**绝不会丢掉某一轮**。
     */
    public MemoryRepository.EnqueueResult enqueuePendingSession(MemoryScope scope, Long sessionId, Duration timeout) {
        boolean[] shouldSend = {false};
        MemorySubject snapshot = withLock(scope, subject -> {
            MemorySubject before = subject.copy();
            importLegacySessions(scope, subject);
            enqueueExtractionSession(scope, subject, sessionId, true);

            OffsetDateTime now = OffsetDateTime.now();
            boolean running = !subject.getExtractionState().getLeaseId().isEmpty()
                    && subject.getExtractionState().leaseUntilAfter(now);
            boolean queued = subject.getExtractScheduledAt() != null
                    && Duration.between(subject.getExtractScheduledAt(), now).compareTo(timeout) < 0;
            if (!running && !queued && hasPendingExtraction(scope)) {
                subject.setExtractScheduledAt(now);
                shouldSend[0] = true;
            }
            saveExtractionState(scope, subject, now);
            return before;
        });
        return new MemoryRepository.EnqueueResult(snapshot, shouldSend[0]);
    }

    /**
     * 租下一个待抽取快照，但**不移除**持久工作。
     *
     * @return {@code null} 表示没有剩活了；{@code retryAt} 非零表示租约正忙、请延后；
     *         {@code sessions} 非空表示这批已被本 worker 租下
     */
    public MemoryExtractionBatch claimPendingSessions(MemoryScope scope, Long fallbackSession,
                                                      String leaseId, Duration ttl) {
        return withLock(scope, subject -> {
            OffsetDateTime now = OffsetDateTime.now();
            if (!subject.getExtractionState().getLeaseId().isEmpty()
                    && subject.getExtractionState().leaseUntilAfter(now)) {
                return MemoryExtractionBatch.retryAt(subject.getExtractionState().getLeaseUntil());
            }
            importLegacySessions(scope, subject);
            // 遗留负载只引导一次；重复调用不能把一个已经排干的行重新激活。
            enqueueExtractionSession(scope, subject, fallbackSession, false);

            List<MemoryExtractionSession> sessions = extractionMapper.listPending(
                    scope.tenantId(), scope.subjectId(), MemoryKinds.MAX_PENDING_SESSIONS);
            if (sessions.isEmpty()) {
                saveExtractionState(scope, subject, now);
                return null;
            }
            subject.getExtractionState().setLeaseId(leaseId);
            subject.getExtractionState().setLeaseUntil(now.plus(ttl));
            saveExtractionState(scope, subject, now);
            return MemoryExtractionBatch.of(sessions);
        });
    }

    /**
     * 抽取检查点：确认一个已处理的片段
     * （或一次记录在案的跳过）。并发的 enqueue 会改 {@code revision} 并让该会话保持 pending。
     *
     * <p>{@code failed_at} 为空时才重置失败计数——也就是"这次不是失败后的重试"。</p>
     */
    public void checkpointExtraction(MemoryScope scope, String leaseId, MemoryExtractionSession session,
                                     MemoryMessageCursor cursor, boolean drained) {
        withLock(scope, subject -> {
            if (!validExtractionLease(subject, leaseId)) {
                throw new MemoryExtractionLeaseLostException();
            }
            MemoryExtractionSession progress = extractionMapper.selectBySessionId(
                    scope.tenantId(), scope.subjectId(), session.getSessionId());
            if (progress == null) {
                throw new MemorySubjectMissingException();
            }
            MemoryMessageCursor effective = cursor.after(progress.getCursor())
                    ? cursor : progress.getCursor();
            // 只更新这一行即可转动未完成的工作，不必重写主体的整段历史。
            // 已完成的游标仍然是一条小的、有索引的记录。
            boolean pending = !drained || progress.getRevision() != session.getRevision();
            extractionMapper.checkpoint(scope.tenantId(), scope.subjectId(), session.getSessionId(),
                    effective.getAt(), IdCodec.optional(effective.getId(), "cursorId"), pending,
                    progress.getFailedAt() == null, OffsetDateTime.now());
            return null;
        });
    }

    /**
     * 记录抽取失败：超过有界的
     * "输出不合法"重试预算后返回 {@code true}。它保存失败区间，但**不存对话原文**。
     *
     * <p>重试次数只在"失败区间起点就是当前游标"时才累加——也就是说，
     * 只有**卡在同一个地方**反复失败才算数。</p>
     *
     * @return {@code true} = 该跳过这个会话了（已经试满 3 次）
     */
    public boolean recordExtractionFailure(MemoryScope scope, String leaseId,
                                           MemoryExtractionFailure failure) {
        boolean[] skip = {false};
        withLock(scope, subject -> {
            if (!validExtractionLease(subject, leaseId)) {
                throw new MemoryExtractionLeaseLostException();
            }
            Long sessionId = failure.session().getSessionId();
            MemoryExtractionSession progress = extractionMapper.selectBySessionId(
                    scope.tenantId(), scope.subjectId(), sessionId);
            if (progress == null) {
                throw new MemorySubjectMissingException();
            }
            int attempts = 1;
            if (progress.failedFromEqualsCursor()) {
                attempts += progress.getFailureCount();
            }
            skip[0] = attempts >= MemoryRepository.MAX_EXTRACTION_ATTEMPTS;
            OffsetDateTime now = OffsetDateTime.now();
            extractionMapper.recordFailure(scope.tenantId(), scope.subjectId(), sessionId,
                    attempts, failure.code(), skip[0] ? now : null,
                    progress.getCursorAt(), progress.getCursorId(),
                    failure.end().getAt(), IdCodec.optional(failure.end().getId(), "failedToId"), now);
            return null;
        });
        return skip[0];
    }

    /**
     * 收尾抽取：清掉租约、清掉在途标记、
     * 并记下"这个主体刚抽过"。
     *
     * <p>⚠️ 这里的租约判定**只看 leaseId、不看是否过期**——与
     * {@link #validExtractionLease} 不同，别统一。</p>
     */
    public void finishExtraction(MemoryScope scope, String leaseId) {
        withLock(scope, subject -> {
            if (!subject.getExtractionState().getLeaseId().equals(leaseId)) {
                throw new MemoryExtractionLeaseLostException();
            }
            subject.getExtractionState().setLeaseId("");
            subject.getExtractionState().setLeaseUntil(ZeroTimeSerializer.ZERO_DATE_TIME);
            subject.setExtractScheduledAt(null);
            OffsetDateTime now = OffsetDateTime.now();
            saveExtractionState(scope, subject, now);
            subjectMapper.updateLastExtractedAt(scope.tenantId(), scope.subjectId(), now);
            return null;
        });
    }

    /**
     * 释放在途槽位：
     * 租约对不上时**静默返回**（不是错误）——空 leaseID 只该释放一个排队的任务，
     * 绝不该释放一个正在跑的 worker。
     */
    public void releaseExtractionSlot(MemoryScope scope, String leaseId) {
        withLock(scope, subject -> {
            if (!subject.getExtractionState().getLeaseId().equals(leaseId)) {
                return null;
            }
            subject.getExtractionState().setLeaseId("");
            subject.getExtractionState().setLeaseUntil(ZeroTimeSerializer.ZERO_DATE_TIME);
            subject.setExtractScheduledAt(null);
            saveExtractionState(scope, subject, OffsetDateTime.now());
            return null;
        });
    }

    // ── 内部工具 ───────────────────────────────────────────────────────────

    /** 有效租约：租约 id 相同**且**还没过期。 */
    private static boolean validExtractionLease(MemorySubject subject, String leaseId) {
        return subject.getExtractionState().getLeaseId().equals(leaseId)
                && subject.getExtractionState().leaseUntilAfter(OffsetDateTime.now());
    }

    /**
     * 抽取状态四列的落库：两个 jsonb 带类型处理器。
     *
     * <p>{@code now} 由调用方给：统一传同一个 {@code now}，
     * 让同一事务里的所有时间戳一致（更严格，不更松）。</p>
     */
    private void saveExtractionState(MemoryScope scope, MemorySubject subject, OffsetDateTime now) {
        // ⚠️ null → 空列表：这一列的落库语义是 null 写 `[]`（**不是** NULL），
        // 而 MyBatis 的 BaseTypeHandler 对 null 参数走的是 setNull。
        // 所以必须在这里归一。
        List<String> pending = subject.getPendingSessions() == null
                ? new ArrayList<>() : subject.getPendingSessions();
        subjectMapper.saveExtractionState(scope.tenantId(), scope.subjectId(),
                subject.getExtractionState(), pending, subject.getExtractScheduledAt(), now);
    }

    /**
     * 把遗留的
     * {@code pending_sessions} 数组一次性导入有索引的进度行，然后把数组清空。
     *
     * <p>清空这一步**由紧随其后的 {@code saveExtractionState} 落库**
     * （本方法只改内存里的 subject）。</p>
     */
    private void importLegacySessions(MemoryScope scope, MemorySubject subject) {
        List<String> legacy = subject.getPendingSessions();
        if (legacy != null) {
            for (String id : legacy) {
                enqueueExtractionSession(scope, subject, IdCodec.optional(id, "sessionId"), false);
            }
        }
        subject.setPendingSessions(new ArrayList<>());
    }

    /**
     * 插入一条抽取进度行：
     * {@code revision} 恒为 1、{@code pending} 恒为 true，
     * 游标从主体的 {@code extract_cursor} 继承（升级边界，**冻结**不再推进）。
     *
     * <p>{@code bump=true} 时改成 {@code revision = revision + 1, pending = true}。</p>
     */
    private void enqueueExtractionSession(MemoryScope scope, MemorySubject subject, Long id, boolean bump) {
        if (id == null) {
            return;
        }
        MemoryExtractionSession row = new MemoryExtractionSession();
        row.setTenantId(subject.getTenantId());
        row.setSubjectId(subject.getSubjectId());
        row.setSessionId(id);
        row.setRevision(1);
        row.setPending(true);
        if (subject.getExtractCursor() != null) {
            row.setCursorAt(subject.getExtractCursor());
        }
        row.setUpdatedAt(OffsetDateTime.now());

        if (postgres) {
            if (bump) {
                extractionMapper.upsertBumpPostgres(row);
            } else {
                extractionMapper.insertIfAbsentPostgres(row);
            }
            return;
        }
        // H2：没有 ON CONFLICT，用"先试 UPDATE 自增、没命中再插"的等价写法。
        if (bump && extractionMapper.bumpExisting(row) > 0) {
            return;
        }
        extractionMapper.insertIfAbsentOther(row);
    }

    /**
     * 落库插入时对**零值字段**用默认值填入**并回写实体**
     * （importance → 3、origin → extracted、status → active）。
     *
     * <p>对 {@code memory_items} 真正生效的只有三个字段——
     * 其余（{@code topic}/{@code normalized_key}/{@code replaces_id}/{@code use_count}）
     * 的默认值就是它们各自的零值，填不填一个样。显式写出来是为了将来改 DDL 时不会静默漂移。</p>
     */
    static void applyInsertDefaults(MemoryItem item) {
        if (item.getImportance() == 0) {
            item.setImportance(3);
        }
        if (item.getOrigin().isEmpty()) {
            item.setOrigin(MemoryKinds.ORIGIN_EXTRACTED);
        }
        if (item.getStatus().isEmpty()) {
            item.setStatus(MemoryKinds.STATUS_ACTIVE);
        }
    }

    /**
     * CREATE 时的时间戳规则：{@code created_at} **零值才补 now**，
     * {@code updated_at} **无论传什么都被覆盖成 now**。
     *
     * <p>这是 {@code memory_subjects} / {@code memory_items} / {@code memory_topic_stats} /
     * {@code memory_doc_affinity} / {@code memory_item_embeddings} 五张表的共同规则
     * （{@code created_at} 与 {@code updated_at} 都在）。</p>
     */
    static void stampForCreate(MemorySubject subject) {
        OffsetDateTime now = OffsetDateTime.now();
        if (ZeroTimeSerializer.isZeroValue(subject.getCreatedAt())) {
            subject.setCreatedAt(now);
        }
        subject.setUpdatedAt(now);
    }

    /** 同 {@link #MemoryRepository.stampForCreate(MemorySubject)}，条目版。 */
    static void stampForCreate(MemoryItem item) {
        OffsetDateTime now = OffsetDateTime.now();
        if (ZeroTimeSerializer.isZeroValue(item.getCreatedAt())) {
            item.setCreatedAt(now);
        }
        item.setUpdatedAt(now);
    }

    /** 就地用 {@code source} 的内容改写 {@code target}（调用方的对象）。 */
    static void copyInto(MemoryItem target, MemoryItem source) {
        target.setId(source.getId());
        target.setTenantId(source.getTenantId());
        target.setSubjectId(source.getSubjectId());
        target.setKind(source.getKind());
        target.setContent(source.getContent());
        target.setTopic(source.getTopic());
        target.setNormalizedKey(source.getNormalizedKey());
        target.setImportance(source.getImportance());
        target.setOrigin(source.getOrigin());
        target.setStatus(source.getStatus());
        target.setSourceSessionId(source.getSourceSessionId());
        target.setSourceMessageId(source.getSourceMessageId());
        target.setValidFrom(source.getValidFrom());
        target.setInvalidAt(source.getInvalidAt());
        target.setExpiresAt(source.getExpiresAt());
        target.setReplacesId(source.getReplacesId());
        target.setSupersededBy(source.getSupersededBy());
        target.setLastUsedAt(source.getLastUsedAt());
        target.setUseCount(source.getUseCount());
        target.setInferred(source.isInferred());
        target.setCreatedAt(source.getCreatedAt());
        target.setUpdatedAt(source.getUpdatedAt());
    }

    // ── pgvector 列就绪探测 ──────────────────────

    /** 数据库侧排名（只在 {@code vectorColumnReady()} 为真时进来）。 */

}
