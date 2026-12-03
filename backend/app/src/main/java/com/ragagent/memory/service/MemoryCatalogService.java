package com.ragagent.memory.service;

import com.ragagent.auth.api.MemoryConfig;
import com.ragagent.auth.api.MemoryKeys;
import com.ragagent.auth.api.MemoryKinds;
import com.ragagent.framework.pagination.PageResult;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.memory.config.MemorySettings;
import com.ragagent.memory.domain.MemoryText;
import com.ragagent.memory.domain.MemoryTopicStat;
import com.ragagent.memory.domain.item.MemoryItem;
import com.ragagent.memory.domain.scope.MemoryScope;
import com.ragagent.memory.domain.scope.MemorySubject;
import com.ragagent.memory.dto.MemoryDocAffinity;
import com.ragagent.memory.dto.MemoryDocView;
import com.ragagent.memory.dto.MemoryTopicView;
import com.ragagent.memory.repository.MemoryRepository;
import com.ragagent.memory.service.write.MemoryScopeExceptions;
import com.ragagent.memory.service.write.MemoryScopeGate;
import com.ragagent.memory.service.write.MemoryScopes;
import com.ragagent.memory.service.write.MemoryWritePipeline;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 记忆目录的管理面：条目 CRUD、主题的晋升/改名/别名、文档视图、清空与墓碑、设置开关、
 * 确认/拒绝，以及容量重建的触发。
 *
 * <p>直接持有写路径管线与作用域判定，不回引 {@link MemoryService}。</p>
 */
final class MemoryCatalogService {

    private static final Logger log = LoggerFactory.getLogger(MemoryCatalogService.class);

    private final MemoryRepository repo;
    private final MemoryLockedOperations lockedOps;
    private final MemoryScopeGate scopeGate;
    private final MemoryWritePipeline writePipeline;
    private final MemoryVectorService vectorService;

    MemoryCatalogService(MemoryRepository repo, MemoryLockedOperations lockedOps,
                     MemoryScopeGate scopeGate,
                     MemoryWritePipeline writePipeline, MemoryVectorService vectorService) {
        this.repo = repo;
        this.lockedOps = lockedOps;
        this.scopeGate = scopeGate;
        this.writePipeline = writePipeline;
        this.vectorService = vectorService;
    }

    /** 记忆管理器的条目列表。 */
    public PageResult<MemoryItem> listItems(String status, int limit, int offset) {
        MemoryScope scope = MemoryScopes.resolve();
        return repo.listItems(scope, status, limit, offset);
    }

    /** 已计数但还没被提升的主体的视图。 */
    public PageResult<MemoryTopicView> listTopics(int limit, int offset) {
        MemoryScope scope = MemoryScopes.resolve();
        PageResult<MemoryTopicStat> page = repo.listUnpromotedTopics(scope, limit, offset);
        int threshold = scopeGate.workspaceConfig(scope.tenantId()).effectiveInterestThreshold();
        List<MemoryTopicView> views = new ArrayList<>(page.items().size());
        for (MemoryTopicStat stat : page.items()) {
            MemoryTopicView view = MemoryTopicView.fromStat(stat, threshold);
            if (view != null) {
                views.add(view);
            }
        }
        return PageResult.of(views, page.total());
    }

    /**
     * 取一条还没被提升的主题，否则
     * {@link MemoryScopeExceptions.ItemNotFound}。
     *
     * <p>"已经提升过"与"不存在"刻意回同一个错误——与 {@code ErrItemNotFound} 的
     * 那条注释同一个理由。</p>
     */
    MemoryTopicStat unpromotedTopic(MemoryScope scope, Long id) {
        MemoryTopicStat stat = repo.topicById(scope, id);
        if (stat == null || stat.getPromotedAt() != null) {
            throw new MemoryScopeExceptions.ItemNotFound();
        }
        return stat;
    }

    /** 把一个被计数的主体立刻变成兴趣，不再等剩余命中数。 */
    public MemoryItem promoteTopic(Long id) {
        MemoryService.ScopeState state = scopeGate.evaluate();
        if (!state.ok()) {
            throw new MemoryScopeExceptions.Disabled();
        }
        MemoryTopicStat stat = unpromotedTopic(state.scope(), id);
        MemoryItem item = new MemoryItem();
        item.setKind(MemoryKinds.KIND_INTEREST);
        item.setTopic(stat.getTopic());
        item.setContent(stat.getTopic());
        item.setImportance(3);
        item.setOrigin(MemoryKinds.ORIGIN_MANUAL);
        MemoryItem created = writePipeline.write(state.scope(), state.cfg(), item);
        try {
            repo.markTopicPromoted(state.scope(), stat.getNormalizedKey());
        } catch (RuntimeException e) {
            log.warn("memory: mark topic promoted failed", e);
        }
        return created;
    }

