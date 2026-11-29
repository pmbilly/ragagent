package com.ragagent.session.controller;

import com.ragagent.agentengine.api.MentionedItem;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.security.LogSanitizer;
import com.ragagent.framework.web.ApiResult;
import com.ragagent.llm.api.ResponseType;
import com.ragagent.modelruntime.stream.LiveRun;
import com.ragagent.modelruntime.stream.StreamEvent;
import com.ragagent.modelruntime.stream.StreamManager;
import com.ragagent.session.api.SessionCode;
import com.ragagent.session.controller.vo.SteerDeleteRespVo;
import com.ragagent.session.controller.vo.SteerListRespVo;
import com.ragagent.session.controller.vo.SteerPostRespVo;
import com.ragagent.session.controller.vo.SteerQueueItemVo;
import com.ragagent.session.conversation.MessageService;
import com.ragagent.session.conversation.SessionService;
import com.ragagent.session.dto.SteerMessageRequest;
import com.ragagent.session.support.SessionNotFoundException;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 运行中轮次的中途消息（steer）HTTP 层。
 *
 * steer 事件落在 StreamManager 的独立子列表上，永不出现在用户可见的 SSE 流里；
 * 本层只覆盖 HTTP 面（排队/列表/删除/提升）——引擎侧轮询与 follow-up
 * 交接在 SteerRunCoordinator / SteerSinkBridge。
 *
 * 关键契约：delivery 缺省 after（注入是显式 opt-in）；队列深度按未消费条数计
 * （max 10）；query 上限 10000 码点；live run 指向的消息已完成时清理并视为无 run；
 * consumed 标记在事件 data 上（跨副本一致）；503=活 turn 查询失败（可重试），
 * 409=活轮已切换/steerId 被占用。
 */
@RestController
@ApiResult
@Tag(name = "Session")
public class SteerController {

    private static final Logger log = LoggerFactory.getLogger(SteerController.class);

    static final String DELIVERY_INJECT = "inject";
    static final String DELIVERY_AFTER = "after";
    static final String DATA_CONSUMED = "consumed";
    static final int MAX_STEER_QUEUE_DEPTH = 10;
    static final int MAX_STEER_QUERY_LENGTH = 10000;

    private final SessionService sessionService;
    private final MessageService messageService;
    private final StreamManager streamManager;

    public SteerController(SessionService sessionService, MessageService messageService,
                           StreamManager streamManager) {
        this.sessionService = sessionService;
        this.messageService = messageService;
        this.streamManager = streamManager;
    }

