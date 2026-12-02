package com.ragagent.channel.service.im;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.ragagent.channel.api.SessionQaPort;
import com.ragagent.channel.api.SessionView;
import com.ragagent.channel.domain.ChannelSessionEntity;
import com.ragagent.channel.repository.ChannelSessionRepository;
import com.ragagent.channel.runtime.ImFormat;
import com.ragagent.channel.runtime.ImTypes;
import com.ragagent.channel.runtime.IncomingMessage;
import com.ragagent.framework.persistence.IdCodec;
import java.time.OffsetDateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * IM 消息的会话解析：user / thread 两种模式的映射查找与首建（含并发撞唯一约束时的
 * 孤儿会话回收回落）。
 */
final class ImSessionResolver {

    private static final Logger log = LoggerFactory.getLogger(ImSessionResolver.class);

    private final ChannelSessionRepository channelSessions;
    private final SessionQaPort sessionQaPort;

    ImSessionResolver(ChannelSessionRepository channelSessions, SessionQaPort sessionQaPort) {
        this.channelSessions = channelSessions;
        this.sessionQaPort = sessionQaPort;
    }

    // ── 会话解析 ─────────────────────────────────────────────────────────

    ChannelSessionEntity resolveSession(IncomingMessage msg, long tenantId, String agentId,
            String imChannelId, String sessionMode) {
        if (ImTypes.SESSION_MODE_THREAD.equals(sessionMode)) {
            return resolveThreadSession(msg, tenantId, agentId, imChannelId);
        }
        return resolveUserSession(msg, tenantId, agentId, imChannelId);
    }


    ChannelSessionEntity resolveUserSession(IncomingMessage msg, long tenantId,
            String agentId, String imChannelId) {
        ChannelSessionEntity cs = channelSessions.findUserSession(msg.platform, msg.userId,
                msg.chatId, tenantId, agentId);
        if (cs != null) {
            return cs;
        }
        // 有文本就以 "" 起头（首条消息后按内容起标题）；否则用 IM 身份标题。
        SessionView created = createImSession(tenantId,
                ImFormat.imInitialSessionTitle(msg, ImFormat::buildUserSessionTitle),
                "Auto-created from " + msg.platform + " IM integration");
        ChannelSessionEntity fresh = newMapping(msg, tenantId, agentId, imChannelId,
                IdCodec.required(created.getId(), "sessionId"));
        fresh.setChatId(msg.chatId);
        return insertMapping(fresh, created);
    }


    ChannelSessionEntity resolveThreadSession(IncomingMessage msg, long tenantId,
            String agentId, String imChannelId) {
        String threadId = msg.threadId;
        if (threadId == null || threadId.isEmpty()) {
            // 纵深防御：前端挡住不支持平台的 thread 模式；真空 thread 回落 user 模式，
            // 避免所有空 thread 消息共享一个会话。
            log.warn("[IM] Thread mode but ThreadID is empty (platform={} chat={}), falling back to user session",
                    msg.platform, msg.chatId);
            return resolveUserSession(msg, tenantId, agentId, imChannelId);
        }
        ChannelSessionEntity cs = channelSessions.findThreadSession(msg.platform, msg.chatId,
                threadId, tenantId, agentId);
        if (cs != null) {
            return cs;
        }
        SessionView created = createImSession(tenantId,
                ImFormat.imInitialSessionTitle(msg, ImFormat::buildThreadSessionTitle),
                "Thread-based session from " + msg.platform + " IM");
        ChannelSessionEntity fresh = newMapping(msg, tenantId, agentId, imChannelId,
                IdCodec.required(created.getId(), "sessionId"));
        fresh.setChatId(msg.chatId);
        fresh.setThreadId(threadId);
        return insertMapping(fresh, created);
    }


    SessionView createImSession(long tenantId, String title, String description) {
        SessionView s = new SessionView();
        s.setTenantId(tenantId);
        s.setTitle(title);
        s.setDescription(description);
        return sessionQaPort.createSession(s);
    }


    static ChannelSessionEntity newMapping(IncomingMessage msg, long tenantId,
            String agentId, String imChannelId, Long sessionId) {
        ChannelSessionEntity e = new ChannelSessionEntity();
        e.setId(IdWorker.getId());
        e.setPlatform(msg.platform);
        // 缺省字段落空串而非 NULL（沿用既有落库语义）
        e.setUserId(msg.userId == null ? "" : msg.userId);
        e.setChatId(msg.chatId == null ? "" : msg.chatId);
        e.setThreadId(msg.threadId == null ? "" : msg.threadId);
        e.setSessionId(sessionId);
        e.setTenantId(tenantId);
        e.setAgentId(agentId == null ? "" : agentId);
        e.setImChannelId(optionalId(imChannelId));
        e.setStatus("active");
        e.setMetadata("{}");
        return e;
    }


    ChannelSessionEntity insertMapping(ChannelSessionEntity fresh, SessionView created) {
        try {
            channelSessions.insert(fresh, OffsetDateTime.now());
            log.info("[IM] Created new session mapping: session={}", created.getId());
            return fresh;
        } catch (RuntimeException e) {
            log.error("[IM] channel session insert failed", e);
            // 并发创建撞唯一约束：清掉孤儿会话，回落已存在映射。
            try {
                sessionQaPort.deleteSession(created.getId());
            } catch (Exception cleanup) {
                log.warn("[IM] Failed to clean up orphaned session {}", created.getId(), cleanup);
            }
            ChannelSessionEntity existing = channelSessions.findUserSession(fresh.getPlatform(),
                    fresh.getUserId(), fresh.getChatId(), fresh.getTenantId(), fresh.getAgentId());
            if (existing == null) {
                throw new IllegalStateException("create channel session: " + e.getMessage(), e);
            }
            return existing;
        }
    }

    /** 外部 id → bigint；空/非法回 null（缺省列落 SQL NULL）。 */
    private static Long optionalId(String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        try {
            return IdCodec.optional(id, "imChannelId");
        } catch (RuntimeException e) {
            return null;
        }
    }
}
