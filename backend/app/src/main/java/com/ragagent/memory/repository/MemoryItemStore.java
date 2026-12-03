package com.ragagent.memory.repository;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.ragagent.auth.api.MemoryKinds;
import com.ragagent.framework.jsonbind.ZeroTimeSerializer;
import com.ragagent.framework.pagination.PageResult;
import com.ragagent.memory.domain.item.MemoryItem;
import com.ragagent.memory.domain.item.MemoryTombstone;
import com.ragagent.memory.domain.scope.MemoryScope;
import com.ragagent.memory.domain.scope.MemorySubject;
import com.ragagent.memory.domain.scope.MemorySubjectMissingException;
import com.ragagent.memory.mapper.MemoryItemEmbeddingMapper;
import com.ragagent.memory.mapper.MemoryItemMapper;
import com.ragagent.memory.mapper.MemorySubjectMapper;
import com.ragagent.memory.mapper.MemoryTombstoneMapper;
import com.ragagent.memory.support.MemoryConflictException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * 记忆条目与墓碑的读写：条目 CRUD 与批量维护、召回所需的各类查询、
 * 保存/确认的生命周期事务，以及墓碑的增删查。
 *
 * <p>持有 {@link MemoryRepository} 回引以访问各 mapper 与事务模板；本类不得独立实例化。</p>
 *
 * <p>对象 ID 已统一为 {@link Long}：自定义 {@code @Insert} 不套 MyBatis-Plus 的
 * {@code ASSIGN_ID}，因此墓碑插入显式使用 {@link IdWorker}。</p>
 */
final class MemoryItemStore {


    private final MemorySubjectMapper subjectMapper;
    private final MemoryItemEmbeddingMapper embeddingMapper;
    private final MemoryItemMapper itemMapper;
    private final MemoryTombstoneMapper tombstoneMapper;
    private final boolean postgres;

    MemoryItemStore(MemorySubjectMapper subjectMapper,
                    MemoryItemEmbeddingMapper embeddingMapper,
                    MemoryItemMapper itemMapper,
                    MemoryTombstoneMapper tombstoneMapper,
                    boolean postgres) {
        this.subjectMapper = subjectMapper;
        this.embeddingMapper = embeddingMapper;
        this.itemMapper = itemMapper;
        this.tombstoneMapper = tombstoneMapper;
        this.postgres = postgres;
    }

    /** 主体行锁后执行读写；事务边界由 Service（{@code MemoryLockedOperations}）开启。 */
    private <T> T withLock(MemoryScope scope, Function<MemorySubject, T> work) {
        return work.apply(MemorySubjectLock.acquire(subjectMapper, scope));
    }

    // ── 条目：写 ───────────────────────────────────────────────────────────

    /**
     * 插入条目：id 为空则生成、{@code valid_from} 为零值则补 {@code now}、
     * {@code status} 为空则 active，然后插入。
     *
     * <p>注意顺序：先补 {@code status}，
     * 所以"零值 → 默认值"的替换在这里是显式写出来的。</p>
     */
    public void createItem(MemoryItem item) {
        if (item.getId() == null) {
            item.setId(IdWorker.getId());
        }
        if (ZeroTimeSerializer.isZeroValue(item.getValidFrom())) {
            item.setValidFrom(OffsetDateTime.now());
        }
        if (item.getStatus().isEmpty()) {
            item.setStatus(MemoryKinds.STATUS_ACTIVE);
        }
        MemoryIndexStore.applyInsertDefaults(item);
        MemoryIndexStore.stampForCreate(item);
        itemMapper.insert(item);
    }

    /** 内容更新：内容变了才删向量、作废提议，最后无条件覆盖五列。 */
    public void updateItemContent(MemoryScope scope, Long id, String content,
                                  String normalizedKey, int importance) {
        withLock(scope, subject -> {
            MemoryItem current = itemMapper.selectScoped(scope.tenantId(), scope.subjectId(), id);
            if (current == null) {
                // 未命中 → 上抛"记录不存在"
                throw new MemorySubjectMissingException();
            }
            if (!current.getContent().equals(content)) {
                embeddingMapper.deleteByItemId(scope.tenantId(), scope.subjectId(), id);
                // 编辑一条已确认的事实，会让基于它旧措辞的提议失效。
                itemMapper.supersedeProposalsOf(scope.tenantId(), scope.subjectId(), id,
                        MemoryKinds.STATUS_PENDING, MemoryKinds.STATUS_SUPERSEDED, OffsetDateTime.now());
            }
            itemMapper.updateItemContent(scope.tenantId(), scope.subjectId(), id, content,
                    normalizedKey, importance, MemoryKinds.ORIGIN_MANUAL, OffsetDateTime.now());
            return null;
        });
    }