    /**
     * 把一个已到阈值的主体落成抽取来的兴趣条目，并记下提升状态。
     *
     * <p>主题观察（{@link MemoryInsightService}）在阈值到达时走到这里；
     * 写入失败不改变主体本身的提升标记——观察侧照常上报，避免同一条
     * 主题在下一轮被重新计数。</p>
     */
    void promoteInterest(MemoryScope scope, MemoryConfig cfg, String topic, String key) {
        MemoryItem interest = new MemoryItem();
        interest.setKind(MemoryKinds.KIND_INTEREST);
        interest.setTopic(topic);
        interest.setContent(topic);
        interest.setImportance(3);
        interest.setOrigin(MemoryKinds.ORIGIN_EXTRACTED);
        try {
            writePipeline.write(scope, cfg, interest);
        } catch (MemoryScopeExceptions.PreviouslyForgotten e) {
            // 用户忘过一次的主题不该在之后每一个问题上重新自我提议。
        } catch (MemoryScopeExceptions.SensitiveContent e) {
            // 同上：不算失败。
        } catch (RuntimeException e) {
            log.warn("memory: promote interest failed", e);
        }
        try {
            repo.markTopicPromoted(scope, key);
        } catch (RuntimeException e) {
            log.warn("memory: mark topic promoted failed", e);
        }
    }

    /**
     * 停止跟踪一个主体，并记住这次拒绝，
     * 免得自动提升又把这个标签带回来。
     */
    public void deleteTopic(Long id) {
        MemoryScope scope = MemoryScopes.resolve();
        MemoryTopicStat stat = unpromotedTopic(scope, id);
        tombstoneTopic(scope, stat);
        repo.deleteTopic(scope, id);
    }

    /** 当作习惯被引用过足够多次的文档。 */
    public PageResult<MemoryDocView> listDocuments(int limit, int offset) {
        MemoryScope scope = MemoryScopes.resolve();
        PageResult<MemoryDocAffinity> page = repo.listFamiliarDocs(
                scope, MemoryConfig.MEMORY_DOC_AFFINITY_MIN_HITS, limit, offset);
        List<MemoryDocView> views = new ArrayList<>(page.items().size());
        for (MemoryDocAffinity row : page.items()) {
            MemoryDocView view = MemoryDocView.fromAffinity(row);
            if (view != null) {
                views.add(view);
            }
        }
        return PageResult.of(views, page.total());
    }

    /** 不再把某个文档当个人检索信号。 */
    public void deleteDocument(Long id) {
        MemoryScope scope = MemoryScopes.resolve();
        if (repo.docAffinityById(scope, id) == null) {
            throw new MemoryScopeExceptions.ItemNotFound();
        }
        repo.deleteDocAffinity(scope, id);
    }

    /**
     * 这个人反复引用的文档 id。
     *
     * <p>任何失败都回空，好让调用方无条件使用它。</p>
     */
    public List<String> familiarKnowledgeIds() {
        MemoryScope scope;
        try {
            scope = MemoryScopes.resolve();
        } catch (MemoryScopeExceptions.NoScope e) {
            return null;
        }
        List<MemoryDocAffinity> rows;
        try {
            rows = repo.topDocAffinity(scope, 200);
        } catch (RuntimeException e) {
            log.warn("memory: load familiar documents failed", e);
            return null;
        }
        if (rows == null) {
            return null;
        }
        List<String> ids = new ArrayList<>(rows.size());
        for (MemoryDocAffinity row : rows) {
            if (row == null || row.getKnowledgeId() == null
                    || row.getHits() < MemoryConfig.MEMORY_DOC_AFFINITY_MIN_HITS) {
                continue;
            }
            ids.add(IdCodec.format(row.getKnowledgeId()));
        }
        return ids;
    }