    @PostMapping("/api/admin/v1/sessions/{sessionId}/steer")
    public ResponseEntity<SteerPostRespVo> steerMessage(
            @PathVariable("sessionId") String sessionId,
            @RequestBody(required = false) SteerMessageRequest req) {
        String sid = LogSanitizer.sanitize(sessionId);
        if (sid.isEmpty()) {
            throw BizException.of(SessionCode.SESSION_ID_INVALID, 400);
        }
        if (req == null) {
            throw BizException.of(FrameworkCode.JSON_EMPTY_BODY, 400);
        }
        // ⚠️ 顺序有语义：required 校验先于 trim——空串/缺失落绑定校验原文，
        // 只有纯空白才走到 handler 里的 "query must not be empty"
        if (req.query() == null || req.query().isEmpty()) {
            throw BizException.of(SessionCode.QA_FIELD_REQUIRED, 400, "query");
        }
        String query = req.query().trim();
        if (query.isEmpty()) {
            throw BizException.of(SessionCode.STEER_QUERY_REQUIRED, 400);
        }
        if (query.codePointCount(0, query.length()) > MAX_STEER_QUERY_LENGTH) {
            throw BizException.of(SessionCode.STEER_QUERY_TOO_LONG, 400);
        }
        String delivery = parseSteerDelivery(req.delivery());

        try {
            sessionService.getOwnedSession(sid);
        } catch (SessionNotFoundException e) {
            throw BizException.of(SessionCode.SESSION_NOT_FOUND_UPPER, 404);
        } catch (RuntimeException e) {
            throw toInternal(e);
        }

        String assistantId = resolveLiveAgentRunOr503(sid);
        String expected = req.expectedAssistantMessageId() == null
                ? "" : req.expectedAssistantMessageId();
        String steerIdIn = req.steerId() == null ? "" : req.steerId();
        if (!steerIdIn.isEmpty() && !expected.isEmpty()) {
            List<StreamEvent> previous =
                    steerEventsOr503(sid, expected, SessionCode.STEER_PREVIOUS_LOOKUP_FAILED);
            for (StreamEvent delivered : previous) {
                if (delivered.getId().equals(steerIdIn) && isConsumed(delivered)) {
                    if (!delivered.getContent().equals(query)) {
                        throw BizException.of(SessionCode.STEER_ID_CONFLICT, 409);
                    }
                    return ResponseEntity.ok(new SteerPostRespVo(
                            null, null, "already_injected", steerIdIn));
                }
            }
        }
        if (!expected.isEmpty() && assistantId != null && !assistantId.isEmpty()
                && !expected.equals(assistantId)) {
            throw BizException.of(SessionCode.STEER_TURN_CHANGED, 409);
        }
        if (assistantId == null || assistantId.isEmpty()) {
            return ResponseEntity.ok(new SteerPostRespVo(null, null, "new_run", null));
        }

        List<StreamEvent> existing = steerEventsOr500(sid, assistantId, SessionCode.STEER_QUEUE_CHECK_FAILED);

        String steerId = steerIdIn;
        if (steerId.isEmpty()) {
            steerId = UUID.randomUUID().toString();
        } else if (!isValidUuid(steerId)) {
            throw BizException.of(SessionCode.STEER_ID_INVALID, 400);
        }
        for (StreamEvent existingEvent : existing) {
            if (existingEvent.getId().equals(steerId)) {
                if (!existingEvent.getContent().equals(query)) {
                    throw BizException.of(SessionCode.STEER_ID_CONFLICT, 409);
                }
                return ResponseEntity.ok(new SteerPostRespVo(assistantId,
                        deliveryOf(existingEvent), "queued", steerId));
            }
        }
        int pending = selectBacklog(existing, null).size();
        if (pending >= MAX_STEER_QUEUE_DEPTH) {
throw BizException.of(SessionCode.STEER_QUEUE_FULL, 400);
        }

        StreamEvent evt = steerEvent(steerId, query, req.mentionedItems(), req.channel());
        evt.getData().put("delivery", delivery);
        try {
            streamManager.appendSteerEvents(sid, assistantId, List.of(evt));
        } catch (RuntimeException e) {
            log.error("steer append failed: session={}", sid, e);
            throw BizException.of(SessionCode.STEER_QUEUE_FAILED, 500);
        }

        RebindResult rebind = rebindIfLiveRunMoved(sid, assistantId, evt);
        if ("new_run".equals(rebind.status())) {
            return ResponseEntity.ok(new SteerPostRespVo(null, null, "new_run", null));
        }
        return ResponseEntity.ok(new SteerPostRespVo(
                rebind.queuedOn(), delivery, "queued", steerId));
    }

    @PostMapping("/api/admin/v1/sessions/{sessionId}/steer/{steerId}/inject")
    public ResponseEntity<SteerPostRespVo> promoteSteerMessage(
            @PathVariable("sessionId") String sessionId,
            @PathVariable("steerId") String steerId) {
        String sid = LogSanitizer.sanitize(sessionId);
        if (sid.isEmpty() || steerId == null || steerId.isEmpty()) {
            throw BizException.of(SessionCode.SESSION_ID_INVALID, 400);
        }
        try {
            sessionService.getOwnedSession(sid);
        } catch (SessionNotFoundException e) {
            throw BizException.of(SessionCode.SESSION_NOT_FOUND_UPPER, 404);
        } catch (RuntimeException e) {
            throw toInternal(e);
        }
        String assistantId = resolveLiveAgentRunOr503(sid);
        if (assistantId == null || assistantId.isEmpty()) {
            return ResponseEntity.ok(new SteerPostRespVo(null, null, "new_run", null));
        }
        List<StreamEvent> events = steerEventsOr500(sid, assistantId, SessionCode.STEER_UPDATE_FAILED);
        for (StreamEvent evt : events) {
            if (evt.getId().equals(steerId) && isConsumed(evt)) {
                return ResponseEntity.ok(new SteerPostRespVo(
                        null, null, "already_injected", steerId));
            }
        }
        boolean updated;
        try {
            updated = streamManager.updateSteerEventData(sid, assistantId, steerId,
                    Map.of("delivery", DELIVERY_INJECT));
        } catch (RuntimeException e) {
            log.error("steer update failed: session={} steer={}", sid, steerId, e);
            throw BizException.of(SessionCode.STEER_UPDATE_FAILED, 500);
        }
        if (!updated) {
            throw BizException.of(SessionCode.STEER_QUEUED_NOT_FOUND, 404);
        }
        return ResponseEntity.ok(new SteerPostRespVo(
                assistantId, DELIVERY_INJECT, "queued", steerId));
    }