    /** 取代单条（status 迁移由 mapper 定义）。 */
    public void supersedeItem(MemoryScope scope, Long id, Long supersededBy) {
        withLock(scope, subject -> {
            itemMapper.supersedeItem(scope.tenantId(), scope.subjectId(), id, supersededBy,
                    MemoryKinds.STATUS_ACTIVE, MemoryKinds.STATUS_PENDING,
                    MemoryKinds.STATUS_SUPERSEDED, OffsetDateTime.now());
            return null;
        });
    }

    /**
     * **物理删**。
     *
     * <p>三步：作废指向它的待确认项 → 删向量 → 删条目。"忘记就是忘记"，
     * 所以这里不软删、也不留墓碑（墓碑由 reject 路径单独写）。</p>
     */
    public void deleteItem(MemoryScope scope, Long id) {
        withLock(scope, subject -> {
            itemMapper.supersedePendingReplacements(scope.tenantId(), scope.subjectId(), id,
                    MemoryKinds.STATUS_PENDING, MemoryKinds.STATUS_SUPERSEDED, OffsetDateTime.now());
            embeddingMapper.deleteByItemId(scope.tenantId(), scope.subjectId(), id);
            itemMapper.deleteScoped(scope.tenantId(), scope.subjectId(), id);
            return null;
        });
    }

    /**
     * 物理删本 scope 的全部条目，返回删了几行。
     *
     * <p>⚠️ 这条 DELETE 只对 {@code memory_items} 生效——**不动**
     * {@code memory_item_embeddings}。清空路径由 service 层另外调
     * {@code deleteAllTopics} / {@code deleteAllDocAffinity} 补齐。
     * 没有外键，所以清空之后向量行确实会留下来——这是既有行为，别"顺手补齐"。</p>
     */
    public long deleteAll(MemoryScope scope) {
        return itemMapper.deleteAllInScope(scope.tenantId(), scope.subjectId());
    }