    /**
     * 这个主题（或它的任一个别名）被刻意忘掉过吗。
     *
     * <p>查墓碑失败时**继续**，而不是当成"没忘过"就返回——
     * 它只是跳过那一个标签。</p>
     */
    boolean topicWasForgotten(MemoryScope scope, String... labels) {
        Set<String> seen = new LinkedHashSet<>();
        for (String label : labels) {
            String fingerprint = MemoryText.fingerprint(MemoryText.sanitizeMemoryContent(label));
            if (fingerprint.isEmpty()) {
                continue;
            }
            if (!seen.add(fingerprint)) {
                continue;
            }
            boolean forgotten;
            try {
                forgotten = repo.hasTombstone(scope, fingerprint);
            } catch (RuntimeException e) {
                log.warn("memory: check forgotten topic failed", e);
                continue;
            }
            if (forgotten) {
                return true;
            }
        }
        return false;
    }

    /** 把一条主题连同它的全部别名记成"被拒绝"。 */
    void tombstoneTopic(MemoryScope scope, MemoryTopicStat stat) {
        if (stat == null) {
            return;
        }
        List<String> labels = new ArrayList<>();
        if (!stat.getTopic().isEmpty()) {
            labels.add(stat.getTopic());
        }
        if (stat.getAliases() != null) {
            labels.addAll(stat.getAliases());
        }
        Set<String> seen = new LinkedHashSet<>();
        for (String label : labels) {
            String content = MemoryText.sanitizeMemoryContent(label);
            String fingerprint = MemoryText.fingerprint(content);
            if (fingerprint.isEmpty()) {
                continue;
            }
            if (!seen.add(fingerprint)) {
                continue;
            }
            try {
                repo.addTombstone(scope, stat.getTopic(), fingerprint, null);
            } catch (RuntimeException e) {
                log.warn("memory: record topic tombstone failed", e);
            }
        }
    }

    /**
     * 加一条用户自己敲进来的记忆。
     *
     * <p>它走与其它一切相同的写路径，所以一条手写的记忆可以**取代**同主题上
     * 抽取出来的一条，而不是并排躺着。</p>
     */
    public MemoryItem createItem(String kind, String content, int importance) {
        MemoryService.ScopeState state = scopeGate.evaluate();
        if (!state.ok()) {
            throw new MemoryScopeExceptions.Disabled();
        }
        if (!MemoryKinds.isValid(kind)) {
            kind = MemoryKinds.KIND_FACT;
        }
        if (importance <= 0) {
            importance = 3;
        }
        MemoryItem item = new MemoryItem();
        item.setKind(kind);
        item.setContent(content);
        item.setImportance(importance);
        item.setOrigin(MemoryKinds.ORIGIN_MANUAL);
        return writePipeline.write(state.scope(), state.cfg(), item);
    }

    /**
     * 从记忆管理器里编辑一条。
     * 被编辑过的条目会变成 manual，这样之后的抽取不会悄悄撤销用户的更正。
     */
    public MemoryItem updateItem(Long id, String content, int importance) {
        MemoryScope scope = MemoryScopes.resolve();
        MemoryItem existing = repo.getItem(scope, id);
        if (existing == null) {
            throw new MemoryScopeExceptions.ItemNotFound();
        }
        String sanitized = MemoryText.sanitizeMemoryContent(content);
        if (sanitized.isEmpty()) {
            throw new MemoryScopeExceptions.EmptyContent();
        }
        MemoryText.Redaction redaction = MemoryText.redactSensitive(sanitized);
        if (redaction.changed()) {
            if (MemoryText.isMostlyRedacted(redaction.content())) {
                throw new MemoryScopeExceptions.SensitiveContent();
            }
            sanitized = MemoryText.sanitizeMemoryContent(redaction.content());
        }
        // 保留原来的主题：用户在更正陈述，不是把它重新归到另一个主题下，
        // 而复用主题正是让这条更正能够取代未来某次抽取的原因。
        String normalizedKey = MemoryKeys.itemKey(existing.getTopic(), sanitized);
        int clamped = MemoryText.clampImportance(importance);
        lockedOps.updateItemContent(scope, id, sanitized, normalizedKey, clamped);
    writePipeline.rebuildBlock(scope);
        MemoryItem updated = repo.getItem(scope, id);
        vectorService.storeItemEmbedding(scope, scopeGate.workspaceConfig(scope.tenantId()), updated);
        return updated;
    }

