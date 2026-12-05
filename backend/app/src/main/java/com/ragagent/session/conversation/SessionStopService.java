package com.ragagent.session.conversation;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.stream.ResponseType;
import com.ragagent.framework.stream.StreamEvent;
import com.ragagent.framework.stream.StreamManager;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.session.api.SessionCode;
import com.ragagent.session.domain.conversation.Session;
import com.ragagent.session.domain.message.Message;
import com.ragagent.session.dto.StopSessionRequest;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * 会话停止用例：校验（消息可见性 + 会话 owner 范围 + 租户匹配）后向流管理器写 stop 事件。
 *
 * <p>HTTP 端点（{@code SessionController}）与 embed 委托面
 * （{@code session.api.EmbedSessionAdapter}）共用本类——两个面语义恒一致；
 * embed 面 → 用例层 → 存储单向依赖，不允许 api → controller 反向回调。</p>
 *
 * <p>错误统一以 {@link BizException} + 业务码抛出（400/401/403/404/500），
 * 由边界按请求语言渲染；文案按 {@code SessionCode} 取，不在本类拼接。
 * 停止事件经 StreamManager 落存储（跨语言键空间），事件 type 是
 * {@code types.ResponseType(event.EventStop)} 的字符串强转 "stop"。</p>
 */
@Service
public class SessionStopService {

    private final MessageService messageService;
    private final SessionService sessionService;
    private final StreamManager streamManager;

    public SessionStopService(MessageService messageService, SessionService sessionService,
            StreamManager streamManager) {
        this.messageService = messageService;
        this.sessionService = sessionService;
        this.streamManager = streamManager;
    }

    /** 停止一轮运行中的会话消息；已结束的消息是幂等的成功（不回 message 文案，）。 */
    public void stopSession(String sessionId, StopSessionRequest request) {
        String sid = LogSanitizer.sanitize(sessionId);
        if (sid == null || sid.isEmpty()) {
            throw BizException.of(SessionCode.SESSION_ID_REQUIRED, 400);
        }
        if (request == null || isBlankStr(request.messageId())) {
            throw BizException.of(SessionCode.MESSAGE_ID_REQUIRED, 400);
        }
        String assistantMessageId = LogSanitizer.sanitize(request.messageId());

        Long tenantId = TenantContext.currentTenantId();
        if (tenantId == null) {
            throw BizException.of(SessionCode.UNAUTHORIZED, 401);
        }

        // 消息可见性走 GetMessage（读路径），会话走严格 owner 范围（写路径）
        long sidPk = IdCodec.required(sid, "session_id");
        Message message;
        try {
            message = messageService.getMessage(sid, assistantMessageId);
        } catch (RuntimeException e) {
            throw BizException.of(SessionCode.MESSAGE_NOT_FOUND_UPPER, 404);
        }
        if (message.getSessionId() == null || message.getSessionId() != sidPk) {
            throw BizException.of(SessionCode.MESSAGE_NOT_IN_SESSION, 403);
        }
        Session session;
        try {
            session = sessionService.getOwnedSession(sid);
        } catch (RuntimeException e) {
            throw BizException.of(SessionCode.SESSION_NOT_FOUND_UPPER, 404);
        }
        if (session.getTenantId() == null || session.getTenantId().longValue() != tenantId) {
            // ⚠️ Long 比较必须拆箱/equals（租户 id 超出 Integer 缓存区间时
            // 引用比较恒不等 → 会误判 "Access denied"）
            throw BizException.of(SessionCode.ACCESS_DENIED, 403);
        }
        if (message.isCompleted()) {
            // 已经结束的消息是幂等的成功（不回 message 文案，）
            return;
        }

        StreamEvent stopEvent = new StreamEvent(
                "stop-" + System.nanoTime(), ResponseType.STOP,
                "", true);
        stopEvent.setTimestamp(OffsetDateTime.now());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("session_id", sid);
        data.put("message_id", assistantMessageId);
        data.put("reason", "user_requested");
        stopEvent.setData(data);
        try {
            streamManager.appendEvent(sid, assistantMessageId, stopEvent);
        } catch (RuntimeException e) {
            throw BizException.of(SessionCode.STOP_EVENT_WRITE_FAILED, 500);
        }
    }

    private static boolean isBlankStr(String v) {
        return v == null || v.trim().isEmpty();
    }
}