    /** 使用计数：{@code use_count} 在 SQL 侧自增。 */
    public void touchUsed(MemoryScope scope, List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return;
        }
        itemMapper.touchUsed(scope.tenantId(), scope.subjectId(), ids, OffsetDateTime.now());
    }

    /**
     * 容量归档：留下排名最好的 {@code keep} 条，其余归档。
     *
     * <p>排名是"重要度 → 使用时间 → 生效时间"，**没有衰减曲线**——
     * 一条会悄悄埋掉正确记忆的半衰期，比用户能在列表里看见的硬上限更糟。</p>
     */
    public long archiveLowestRanked(MemoryScope scope, int keep) {
        if (keep <= 0) {
            return 0;
        }
        List<Long> survivors = itemMapper.selectSurvivorIds(scope.tenantId(), scope.subjectId(),
                MemoryKinds.STATUS_ACTIVE, keep);
        return itemMapper.archiveExcept(scope.tenantId(), scope.subjectId(),
                MemoryKinds.STATUS_ACTIVE, MemoryKinds.STATUS_ARCHIVED, survivors, OffsetDateTime.now());
    }

    /** 过期归档：{@code expires_at} 已过的 active 条目归档。 */
    public long expireOverdue(MemoryScope scope) {
        OffsetDateTime now = OffsetDateTime.now();
        return itemMapper.expireOverdue(scope.tenantId(), scope.subjectId(),
                MemoryKinds.STATUS_ACTIVE, MemoryKinds.STATUS_ARCHIVED, now);
    }

    // ── 条目：读 ───────────────────────────────────────────────────────────

    /** 取单条：不存在时回 {@code null}。 */
    public MemoryItem getItem(MemoryScope scope, Long id) {
        return itemMapper.selectScoped(scope.tenantId(), scope.subjectId(), id);
    }

    /** 按 kind 列活跃条目：{@code kinds} 为空时直接回 {@code null}。 */
    public List<MemoryItem> listActiveByKinds(MemoryScope scope, List<String> kinds, int limit) {
        if (kinds == null || kinds.isEmpty()) {
            return null;
        }
        return itemMapper.listActiveByKinds(scope.tenantId(), scope.subjectId(), kinds,
                MemoryKinds.STATUS_ACTIVE, OffsetDateTime.now(), limit);
    }

    /**
     * 常驻块由哪些条目构成。
     *
     * <p>稳定特质按 kind 入选；**用户明确要求记住**的按 origin 入选、不问 kind
     * ——他说了"记住这个"，让这件事取决于他之后的问题恰好与它共享词汇，
     * 是让用户失去对这个功能信任最快的方式。</p>
     */
    public List<MemoryItem> listActiveResident(MemoryScope scope, int limit) {
        return itemMapper.listActiveResident(scope.tenantId(), scope.subjectId(),
                MemoryKinds.RESIDENT, MemoryKinds.ORIGIN_EXPLICIT,
                MemoryKinds.STATUS_ACTIVE, OffsetDateTime.now(), limit);
    }

    /**
     * 记忆管理器的分页列表。
     *
     * <p>{@code limit <= 0} 时取 50（硬编码）；返回值同时带总数与这一页。</p>
     */
    public PageResult<MemoryItem> listItems(MemoryScope scope, String status, int limit, int offset) {
        long total = itemMapper.countListItems(scope.tenantId(), scope.subjectId(), status);
        int effectiveLimit = limit <= 0 ? 50 : limit;
        List<MemoryItem> items = itemMapper.listItems(scope.tenantId(), scope.subjectId(), status,
                effectiveLimit, offset);
        return PageResult.of(items, total);
    }

    /**
     * 用户当前**看得到**的某一 kind 的条目
     * ——在用 + 提议中待定。去重必须同时考虑两者，否则确认一条提议会留下重复。
     */
    public List<MemoryItem> listLive(MemoryScope scope, String kind, int limit) {
        return itemMapper.listLive(scope.tenantId(), scope.subjectId(),
                List.of(MemoryKinds.STATUS_ACTIVE, MemoryKinds.STATUS_PENDING),
                kind, OffsetDateTime.now(), limit);
    }

    /**
     * 按规范化 key 找活键。
     *
     * <p>{@code pending} 在这里算"活着"：一条等待确认的记忆是用户已经看得到的，
     * 忽略它会让同一个推断每重推一次就在他的待办列表里多堆一份。</p>
     */
    public MemoryItem findActiveByKey(MemoryScope scope, String normalizedKey) {
        if (normalizedKey == null || normalizedKey.isEmpty()) {
            return null;
        }
        return itemMapper.findLiveByKey(scope.tenantId(), scope.subjectId(),
                List.of(MemoryKinds.STATUS_ACTIVE, MemoryKinds.STATUS_PENDING), normalizedKey);
    }

    /** 在用条目计数。 */
    public long countActive(MemoryScope scope) {
        return itemMapper.countByStatus(scope.tenantId(), scope.subjectId(), MemoryKinds.STATUS_ACTIVE);
    }

    /**
     * 找出向量积压。
     *
     * <p>在配置 embedding 模型之前写的每一条、模型不可达时写的每一条都没有向量，
     * 而没有向量的记忆对语义召回是**不可见**的。没有这个补扫，
     * 这个功能就只对"打开它之后创建的"记忆有效。</p>
     */
    public List<MemoryItem> itemsMissingEmbeddings(MemoryScope scope, Long modelId, int limit) {
        int effectiveLimit = limit <= 0 ? 20 : limit;
        return itemMapper.itemsMissingEmbeddings(scope.tenantId(), scope.subjectId(),
                MemoryKinds.STATUS_ACTIVE, MemoryKinds.STATUS_PENDING, modelId, effectiveLimit);
    }

    // ── 生命周期：SaveItem / ConfirmPendingItem ────────────────────────────

    /**
     * 保存一条记忆，把"替换"与"确认 / 人工编辑"串行化。一条提议可以替换另一条提议，
     * 但**不能**让一条已生效的事实退休。
     *
     * <p>三处必须保留的细节：</p>
     * <ol>
     *   <li><b>重放分支</b>：目标已经不在 active/pending 时，若它的
     *       {@code superseded_by} 指向的那条与本次要写的 status+content 完全一致，
     *       说明"上次已经成功应用、只是 checkpoint 失败后被重放"——直接把那一条
     *       复制回 {@code item} 并返回，不要再写一遍。</li>
     *   <li><b>内容完全相同就复用</b>：{@code live} 里有一条 content 与 status 都一样的
     *       ——把已存的整行复制回 {@code item} 返回。</li>
     *   <li><b>pending 的 replaces_id 推导</b>：目标 active → 就是它；
     *       目标 pending → 继承目标的 replaces_id；仍为空 → 取 live 里第一条 active。</li>
     * </ol>
     *
     * <p>{@code item} 是**被就地改写**的，
     * 调用方拿到的才是最终落库的那一行。</p>
     */
    public void saveItem(MemoryScope scope, MemoryItem item, Long replacesId) {
        withLock(scope, subject -> {
            long tenantId = scope.tenantId();
            String subjectId = scope.subjectId();

            MemoryItem target = new MemoryItem();
            if (replacesId != null) {
                MemoryItem found = itemMapper.selectScoped(tenantId, subjectId, replacesId);
                if (found == null) {
                    throw new MemoryConflictException();
                }
                target = found;
                boolean stillReplaceable = MemoryKinds.STATUS_ACTIVE.equals(target.getStatus())
                        || MemoryKinds.STATUS_PENDING.equals(target.getStatus());
                if (!stillReplaceable && target.getSupersededBy() != null) {
                    // 一次已经成功应用的决策，可能在 checkpoint 失败后被重放。
                    // 返还它的替换者，而不是写第二遍。
                    MemoryItem replacement =
                            itemMapper.selectScoped(tenantId, subjectId, target.getSupersededBy());
                    if (replacement != null
                            && replacement.getStatus().equals(item.getStatus())
                            && replacement.getContent().equals(item.getContent())) {
                        MemoryIndexStore.copyInto(item, replacement);
                        return null;
                    }
                }
                if (!stillReplaceable) {
                    throw new MemoryConflictException();
                }
            }

            List<MemoryItem> live = itemMapper.listByNormalizedKey(tenantId, subjectId,
                    item.getNormalizedKey(),
                    List.of(MemoryKinds.STATUS_ACTIVE, MemoryKinds.STATUS_PENDING));
            for (MemoryItem old : live) {
                if (old.getContent().equals(item.getContent())
                        && old.getStatus().equals(item.getStatus())) {
                    MemoryIndexStore.copyInto(item, old);
                    return null;
                }
            }

            if (MemoryKinds.STATUS_PENDING.equals(item.getStatus())) {
                if (MemoryKinds.STATUS_ACTIVE.equals(target.getStatus())) {
                    item.setReplacesId(target.getId());
                }
                if (MemoryKinds.STATUS_PENDING.equals(target.getStatus())) {
                    item.setReplacesId(target.getReplacesId());
                }
                if (item.getReplacesId() == null) {
                    for (MemoryItem old : live) {
                        if (MemoryKinds.STATUS_ACTIVE.equals(old.getStatus())) {
                            item.setReplacesId(old.getId());
                            break;
                        }
                    }
                }
            }

            item.setTenantId(scope.tenantId());
            item.setSubjectId(scope.subjectId());
            MemoryIndexStore.applyInsertDefaults(item);
            MemoryIndexStore.stampForCreate(item);
            itemMapper.insert(item);

            List<MemoryItem> supersedeCandidates = new ArrayList<>(live);
            if (target.getId() != null) {
                supersedeCandidates.add(target);
            }
            List<Long> ids = new ArrayList<>(supersedeCandidates.size() + 1);
            if (target.getReplacesId() != null
                    && MemoryKinds.STATUS_ACTIVE.equals(item.getStatus())) {
                ids.add(target.getReplacesId());
            }
            for (MemoryItem old : supersedeCandidates) {
                if (MemoryKinds.STATUS_PENDING.equals(item.getStatus())
                        && MemoryKinds.STATUS_ACTIVE.equals(old.getStatus())) {
                    continue;
                }
                ids.add(old.getId());
            }
            if (ids.isEmpty()) {
                return null;
            }
            itemMapper.supersedeByIds(tenantId, subjectId, item.getId(), ids,
                    List.of(MemoryKinds.STATUS_ACTIVE, MemoryKinds.STATUS_PENDING),
                    MemoryKinds.STATUS_SUPERSEDED, OffsetDateTime.now());
            return null;
        });
    }

    /**
     * 确认一条提议：
     * 原子地把一条提议置为生效、并让它要替换的目标退休。
     *
     * <p>四条分支都要保留：已经是 active → **直接成功返回**（幂等）；
     * 不是 pending、或已经过期 → 冲突；{@code replaces_id} 指向的目标不存在 → 冲突；
     * 目标已经不是 active → 冲突。</p>
     */
    public void confirmPendingItem(MemoryScope scope, Long id) {
        withLock(scope, subject -> {
            long tenantId = scope.tenantId();
            String subjectId = scope.subjectId();

            MemoryItem item = itemMapper.selectScoped(tenantId, subjectId, id);
            if (item == null) {
                throw new MemorySubjectMissingException();
            }
            if (MemoryKinds.STATUS_ACTIVE.equals(item.getStatus())) {
                return null;
            }
            OffsetDateTime now = OffsetDateTime.now();
            boolean expired = item.getExpiresAt() != null && !item.getExpiresAt().isAfter(now);
            if (!MemoryKinds.STATUS_PENDING.equals(item.getStatus()) || expired) {
                throw new MemoryConflictException();
            }
            if (item.getReplacesId() != null) {
                MemoryItem target = itemMapper.selectScoped(tenantId, subjectId, item.getReplacesId());
                if (target == null || !MemoryKinds.STATUS_ACTIVE.equals(target.getStatus())) {
                    throw new MemoryConflictException();
                }
            }

            itemMapper.supersedeForConfirm(tenantId, subjectId, id, item.getNormalizedKey(),
                    item.getReplacesId(),
                    List.of(MemoryKinds.STATUS_ACTIVE, MemoryKinds.STATUS_PENDING),
                    MemoryKinds.STATUS_SUPERSEDED, now);
            itemMapper.activateItem(tenantId, subjectId, id, MemoryKinds.STATUS_ACTIVE, now);
            return null;
        });
    }

    // ── 墓碑 ───────────────────────────────────────────────────────────────

    /**
     * 记一条"刻意忘掉"，然后做一次修剪。
     *
     * <p>{@code fingerprint} 为空时直接返回——空指纹是全表冲突，不能插。</p>
     */
    public void addTombstone(MemoryScope scope, String topic, String fingerprint, Long sourceMessageId) {
        if (fingerprint == null || fingerprint.isEmpty()) {
            return;
        }
        MemoryTombstone tombstone = new MemoryTombstone();
        tombstone.setId(IdWorker.getId());
        tombstone.setTenantId(scope.tenantId());
        tombstone.setSubjectId(scope.subjectId());
        tombstone.setTopic(topic == null ? "" : topic);
        tombstone.setFingerprint(fingerprint);
        tombstone.setSourceMessageId(sourceMessageId);
        tombstone.setCreatedAt(OffsetDateTime.now());

        if (postgres) {
            tombstoneMapper.insertIfAbsentPostgres(tombstone);
        } else {
            tombstoneMapper.insertIfAbsentOther(tombstone);
        }
        trimTombstones(scope);
    }

    /**
     * 修剪墓碑，让这张表保持有界。很久以前的一次拒绝，
     * 没有这张表无上限长大重要。
     *
     * <p>⚠️ 那个 {@code keep.size() < MAX_TOMBSTONES} 就返回的判断不能省——它保证"还没到上限时不删"，
     * 而且顺带避开了 {@code id NOT IN ()} 这种非法 SQL。</p>
     */
    private void trimTombstones(MemoryScope scope) {
        List<Long> keep = tombstoneMapper.selectNewestIds(scope.tenantId(), scope.subjectId(),
                MemoryKinds.MAX_TOMBSTONES);
        if (keep.size() < MemoryKinds.MAX_TOMBSTONES) {
            return;
        }
        tombstoneMapper.deleteExcept(scope.tenantId(), scope.subjectId(), keep);
    }

    /** 最近的拒绝，{@code created_at DESC}。 */
    public List<MemoryTombstone> listTombstones(MemoryScope scope, int limit) {
        return tombstoneMapper.listTombstones(scope.tenantId(), scope.subjectId(), limit);
    }

    /** 这个指纹是否已经被忘过。 */
    public boolean hasTombstone(MemoryScope scope, String fingerprint) {
        if (fingerprint == null || fingerprint.isEmpty()) {
            return false;
        }
        return tombstoneMapper.countByFingerprint(scope.tenantId(), scope.subjectId(), fingerprint) > 0;
    }

    /**
     * 按来源消息查墓碑。
     *
     * <p>{@code within} 非正时不加时间窗。
     * 窗口是有意义的：这条规则拦的是一个 debounce 之后的重推，不是永久封禁一条消息。</p>
     */
    public boolean hasTombstoneForMessage(MemoryScope scope, Long sourceMessageId, Duration within) {
        if (sourceMessageId == null) {
            return false;
        }
        OffsetDateTime cutoff = null;
        if (within != null && !within.isZero() && !within.isNegative()) {
            cutoff = OffsetDateTime.now().minus(within);
        }
        return tombstoneMapper.countBySourceMessage(scope.tenantId(), scope.subjectId(),
                sourceMessageId, cutoff) > 0;
    }
}
