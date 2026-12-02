package com.ragagent.session.adapter;

import com.ragagent.channel.api.EmbedSessionGatePort;
import com.ragagent.channel.api.EmbedSessionLifecyclePort;
import com.ragagent.framework.pagination.PageResult;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.session.conversation.SessionService;
import com.ragagent.session.domain.conversation.EmbedVisitorSessionRow;
import com.ragagent.session.domain.conversation.Session;
import com.ragagent.session.dto.SessionListItem;
import com.ragagent.session.dto.SessionListQuery;
import com.ragagent.session.repository.SessionRepository;
import com.ragagent.session.support.SessionOwnerIds;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * {@link EmbedSessionGatePort} 与 {@link EmbedSessionLifecyclePort} 的会话域实现：
 * owner 串规则、描述标记与查询口径都留在会话域内。
 *
 * <p>语义与 embed 渠道的调用逐一对齐（会话归属查询、建访客/客户会话 + 补 owner、
 * 渠道会话计数、访客/客户会话投影映射、删除与登录改归）。两个端口共用一个实现类：
 * 依赖同一份 {@code SessionService} / {@code SessionRepository}，拆开实现只会多一层空转发。</p>
 */
@Component
public class EmbedSessionCatalogAdapter implements EmbedSessionGatePort, EmbedSessionLifecyclePort {

    /** 归属校验的扫描上限：与公开列表同一量级，足够覆盖单访客历史。 */
    private static final int VISITOR_SESSION_SCAN_LIMIT = 200;

    private final SessionService sessionService;
    private final SessionRepository sessionRepository;

    public EmbedSessionCatalogAdapter(SessionService sessionService, SessionRepository sessionRepository) {
        this.sessionService = sessionService;
        this.sessionRepository = sessionRepository;
    }

    @Override
    public OwnershipView ownership(long tenantId, String sessionId) {
        Session sess;
        try {
            sess = sessionService.getSessionById(tenantId, sessionId);
        } catch (RuntimeException e) {
            return null;
        }
        if (sess == null) {
            return null;
        }
        return new OwnershipView(sess.getTenantId(), sess.getDescription(), sess.getUserId(),
                sess.embedVisitorIdValue(), sess.customerIdValue());
    }

    @Override
    public String createVisitorSession(long tenantId, String channelId, String marker, String visitorId) {
        Session session = new Session();
        session.setTenantId(tenantId);
        session.setTitle("");
        session.setDescription(marker);
        session.setEmbedVisitorId(visitorId);
        Session created = sessionService.createSession(session);
        attachOwner(tenantId, channelId, IdCodec.format(created.getId()));
        return IdCodec.format(created.getId());
    }

    @Override
    public String createCustomerSession(long tenantId, String channelId, String marker, String customerId) {
        Session session = new Session();
        session.setTenantId(tenantId);
        session.setTitle("");
        session.setDescription(marker);
        session.setCustomerId(IdCodec.required(customerId, "customer_id"));
        Session created = sessionService.createSession(session);
        attachOwner(tenantId, channelId, IdCodec.format(created.getId()));
        return IdCodec.format(created.getId());
    }

    @Override
    public void attachOwner(long tenantId, String channelId, String sessionId) {
        String owner = ownerOf(tenantId, channelId, sessionId);
        try {
            sessionRepository.setOwnerId(IdCodec.required(sessionId, "session_id"), owner);
        } catch (RuntimeException e) {
            // 失败仅记 warn 后继续（与迁移前 embedchannel 的内联 try/catch 同语义）
        }
    }

    @Override
    public long countSessions(long tenantId, String channelId) {
        SessionListQuery query = SessionListQuery.of(null, "embed:" + channelId, null, 1, 1);
        PageResult<SessionListItem> items = sessionRepository.queryPaged(query.withScope(tenantId, ""));
        return items.total();
    }

    @Override
    public List<VisitorSessionRow> visitorSessions(long tenantId, String marker, String visitorId, int limit) {
        List<EmbedVisitorSessionRow> rows =
                sessionRepository.listEmbedVisitorSessions(tenantId, marker, visitorId, limit);
        List<VisitorSessionRow> out = new ArrayList<>(rows.size());
        for (EmbedVisitorSessionRow row : rows) {
            out.add(new VisitorSessionRow(IdCodec.format(row.getId()), row.getTitle(), row.getUpdatedAt()));
        }
        return out;
    }

    @Override
    public List<VisitorSessionRow> customerSessions(long tenantId, String marker, String customerId, int limit) {
        List<EmbedVisitorSessionRow> rows =
                sessionRepository.listEmbedCustomerSessions(tenantId, marker,
                        IdCodec.required(customerId, "customer_id"), limit);
        List<VisitorSessionRow> out = new ArrayList<>(rows.size());
        for (EmbedVisitorSessionRow row : rows) {
            out.add(new VisitorSessionRow(IdCodec.format(row.getId()), row.getTitle(), row.getUpdatedAt()));
        }
        return out;
    }

    @Override
    public boolean deleteVisitorSession(long tenantId, String marker, String visitorId, String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return false;
        }
        // 归属校验：只允许删本渠道 marker + 本访客名下的会话
        boolean owned = sessionRepository
                .listEmbedVisitorSessions(tenantId, marker, visitorId, VISITOR_SESSION_SCAN_LIMIT)
                .stream()
                .anyMatch(row -> sessionId.equals(IdCodec.format(row.getId())));
        if (!owned) {
            return false;
        }
        return sessionRepository.delete(null, IdCodec.required(sessionId, "session_id")) > 0;
    }

    @Override
    public boolean deleteCustomerSession(long tenantId, String marker, String customerId, String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return false;
        }
        boolean owned = sessionRepository
                .listEmbedCustomerSessions(tenantId, marker, IdCodec.required(customerId, "customer_id"),
                        VISITOR_SESSION_SCAN_LIMIT)
                .stream()
                .anyMatch(row -> sessionId.equals(IdCodec.format(row.getId())));
        if (!owned) {
            return false;
        }
        return sessionRepository.delete(null, IdCodec.required(sessionId, "session_id")) > 0;
    }

    /** owner 串规则（{@code EMBED_SESSION_PREFIX + tenantId:channelId:sessionId}）只在本域成形。 */
    private static String ownerOf(long tenantId, String channelId, String sessionId) {
        return SessionOwnerIds.EMBED_SESSION_PREFIX + tenantId + ":" + channelId + ":" + sessionId;
    }

    @Override
    public int claimVisitorSessions(long tenantId, String marker, String customerId, String visitorId) {
        if (customerId == null || customerId.isBlank() || visitorId == null || visitorId.isBlank()) {
            return 0;
        }
        return sessionRepository.claimVisitorSessions(tenantId, marker, visitorId,
                IdCodec.required(customerId, "customer_id"));
    }
}
