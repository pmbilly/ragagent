package com.ragagent.session.repository;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.ragagent.channel.api.MessageAttachment;
import com.ragagent.channel.api.MessageImage;
import com.ragagent.framework.jsonbind.ZeroTimeSerializer;
import com.ragagent.framework.persistence.DatabaseDialects;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.persistence.LikeEscapes;
import com.ragagent.framework.persistence.PageRequests;
import com.ragagent.memory.api.MemoryMessageCursor;
import com.ragagent.memory.api.SessionMessageView;
import com.ragagent.retrieval.api.MessageArtifact;
import com.ragagent.session.domain.conversation.Session;
import com.ragagent.session.domain.message.Message;
import com.ragagent.session.domain.message.MessageWithSession;
import com.ragagent.session.mapper.MessageMapper;
import com.ragagent.session.mapper.SessionMapper;
import com.ragagent.session.support.MessageNotFoundException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * 消息仓储。
 *
 * <h2>落库隐式行为清单</h2>
 * <ol>
 *   <li><b>插入前</b>：主键由 {@code ASSIGN_ID} 生成 + 六个 null 列表置空。
 *       → {@link #create} 里调 {@code normalizeListsForInsert()} 并覆盖 ID。</li>
 *   <li><b>⚠️ 实体式整行更新跳过零值</b>：只写非零字段——string "" / 数值 0 / bool false /
 *       指针 null / 集合 null 一律跳过。
 *       也就是说"把 content 改成空串"在这条路径上**不生效**。
 *       → {@link #update} 逐字段按同一规则判断后才 SET（见该方法注释）。</li>
 *   <li><b>软删除</b>：deleted_at 列。查询显式 {@code deleted_at IS NULL}，
 *       删除是 UPDATE。</li>
 *   <li><b>默认排序</b>：{@code created_at ASC/DESC} 各查询自带。</li>
 * </ol>
 *
 * <p><b>JOIN sessions 的三条检索查询</b>：{@code SearchMessagesByKeyword} 与
 * {@code GetMessagesByRequestIDs} 两步化（先查消息再补会话标题）；{@code
 * GetMessagesByKnowledgeIDs} 保一条 JOIN SQL（见 {@link #getMessagesByKnowledgeIds}）。
 * memory 游标分页在 {@link MessageMapper}。</p>
 */
@Component
public class MessageRepository {

    /** jsonb 列的类型处理器全限定名（3 参 set 的 mapping 串）。 */
    private static final String PG_JSON = "com.ragagent.framework.persistence.PgJsonTypeHandler";
    private static final String MENTIONED_ITEMS =
            "com.ragagent.session.domain.MentionedItemListTypeHandler";
    private static final String IMAGES = "com.ragagent.session.domain.message.MessageImageListTypeHandler";
    private static final String ATTACHMENTS =
            "com.ragagent.session.domain.message.MessageAttachmentListTypeHandler";
    private static final String ARTIFACTS =
            "com.ragagent.session.domain.message.MessageArtifactListTypeHandler";
    private static final String USED_MEMORIES =
            "com.ragagent.session.domain.UsedMemoryListTypeHandler";

    private final MessageMapper mapper;
    private final SessionMapper sessionMapper;
    /** 方言探测（与 SessionRepository 同款，构造期问一次）：关键词搜索的 ILIKE / LOWER 分支。 */
    private final boolean postgres;

    public MessageRepository(MessageMapper mapper, SessionMapper sessionMapper,
                             javax.sql.DataSource dataSource) {
        this.mapper = mapper;
        this.sessionMapper = sessionMapper;
        this.postgres = DatabaseDialects.isPostgres(dataSource);
    }

    // ── 写 ──────────────────────────────────────────────────────────────────

    /** 主键由 {@code ASSIGN_ID} 生成；租户归属由调用方从已加载 session 复制，缺失即失败。 */
    public Message create(Message message) {
        if (message.getTenantId() <= 0) {
            throw new IllegalStateException(
                    "message 缺少租户归属（tenant_id）：session=" + message.getSessionId());
        }
        message.normalizeListsForInsert();
        mapper.insert(message);
        return message;
    }

    /**
     * **只写非零字段**。
     *
     * <p>落库语义：零值不更新，所以这里逐字段判断：
     * string {@code != ""}、数值 {@code != 0}、bool {@code != false}、对象/集合 {@code != null}。
     * 这条规则直接决定了"清空某列"在这种调用下是做不到的——别"修好"。</p>
     *
     * <p>注意其中 {@code session_id} 也在非零字段之列，不过它已被 WHERE
     * 钉住，写了也是同值。{@code id} 是主键、{@code created_at}/{@code deleted_at} 都不进 SET；
     * {@code updated_at} 在这里显式补上。</p>
     */
    public void update(Message m) {
        UpdateWrapper<Message> w = updateWhere(m);
        boolean any = applyMutableColumns(w, m);
        if (m.isCompleted()) {
            // 完成位不进共用列清单（completeOnce 要自己无条件写它，重复 set 会拼出
            // "is_completed = ?, is_completed = ?" 的非法 SET）。
            w.set("is_completed", true);
            any = true;
        }
        if (!any) {
            // 全部字段为零时没有可更新的列（硬拼会生成非法 UPDATE 语句）；
            // 这里直接跳过，语义等价于"没有可更新的列"。
            return;
        }
        w.set("updated_at", OffsetDateTime.now());
        mapper.update(null, w);
    }

    /** 更新条件（id + session + 未删）。 */
    private static UpdateWrapper<Message> updateWhere(Message m) {
        // 用字符串列名的 UpdateWrapper 而不是 Lambda：jsonb 列必须靠 3 参 set 显式挂
        // typeHandler，而 lambda 形式的 set 拿不到列映射、会退化成 Java 序列化
        // （H2 报 "Data conversion error converting CAST(X'aced0005...)"）。
        return new UpdateWrapper<Message>()
                .eq("id", m.getId())
                .eq("session_id", m.getSessionId())
                .isNull("deleted_at");
    }

    /**
     * 可变列写入（零值跳过）；返回是否有列可写。{@link #update} 与 {@link #completeOnce}
     * 共用一份实现——**不含完成位**（两个调用方各自显式写它）。
     */
    private static boolean applyMutableColumns(UpdateWrapper<Message> w, Message m) {
        boolean any = false;

        if (nonEmpty(m.getRequestId())) {
            w.set("request_id", m.getRequestId());
            any = true;
        }
        if (nonEmpty(m.getContent())) {
            w.set("content", m.getContent());
            any = true;
        }
        if (nonEmpty(m.getRole())) {
            w.set("role", m.getRole());
            any = true;
        }
        any |= setJson(w, "knowledge_references", m.getKnowledgeReferences(), PG_JSON);
        any |= setJson(w, "agent_steps", m.getAgentSteps(), PG_JSON);
        any |= setJson(w, "mentioned_items", m.getMentionedItems(), MENTIONED_ITEMS);
        any |= setJson(w, "images", m.getImages(), IMAGES);
        any |= setJson(w, "attachments", m.getAttachments(), ATTACHMENTS);
        any |= setJson(w, "artifacts", m.getArtifacts(), ARTIFACTS);
        if (m.isFallback()) {
            w.set("is_fallback", true);
            any = true;
        }
        if (m.getAgentDurationMs() != 0) {
            w.set("agent_duration_ms", m.getAgentDurationMs());
            any = true;
        }
        any |= setJson(w, "usage", m.getUsage(), PG_JSON);
        if (nonEmpty(m.getRenderedContent())) {
            w.set("rendered_content", m.getRenderedContent());
            any = true;
        }
        if (nonEmpty(m.getChannel())) {
            w.set("channel", m.getChannel());
            any = true;
        }
        if (nonEmpty(m.getAgentId())) {
            w.set("agent_id", m.getAgentId());
            any = true;
        }
        if (m.getAgentTenantId() != 0) {
            w.set("agent_tenant_id", m.getAgentTenantId());
            any = true;
        }
        if (m.getModelId() != null) {
            w.set("model_id", m.getModelId());
            any = true;
        }
        any |= setJson(w, "execution_context", m.getExecutionContext(), PG_JSON);
        if (m.getKnowledgeId() != null) {
            w.set("knowledge_id", m.getKnowledgeId());
            any = true;
        }
        any |= setJson(w, "used_memories", m.getUsedMemories(), USED_MEMORIES);

        return any;
    }

    /**
     * 完成态 CAS（A2 全轮一次性提交门）：仅当该行**尚未完成**时把 {@code is_completed} 置 true。
     *
     * <p>完成收尾有多个并发调用方（STOP watcher / HTTP 消费 / runner finally），
     * 只有"0 行 → 1 行"的赢家才许启动下游（KB 索引 / 追问建议 / 记忆蒸馏）——
     * 否则同一轮会重复建 knowledge 并产生孤立产物。</p>
     *
     * <p>写入与 {@link #update} 同形：agent 轮的内存态（knowledge_references / agent_steps /
     * usage / 时长）只有这一次落库机会，少写一列就是丢数据。</p>
     *
     * @return true = 本次是提交赢家；false = 已被其它收尾路径提交过（或行不存在/已删除）
     */
    public boolean completeOnce(Message m) {
        UpdateWrapper<Message> w = updateWhere(m).eq("is_completed", false);
        applyMutableColumns(w, m);
        w.set("is_completed", true);
        w.set("updated_at", OffsetDateTime.now());
        return mapper.update(null, w) > 0;
    }

    /** 零值判定：string 的非零就是非空。 */
    private static boolean nonEmpty(String v) {
        return v != null && !v.isEmpty();
    }

    /** 只写非 null 的 jsonb 列；mapping 串让 MyBatis 用指定的类型处理器。 */
    private static boolean setJson(UpdateWrapper<Message> w, String column, Object value, String handler) {
        if (value == null) {
            return false;
        }
        w.set(column, value, "typeHandler=" + handler);
        return true;
    }

    /** 软删。 */
    public void delete(long sessionId, long messageId) {
        LambdaUpdateWrapper<Message> w = new LambdaUpdateWrapper<Message>()
                .eq(Message::getId, messageId)
                .eq(Message::getSessionId, sessionId)
                .isNull(Message::getDeletedAt)
                .set(Message::getDeletedAt, OffsetDateTime.now());
        mapper.update(null, w);
    }

    /** 整会话软删。 */
    public void deleteBySessionId(long sessionId) {
        LambdaUpdateWrapper<Message> w = new LambdaUpdateWrapper<Message>()
                .eq(Message::getSessionId, sessionId)
                .isNull(Message::getDeletedAt)
                .set(Message::getDeletedAt, OffsetDateTime.now());
        mapper.update(null, w);
    }

    /**
     * 只写 images 列。
     *
     * <p>单列 UPDATE 本就不受零值跳过规则影响；这里用显式 UPDATE 语句。</p>
     */
    public void updateImages(long sessionId, long messageId, List<MessageImage> images) {
        mapper.updateImages(sessionId, messageId, images);
    }

    public void updateRenderedContent(long sessionId, long messageId, String renderedContent) {
        mapper.updateRenderedContent(sessionId, messageId, renderedContent);
    }

    /** **没有 session_id 条件**（只按主键）。 */
    public void updateKnowledgeId(long messageId, long knowledgeId) {
        mapper.updateKnowledgeId(messageId, knowledgeId);
    }

    // ── 读 ──────────────────────────────────────────────────────────────────

    /** id + session_id 定位；零行抛 404。 */
    public Message getMessage(long sessionId, long messageId) {
        LambdaQueryWrapper<Message> w = new LambdaQueryWrapper<Message>()
                .eq(Message::getId, messageId)
                .eq(Message::getSessionId, sessionId)
                .isNull(Message::getDeletedAt);
        Message m = mapper.selectOne(w);
        if (m == null) {
            throw new MessageNotFoundException();
        }
        return m;
    }

    /** created_at ASC，page/size 翻页（LIMIT/OFFSET 由分页插件按方言生成）。 */
    public List<Message> getMessagesBySession(long sessionId, int page, int pageSize) {
        return mapper.selectList(PageRequests.range(page, pageSize), new LambdaQueryWrapper<Message>()
                .eq(Message::getSessionId, sessionId)
                .isNull(Message::getDeletedAt)
                .orderByAsc(Message::getCreatedAt));
    }

    /**
     * 倒序取 limit 条，**再正序重排**。
     *
     * <p>重排的比较器：先比 created_at；相等时 user 在前、其余在后。
     * 比较器对"同一时间戳、同一 role"的两条返回 {@code a > b}（自反不一致），
     * Java 用稳定排序，这种输入下会保留 SQL 顺序——只在"同微秒同角色"时可能不同序。</p>
     */
    public List<Message> getRecentMessagesBySession(long sessionId, int limit) {
        List<Message> messages = new ArrayList<>(mapper.selectList(PageRequests.cap(limit),
                new LambdaQueryWrapper<Message>()
                        .eq(Message::getSessionId, sessionId)
                        .isNull(Message::getDeletedAt)
                        .orderByDesc(Message::getCreatedAt)));
        messages.sort(createdAtThenUserFirst());
        return messages;
    }

    /** 同样的倒序取 + 正序重排（带 beforeTime 上界）。 */
    public List<Message> getMessagesBySessionBeforeTime(long sessionId, OffsetDateTime beforeTime, int limit) {
        List<Message> messages = new ArrayList<>(mapper.selectList(PageRequests.cap(limit),
                new LambdaQueryWrapper<Message>()
                        .eq(Message::getSessionId, sessionId)
                        .lt(Message::getCreatedAt, beforeTime)
                        .isNull(Message::getDeletedAt)
                        .orderByDesc(Message::getCreatedAt)));
        messages.sort(createdAtThenUserFirst());
        return messages;
    }

    /**
     * 取 afterTime 之后**最旧的**
     * limit 条，让持有水位线的调用方能一页页往前推而不跳过。
     *
     * <p>afterTime 为 null 时**不加时间条件**。</p>
     */
    public List<Message> listMessagesBySessionAfterTime(long sessionId, OffsetDateTime afterTime, int limit) {
        LambdaQueryWrapper<Message> w = new LambdaQueryWrapper<Message>()
                .eq(Message::getSessionId, sessionId)
                .isNull(Message::getDeletedAt);
        if (afterTime != null) {
            w.gt(Message::getCreatedAt, afterTime);
        }
        w.orderByAsc(Message::getCreatedAt);
        return mapper.selectList(PageRequests.cap(limit), w);
    }

    /**
     * <b>查不到返回 null 而不是抛错</b>——与同文件其它读方法不同。
     */
    public Message getMessageByRequestId(long sessionId, String requestId) {
        return mapper.selectOne(new LambdaQueryWrapper<Message>()
                .eq(Message::getSessionId, sessionId)
                .eq(Message::getRequestId, requestId)
                .isNull(Message::getDeletedAt)
                .last("LIMIT 1"));
    }

    public Message getFirstMessageOfUser(long sessionId) {
        return mapper.selectFirstBySessionAndRole(sessionId, Message.ROLE_USER);
    }

    /**
     * memory 模块分页读消息时用的**稳定游标**（{@code (created_at, id)} 双键）。
     *
     * <p>为什么是双键：{@code created_at} 会撞（同一毫秒落多条），单键游标会漏读或重读。
     * 所以判据是 {@code created_at > at} <b>或</b>（{@code created_at = at} 且 {@code id > id}）。</p>
     *
     * <p>OR 条件必须显式分组（{@code .and(...)}），否则与外层 AND 串接会有优先级问题；
     * 生成的 SQL 形如 {@code ... AND (created_at > ? OR (created_at = ? AND id > ?)) AND deleted_at IS NULL ...}。</p>
     */
    public List<Message> listMessagesBySessionAfterCursor(
            long sessionId, MemoryMessageCursor cursor, int limit) {
        LambdaQueryWrapper<Message> w = new LambdaQueryWrapper<Message>()
                .eq(Message::getSessionId, sessionId)
                .isNull(Message::getDeletedAt);
        boolean hasCursor = cursor != null
                && (!ZeroTimeSerializer.isZeroValue(cursor.getAt()) || !cursor.getId().isEmpty());
        if (hasCursor) {
            OffsetDateTime at = cursor.getAt();
            Long id = cursor.getId().isEmpty() ? null : IdCodec.optional(cursor.getId(), "message_id");
            w.and(outer -> outer
                    .gt(Message::getCreatedAt, at)
                    .or(inner -> inner.eq(Message::getCreatedAt, at).gt(Message::getId, id)));
        }
        w.orderByAsc(Message::getCreatedAt).orderByAsc(Message::getId);
        return mapper.selectList(PageRequests.cap(limit), w);
    }

    /** 只取非空 knowledge_id。 */
    public List<String> getKnowledgeIdsBySessionId(long sessionId) {
        return mapper.selectObjs(new LambdaQueryWrapper<Message>()
                        .select(Message::getKnowledgeId).eq(Message::getSessionId, sessionId)
                        .isNotNull(Message::getKnowledgeId).isNull(Message::getDeletedAt))
                .stream().map(id -> IdCodec.format((Long) id)).toList();
    }

    /**
     * 把一组会话 id 收窄到这个人拥有的那些。
     *
     * <p>向量检索路径是通过**共享知识库**找到消息的，那里没有"谁写的"的概念，
     * 所以返回之前必须在这里重新确立归属。</p>
     */
    public Map<String, Boolean> ownedSessionIds(long tenantId, String ownerId, List<String> sessionIds) {
        Map<String, Boolean> owned = new HashMap<>();
        if (sessionIds == null || sessionIds.isEmpty()) {
            return owned;
        }
        List<Long> ids = sessionIds.stream().map(raw -> IdCodec.optional(raw, "session_id"))
                .filter(Objects::nonNull).toList();
        if (ids.isEmpty()) {
            return owned;
        }
        LambdaQueryWrapper<Session> w = new LambdaQueryWrapper<Session>()
                        .select(Session::getId)
                        .eq(Session::getTenantId, tenantId)
                        .isNull(Session::getDeletedAt)
                        .in(Session::getId, ids);
        if (ownerId != null && !ownerId.isEmpty()) {
            w.and(q -> q.eq(Session::getUserId, ownerId)
                    .or().isNull(Session::getUserId)
                    .or().eq(Session::getUserId, ""));
        }
        // 走 sessions 表：借用 SessionMapper
        for (Object id : sessionMapper.selectObjs(w)) {
            owned.put(String.valueOf(id), true);
        }
        return owned;
    }

    // ── 投影 ────────────────────────────────────────────────────────────────

    /** 按创建序把各行的 artifacts 展平。 */
    public List<MessageArtifact> getSessionArtifacts(long sessionId) {
        List<MessageMapper.ArtifactRow> rows = mapper.selectArtifactRows(sessionId);
        List<MessageArtifact> result = new ArrayList<>();
        for (MessageMapper.ArtifactRow row : rows) {
            List<MessageArtifact> a = row.getArtifacts();
            if (a == null || a.isEmpty()) {
                continue;
            }
            result.addAll(a);
        }
        return result;
    }

    /** **不跳过空列表**。 */
    public List<MessageAttachment> getSessionAttachments(long sessionId) {
        List<MessageMapper.AttachmentRow> rows = mapper.selectAttachmentRows(sessionId);
        List<MessageAttachment> result = new ArrayList<>();
        for (MessageMapper.AttachmentRow row : rows) {
            if (row.getAttachments() != null) {
                result.addAll(row.getAttachments());
            }
        }
        return result;
    }

    /** 重排比较器：created_at 升序；相等时 user 在前，其余在后。 */
    private static Comparator<Message> createdAtThenUserFirst() {
        return (a, b) -> {
            int cmp = a.getCreatedAt().compareTo(b.getCreatedAt());
            if (cmp != 0) {
                return cmp;
            }
            return Message.ROLE_USER.equals(a.getRole()) ? -1 : 1;
        };
    }

    // ── 搜索 ─────────────────────────────────────────────────────────────

    /**
     * 租户 + owner 范围内
     * 按内容关键词搜索，created_at DESC 取 limit 条，带出会话标题。
     *
     * <p>两步化（先取范围内会话 id，再查消息）——
     * 等价性：INNER JOIN sessions ON id AND tenant_id AND deleted_at IS NULL (+owner 范围)
     * 与第一步的 id 集合完全相同；第二步的消息过滤与排序同一条 JOIN 语句。会话标题由第二步后
     * 一次批量查询补齐（等价于 SELECT 里那列 session_title）。</p>
     *
     * <p>owner 范围：{@code (user_id = ? OR user_id IS NULL OR user_id = '')}；
     * 大小写不敏感匹配在 PG 用 {@code ILIKE}、H2 用 {@code LOWER} 对
     * {@code LOWER}（方言开关与 SessionMapper 同款）；LIKE 转义复用
     * {@code LikeEscapes.escape}。</p>
     */
    public List<MessageWithSession> searchMessagesByKeyword(long tenantId, String ownerId,
            String keyword, List<String> sessionIds, int limit) {
        if (limit <= 0) {
            limit = 20;
        }
        com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<Session> sw =
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<Session>()
                        .select(Session::getId)
                        .eq(Session::getTenantId, tenantId)
                        .isNull(Session::getDeletedAt);
        if (ownerId != null && !ownerId.isEmpty()) {
            sw.and(q -> q.eq(Session::getUserId, ownerId)
                    .or().isNull(Session::getUserId)
                    .or().eq(Session::getUserId, ""));
        }
        List<Long> candidates = new ArrayList<>();
        for (Session s : sessionMapper.selectList(sw)) {
            candidates.add(s.getId());
        }
        if (candidates.isEmpty()) {
            return List.of();
        }

        LambdaQueryWrapper<Message> mw = new LambdaQueryWrapper<Message>()
                .in(Message::getSessionId, candidates)
                .isNull(Message::getDeletedAt)
                .orderByDesc(Message::getCreatedAt);
        if (sessionIds != null && !sessionIds.isEmpty()) {
            List<Long> filterIds = sessionIds.stream()
                    .map(raw -> IdCodec.optional(raw, "session_id"))
                    .filter(Objects::nonNull).toList();
            if (filterIds.isEmpty()) {
                return List.of();
            }
            mw.in(Message::getSessionId, filterIds);
        }
        mw.apply(postgres ? "content ILIKE {0}" : "LOWER(content) LIKE LOWER({0})",
                "%" + LikeEscapes.escape(keyword) + "%");
        return withSessionTitles(mapper.selectList(PageRequests.cap(limit), mw));
    }

    /**
     * 按 request_id 取
     * Q&amp;A 对的另一半（搜索管线的补对步骤用）。没有租户/owner 条件——
     * 只有 {@code request_id IN ?} + 软删过滤，标题来自补齐查询。
     */
    public List<MessageWithSession> getMessagesByRequestIds(List<String> requestIds) {
        if (requestIds == null || requestIds.isEmpty()) {
            return List.of();
        }
        List<Message> rows = mapper.selectList(new LambdaQueryWrapper<Message>()
                .in(Message::getRequestId, requestIds)
                .isNull(Message::getDeletedAt));
        return withSessionTitles(rows);
    }

    /**
     * 向量搜索把
     * 聊天历史 KB 的命中按 {@code knowledge_id} 映射回消息。
     *
     * <p>这条**不走两步化**：{@code INNER JOIN sessions ... AND sessions.deleted_at
     * IS NULL} 会把「会话已软删/不存在」的消息直接从结果里丢掉，两步化必须再补一次
     * 会话存在性过滤，净效果写起来反而更绕——保留一条 JOIN SQL（见
     * {@link MessageMapper#selectMessagesByKnowledgeIds}，jsonb 列靠方法级
     * {@code @Results} 显式挂类型处理器）。空入参直接返回空列表。</p>
     */
    public List<MessageWithSession> getMessagesByKnowledgeIds(List<String> knowledgeIds) {
        if (knowledgeIds == null || knowledgeIds.isEmpty()) {
            return List.of();
        }
        List<Long> ids = knowledgeIds.stream()
                .map(raw -> IdCodec.optional(raw, "knowledge_id"))
                .filter(Objects::nonNull).toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        List<MessageMapper.MessageWithSessionRow> rows =
                mapper.selectMessagesByKnowledgeIds(ids);
        List<MessageWithSession> out = new ArrayList<>(rows.size());
        for (MessageMapper.MessageWithSessionRow row : rows) {
            out.add(new MessageWithSession(row, row.getSessionTitle()));
        }
        return out;
    }

    /** 补 session_title（等价于检索 SQL 里 JOIN 会话表取出的那一列）。 */
    private List<MessageWithSession> withSessionTitles(List<Message> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        Set<Long> ids = rows.stream().map(Message::getSessionId).collect(Collectors.toSet());
        Map<Long, String> titles = new HashMap<>();
        for (Session s : sessionMapper.selectList(new LambdaQueryWrapper<Session>()
                .in(Session::getId, ids)
                .isNull(Session::getDeletedAt))) {
            titles.put(s.getId(), s.getTitle() == null ? "" : s.getTitle());
        }
        List<MessageWithSession> out = new ArrayList<>(rows.size());
        for (Message m : rows) {
            out.add(new MessageWithSession(m, titles.getOrDefault(m.getSessionId(), "")));
        }
        return out;
    }

    // ── 记忆蒸馏读面（memory 域直接注入本类；复用既有查询后映射为视图）──

    public List<SessionMessageView> listAfterCursor(String sessionId,
            java.time.OffsetDateTime afterCreatedAt, String afterId, int limit) {
        return listMessagesBySessionAfterCursor(IdCodec.required(sessionId, "session_id"),
                        new MemoryMessageCursor(afterCreatedAt, afterId), limit)
                .stream().map(MessageRepository::toSessionMessageView).toList();
    }

    public List<SessionMessageView> listBeforeTime(String sessionId,
            java.time.OffsetDateTime beforeTime, int limit) {
        return getMessagesBySessionBeforeTime(IdCodec.required(sessionId, "session_id"),
                        beforeTime, limit)
                .stream().map(MessageRepository::toSessionMessageView).toList();
    }

    private static SessionMessageView toSessionMessageView(Message message) {
        return new SessionMessageView(IdCodec.format(message.getId()), message.getRole(),
                message.getContent(), message.getCreatedAt());
    }
}