    @GetMapping({"/api/admin/v1/sessions/{id}/steer", "/api/admin/v1/sessions/{sessionId}/steer"})
    public ResponseEntity<SteerListRespVo> listSteerMessages(
            @PathVariable(value = "id", required = false) String id,
            @PathVariable(value = "sessionId", required = false) String sessionIdFallback) {
        String sid = LogSanitizer.sanitize(id != null && !id.isEmpty() ? id : sessionIdFallback);
        if (sid.isEmpty()) {
            throw BizException.of(SessionCode.SESSION_ID_INVALID, 400);
        }
        try {
            sessionService.getOwnedSession(sid);
        } catch (SessionNotFoundException e) {
            throw BizException.of(SessionCode.SESSION_NOT_FOUND_UPPER, 404);
        } catch (RuntimeException e) {
            throw toInternal(e);
        }
        String assistantId = resolveLiveAgentRunOr503(sid);
        if (assistantId == null || assistantId.isEmpty()) {
            return ResponseEntity.ok(new SteerListRespVo(null, List.of()));
        }
        List<StreamEvent> events = steerEventsOr500(sid, assistantId, SessionCode.STEER_QUEUE_LOAD_FAILED);
        return ResponseEntity.ok(new SteerListRespVo(assistantId, pendingQueueItems(events, null)));
    }

    @DeleteMapping({"/api/admin/v1/sessions/{id}/steer/{steerId}",
            "/api/admin/v1/sessions/{sessionId}/steer/{steerId}"})
    public ResponseEntity<SteerDeleteRespVo> deleteSteerMessage(
            @PathVariable(value = "id", required = false) String id,
            @PathVariable(value = "sessionId", required = false) String sessionIdFallback,
            @PathVariable("steerId") String steerId) {
        String sid = LogSanitizer.sanitize(id != null && !id.isEmpty() ? id : sessionIdFallback);
        if (sid.isEmpty() || steerId == null || steerId.isEmpty()) {
            throw BizException.of(SessionCode.SESSION_ID_INVALID, 400);
        }
        try {
            sessionService.getOwnedSession(sid);
        } catch (SessionNotFoundException e) {
            throw BizException.of(SessionCode.SESSION_NOT_FOUND_UPPER, 404);
        } catch (RuntimeException e) {
            throw toInternal(e);
        }
        String assistantId = resolveLiveAgentRunOr503(sid);
        if (assistantId == null || assistantId.isEmpty()) {
            return ResponseEntity.ok(new SteerDeleteRespVo(null, "gone", null));
        }
        List<StreamEvent> events = steerEventsOr500(sid, assistantId, SessionCode.STEER_DELETE_FAILED);
        for (StreamEvent evt : events) {
            if (evt.getId().equals(steerId) && isConsumed(evt)) {
                return ResponseEntity.ok(new SteerDeleteRespVo(
                        false, "already_injected", steerId));
            }
        }
        boolean removed;
        try {
            removed = streamManager.deleteSteerEvent(sid, assistantId, steerId);
        } catch (RuntimeException e) {
            log.error("steer delete failed: session={} steer={}", sid, steerId, e);
            throw BizException.of(SessionCode.STEER_DELETE_FAILED, 500);
        }
        return ResponseEntity.ok(new SteerDeleteRespVo(removed, "deleted", steerId));
    }

    // ── 内部辅助 ──────────────────────────────

    /** 活跃 run 指向的消息已完成时清理并视为无 run。 */
    private String liveAgentRun(String sessionId) {
        LiveRun live = streamManager.getLiveRun(sessionId);
        String assistantId = live == null ? "" : live.assistantMessageId();
        if (assistantId == null || assistantId.isEmpty()) {
            return "";
        }
        var msg = messageService.getMessage(sessionId, assistantId);
        if (msg == null || msg.isCompleted()) {
            try {
                streamManager.clearLiveRun(sessionId, assistantId);
            } catch (RuntimeException e) {
                log.warn("stale live run cleanup failed for session {}", sessionId, e);
            }
            return "";
        }
        return assistantId;
    }

    /** 查询失败 → 503（可重试）。 */
    private String resolveLiveAgentRunOr503(String sessionId) {
        try {
            return liveAgentRun(sessionId);
        } catch (RuntimeException e) {
            log.error("live run lookup failed: session={}", sessionId, e);
            throw BizException.of(SessionCode.STEER_LIVE_RUN_LOOKUP_FAILED, 503);
        }
    }

    private List<StreamEvent> steerEventsOr503(String sessionId, String messageId, SessionCode code) {
        try {
            return streamManager.getSteerEvents(sessionId, messageId, 0).events();
        } catch (RuntimeException e) {
            log.error("steer read failed: session={}", sessionId, e);
            throw BizException.of(code, 503);
        }
    }

    private List<StreamEvent> steerEventsOr500(String sessionId, String messageId, SessionCode code) {
        try {
            return streamManager.getSteerEvents(sessionId, messageId, 0).events();
        } catch (RuntimeException e) {
            log.error("steer read failed: session={}", sessionId, e);
            throw BizException.of(code, 500);
        }
    }