    /**
     * 永久忘掉一条记忆。
     */
    public void deleteItem(Long id) {
        MemoryScope scope = MemoryScopes.resolve();
        MemoryItem existing = repo.getItem(scope, id);
        if (existing == null) {
            throw new MemoryScopeExceptions.ItemNotFound();
        }
        // 在删行之前先记下这次拒绝。删掉一条蒸馏马上要从同一条消息重新推导出来的记忆，
        // 正是用户"同一个东西删两次然后不再信任这个功能"的来路。
        try {
            repo.addTombstone(scope, existing.getTopic(),
                    MemoryText.fingerprint(existing.getContent()), existing.getSourceMessageId());
        } catch (RuntimeException e) {
            log.warn("memory: record tombstone failed", e);
        }
        lockedOps.deleteItem(scope, id);
    writePipeline.rebuildBlock(scope);
    }

    /** 忘掉调用者记忆空间里的一切。 */
    public long clear() {
        MemoryScope scope = MemoryScopes.resolve();
        // 清空是对当前存着的一切的拒绝，所以它留下的墓碑与逐条删除一样。
        tombstoneEverything(scope);
        long removed = repo.deleteAll(scope);
        repo.deleteAllTopics(scope);
        repo.deleteAllDocAffinity(scope);
    writePipeline.rebuildBlock(scope);
        return removed;
    }

    /**
     * 为清空删掉的每一条记忆记一次拒绝。
     *
     * <p>一个主体最多保留 {@code MaxMemoryTombstones} 条拒绝，而存储能持有的行远多于此：
     * {@code max_items} 只管活跃记忆，被取代与被归档的行可以无上限堆积。所以读一页平铺的
     * 列表会把整个预算花在"恰好最新的那些"上，一条活着的记忆可能一条墓碑都没有，
     * 于是又可以自由地被重新推导出来。</p>
     *
     * <p>按状态逐个走，是把预算花在**能改变行为**的地方：用户还在被服务的，
     * 然后是在等他决定的，最后是其余。总数封顶，好让这次调用不会把自己更早、
     * 更重要的那些行挤掉。</p>
     */
    void tombstoneEverything(MemoryScope scope) {
        int budget = MemoryKinds.MAX_TOMBSTONES;
        for (String status : List.of(MemoryKinds.STATUS_ACTIVE, MemoryKinds.STATUS_PENDING,
                MemoryKinds.STATUS_ARCHIVED, MemoryKinds.STATUS_SUPERSEDED)) {
            if (budget <= 0) {
                return;
            }
            PageResult<MemoryItem> page;
            try {
                page = repo.listItems(scope, status, budget, 0);
            } catch (RuntimeException e) {
                log.warn("memory: list {} items during clear failed", status, e);
                continue;
            }
            for (MemoryItem item : page.items()) {
                if (item == null) {
                    continue;
                }
                try {
                    repo.addTombstone(scope, item.getTopic(), MemoryText.fingerprint(item.getContent()),
                            item.getSourceMessageId());
                } catch (RuntimeException e) {
                    log.warn("memory: record tombstone during clear failed", e);
                }
                budget--;
            }
        }
    }

    /** 设置界面渲染的那个合并视图。 */
    public MemorySettings getSettings() {
        MemoryScope scope = MemoryScopes.resolve();
        MemoryConfig cfg = scopeGate.workspaceConfig(scope.tenantId());
        MemorySettings settings = new MemorySettings();
        settings.setWorkspaceEnabled(cfg.memoryEnabled());
        settings.setUserEnabled(true);
        settings.setWriteMode(cfg.getWriteMode());
        settings.setMaxItems(cfg.effectiveMaxItems());
        if (settings.getWriteMode().isEmpty()) {
            settings.setWriteMode(MemoryConfig.WRITE_MODE_EXPLICIT_ONLY);
        }
        MemorySubject subject = repo.getSubject(scope);
        if (subject != null) {
            settings.setUserEnabled(subject.isEnabled());
            settings.setItemCount(subject.getItemCount());
        }
        try {
            settings.setItemCount((int) repo.countActive(scope));
        } catch (RuntimeException e) {
            // 计数查询失败时保留主体行上的那一份。
        }
        settings.setEffective(settings.isWorkspaceEnabled() && settings.isUserEnabled());
        return settings;
    }

    /** 翻转调用者自己的退出开关。 */
    public void setEnabled(boolean enabled) {
        MemoryScope scope = MemoryScopes.resolve();
        repo.updateSubjectEnabled(scope, enabled);
    }

    /** 接受系统推断出来的东西，让它开始被使用。 */
    public MemoryItem confirmItem(Long id) {
        MemoryScope scope = MemoryScopes.resolve();
        MemoryItem existing = repo.getItem(scope, id);
        if (existing == null) {
            throw new MemoryScopeExceptions.ItemNotFound();
        }
        lockedOps.confirmPendingItem(scope, id);
    writePipeline.enforceCapacity(scope, scopeGate.workspaceConfig(scope.tenantId()));
    writePipeline.rebuildBlock(scope);
        return repo.getItem(scope, id);
    }

    /**
     * 拒绝一条推断。
     *
     * <p>它删掉而不是归档，这样墓碑就能阻止同一个猜测下周再被提出来。</p>
     */
    public void rejectItem(Long id) {
        deleteItem(id);
    }

    /**
     * 给一个主体采纳更好的标签，并让一切指向它的东西跟上。
     *
     * <p>一次合并留下的标签否则就只是"先到的那个措辞"，而那个标签不是装饰性的：
     * 它被当作这个人的词汇喂给查询改写器，也展示给他看我们以为他在乎什么。</p>
     *
     * @return {@code [label, key]}——继续用下去的那两个值
     */
    String[] renameTopic(MemoryScope scope, MemoryTopicStat stat, String newLabel, String currentKey) {
        String newKey = MemoryKeys.normalizeTopicKey(newLabel);
        boolean renamed;
        try {
            renamed = repo.renameTopic(scope, currentKey, newKey, newLabel);
        } catch (RuntimeException e) {
            log.warn("memory: rename topic {} failed", stat.getTopic(), e);
            return new String[]{stat.getTopic(), currentKey};
        }
        if (!renamed) {
            return new String[]{stat.getTopic(), currentKey};
        }
        log.info("memory: renamed topic {} to {}", stat.getTopic(), newLabel);
        renameInterestItem(scope, stat.getTopic(), newLabel);
        return new String[]{newLabel, newKey};
    }

    /**
     * 让提升出来的兴趣与它的主体保持同步。
     *
     * <p>它只碰"仍然一字不差地读作旧标签"的条目。别的都被用户编辑过，
     * 悄悄覆盖别人自己的措辞比让两者稍微不同步更糟。</p>
     */
    void renameInterestItem(MemoryScope scope, String oldLabel, String newLabel) {
        List<MemoryItem> items;
        try {
            items = repo.listActiveByKinds(scope, List.of(MemoryKinds.KIND_INTEREST), 100);
        } catch (RuntimeException e) {
            log.warn("memory: load interests for rename failed", e);
            return;
        }
        if (items == null) {
            return;
        }
        for (MemoryItem item : items) {
            if (item == null || !item.getContent().equals(oldLabel)) {
                continue;
            }
            try {
                lockedOps.updateItemContent(scope, item.getId(), newLabel,
                        MemoryKeys.itemKey(newLabel, newLabel), item.getImportance());
            } catch (RuntimeException e) {
                log.warn("memory: rename interest item failed", e);
                continue;
            }
            // 向量里还拼着旧标签，所以语义召回会继续匹配一个这个主体已经不再用的名字。
            try {
                repo.deleteItemEmbedding(scope, item.getId());
            } catch (RuntimeException e) {
                log.warn("memory: drop renamed interest embedding failed", e);
            }
    writePipeline.rebuildBlock(scope);
            return;
        }
    }

    /** 一个主体已经以多少种措辞被认识。 */
    int topicAliasCount(MemoryScope scope, String key) {
        MemoryTopicStat stat;
        try {
            stat = repo.topicByKey(scope, key);
        } catch (RuntimeException e) {
            return 0;
        }
        if (stat == null || stat.getAliases() == null) {
            return 0;
        }
        return stat.getAliases().size();
    }

    /**
     * 丢掉从这个主体提升出来的那条兴趣的向量。
     * 尽力而为：在一个维护周期里没有向量只损失一条记忆的语义召回，而这条记忆全程都还能
     * 靠措辞被找到。
     */
    void invalidateInterestEmbedding(MemoryScope scope, String topic) {
        List<MemoryItem> items;
        try {
            items = repo.listActiveByKinds(scope, List.of(MemoryKinds.KIND_INTEREST), 100);
        } catch (RuntimeException e) {
            log.warn("memory: load interests for re-embedding failed", e);
            return;
        }
        if (items == null) {
            return;
        }
        for (MemoryItem item : items) {
            if (item == null || !item.getContent().equals(topic)) {
                continue;
            }
            try {
                repo.deleteItemEmbedding(scope, item.getId());
            } catch (RuntimeException e) {
                log.warn("memory: drop interest embedding failed", e);
            }
            return;
        }
    }
}