    /** 追加后活 run 已切换 → 把事件搬到新 run 上。 */
    private RebindResult rebindIfLiveRunMoved(String sessionId, String appendedOn, StreamEvent evt) {
        String current;
        try {
            current = liveAgentRun(sessionId);
        } catch (RuntimeException e) {
            throw BizException.of(SessionCode.STEER_QUEUE_FAILED, 500);
        }
        if (current.equals(appendedOn)) {
            return new RebindResult(appendedOn, "queued");
        }
        if (current.isEmpty()) {
            // 留在已结束的 run 上——删掉会在客户端无法中断 SSE 时丢用户文本
            return new RebindResult("", "new_run");
        }
        streamManager.appendSteerEvents(sessionId, current, List.of(evt));
        streamManager.deleteSteerEvent(sessionId, appendedOn, evt.getId());
        return new RebindResult(current, "queued");
    }

    private record RebindResult(String queuedOn, String status) {
    }

    /** 构造 steer 事件：data 键与注入事件对齐。 */
    static StreamEvent steerEvent(String id, String query, List<MentionedItem> mentionedItems,
                                  String channel) {
        StreamEvent evt = new StreamEvent(id,
                ResponseType.STEER, query, true);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("steerId", id);
        data.put("channel", channel == null ? "" : channel);
        data.put("delivery", DELIVERY_INJECT);
        data.put("mentionedItems", mentionedItemsToRaw(mentionedItems));
        evt.setData(data);
        return evt;
    }

    /** 提及项 → 事件 data 的冻结载荷形态（8 键恒输出）。 */
    static List<MentionedItem.RawPayload> mentionedItemsToRaw(List<MentionedItem> items) {
        List<MentionedItem.RawPayload> out = new ArrayList<>();
        if (items != null) {
            for (MentionedItem item : items) {
                out.add(MentionedItem.RawPayload.of(item));
            }
        }
        return out;
    }

    /** 解析 delivery：缺省 after。 */
    static String parseSteerDelivery(String raw) {
        String s = raw == null ? "" : raw.trim().toLowerCase();
        if (s.isEmpty() || s.equals(DELIVERY_AFTER)) {
            return DELIVERY_AFTER;
        }
        if (s.equals(DELIVERY_INJECT)) {
            return DELIVERY_INJECT;
        }
throw BizException.of(SessionCode.STEER_DELIVERY_INVALID, 400, raw == null ? "" : raw);
    }

    /** 读事件的 delivery：非 inject 一律按 after。 */
    static String deliveryOf(StreamEvent evt) {
        Object d = evt.getData() == null ? null : evt.getData().get("delivery");
        return DELIVERY_AFTER.equals(d) ? DELIVERY_AFTER : DELIVERY_INJECT;
    }

    /** 事件是否已消费（data.consumed）。 */
    static boolean isConsumed(StreamEvent evt) {
        Object consumed = evt.getData() == null ? null : evt.getData().get(DATA_CONSUMED);
        return Boolean.TRUE.equals(consumed);
    }

    /** 选未消费的 backlog 事件（可排除已注入 id）。 */
    static List<StreamEvent> selectBacklog(List<StreamEvent> events, Set<String> injectedIds) {
        List<StreamEvent> out = new ArrayList<>();
        for (StreamEvent evt : events) {
            if (isConsumed(evt)) {
                continue;
            }
            if (injectedIds != null && injectedIds.contains(evt.getId())) {
                continue;
            }
            out.add(evt);
        }
        return out;
    }

    /** 队列项视图：事件 data 与响应体都是 camelCase 键（队列项视图字段＝线协议字段）。 */
    static List<SteerQueueItemVo> pendingQueueItems(List<StreamEvent> events,
            Set<String> injectedIds) {
        List<SteerQueueItemVo> out = new ArrayList<>();
        for (StreamEvent evt : selectBacklog(events, injectedIds)) {
            Object mentions = evt.getData() == null ? null : evt.getData().get("mentionedItems");
            out.add(new SteerQueueItemVo(evt.getId(), evt.getContent(), deliveryOf(evt),
                    mentions == null ? null : MentionedItem.fromRawList(mentions)));
        }
        return out;
    }

    /** steerId 必须是合法 UUID。 */
    static boolean isValidUuid(String value) {
        try {
            UUID.fromString(value);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static BizException toInternal(RuntimeException e) {
        if (e instanceof BizException biz) {
            return biz;
        }
        log.warn("unhandled exception mapped to internal error", e);
        return BizException.of(SessionCode.INTERNAL_ERROR, 500);
    }
}
