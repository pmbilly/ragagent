package com.ragagent.session.qa;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.stream.StreamEvent;
import com.ragagent.framework.stream.StreamManager;
import com.ragagent.session.conversation.MessageService;
import com.ragagent.session.domain.message.Message;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * steer 运行协调（引擎侧收尾：discardSteerBacklog / kickNextRunFromSteerBacklog /
 * claimNextSteerFollowUp）。HTTP 面在 SteerController，这里补 executeQA 收尾路径的半边。
 */
@Service
public class SteerRunCoordinator {

    private static final Logger log = LoggerFactory.getLogger(SteerRunCoordinator.class);

    private final StreamManager streamManager;
    private final MessageService messageService;

    public SteerRunCoordinator(StreamManager streamManager, MessageService messageService) {
        this.streamManager = streamManager;
        this.messageService = messageService;
    }

    /** follow-up 启动器（executeQA 传入 runFollowUp，避免 controller 循环依赖）。 */
    public interface FollowUpLauncher {
        void launch(QaRequestAssembler.QaRequestContext followUp);
    }

    /** 停止路径：把未消费的 steer backlog 全部标 consumed。 */
    public void discardSteerBacklog(String sessionId, String assistantMessageId, Set<String> injected) {
        List<StreamEvent> all;
        try {
            all = streamManager.getSteerEvents(sessionId, assistantMessageId, 0).events();
        } catch (RuntimeException e) {
            log.warn("steer backlog read failed for session {}", sessionId, e);
            return;
        }
        List<StreamEvent> backlog = QaRequestAssembler.selectSteerBacklog(all, injected);
        if (backlog.isEmpty()) {
            return;
        }
        markSteerEventsConsumed(sessionId, assistantMessageId, backlog);
        try {
            List<StreamEvent> lateAll = streamManager.getSteerEvents(sessionId, assistantMessageId, 0).events();
            List<StreamEvent> late = QaRequestAssembler.selectSteerBacklog(lateAll, injected);
            if (!late.isEmpty()) {
                markSteerEventsConsumed(sessionId, assistantMessageId, late);
                backlog.addAll(late);
            }
        } catch (RuntimeException e) {
            log.warn("steer discard sweep failed for session {}", sessionId, e);
        }
        log.info("Discarded {} queued steer message(s) after stop, session={}", backlog.size(), sessionId);
    }

    /**
     * drain 未注入的 steer
     * 消息，把第一条作为 query 启动 follow-up run（follow-up 在返回前已 ClaimLiveRun）。
     */
    public boolean kickNextRunFromSteerBacklog(QaRequestAssembler.QaRequestContext prevReqCtx,
            QaRequestAssembler.SseStreamContext prevStreamCtx, FollowUpLauncher launcher) {
        QaRequestAssembler.QaRequestContext followUp = claimNextSteerFollowUp(prevReqCtx, prevStreamCtx);
        if (followUp == null) {
            return false;
        }
        launcher.launch(followUp);
        return true;
    }

    /** 从 backlog 取下一条未注入的 steer 消息，组装成 follow-up 上下文。 */
    private QaRequestAssembler.QaRequestContext claimNextSteerFollowUp(QaRequestAssembler.QaRequestContext prevReqCtx,
            QaRequestAssembler.SseStreamContext prevStreamCtx) {
        String prevMessageId = IdCodec.format(prevStreamCtx.assistantMessage.getId());
        List<StreamEvent> all;
        try {
            all = streamManager.getSteerEvents(prevReqCtx.sessionId, prevMessageId, 0).events();
        } catch (RuntimeException e) {
            log.warn("steer backlog read failed for session {}", prevReqCtx.sessionId, e);
            return null;
        }
        Set<String> injected = prevStreamCtx.steerSink != null
                ? prevStreamCtx.steerSink.injectedIds() : new LinkedHashSet<>();
        List<StreamEvent> backlog = QaRequestAssembler.selectSteerBacklog(all, injected);
        if (backlog.isEmpty()) {
            try {
                List<StreamEvent> lateAll = streamManager
                        .getSteerEvents(prevReqCtx.sessionId, prevMessageId, 0).events();
                backlog = QaRequestAssembler.selectSteerBacklog(lateAll, injected);
            } catch (RuntimeException ignored) {
                // 迟到的错误直接放弃
            }
            if (backlog.isEmpty()) {
                return null;
            }
        }

        StreamEvent first = backlog.get(0);
        List<StreamEvent> rest = backlog.subList(1, backlog.size());

        log.info("Steer backlog detected after run completion, session={}, count={}, injected={}",
                prevReqCtx.sessionId, backlog.size(), injected.size());

        QaRequestAssembler.QaRequestContext followUp = shallowCopy(prevReqCtx);
        followUp.query = first.getContent();
        followUp.requestId = UUID.randomUUID().toString();
        followUp.channel = QaRequestAssembler.getString(first.getData(), "channel");
        if (followUp.channel.isEmpty()) {
            followUp.channel = "web";
        }
        followUp.assistantMessage = new Message();
        followUp.assistantMessage.setSessionId(prevReqCtx.sessionIdLong());
        followUp.assistantMessage.setRole("assistant");
        followUp.assistantMessage.setCompleted(false);
        followUp.assistantMessage.setRequestId(followUp.requestId);
        followUp.assistantMessage.setCreatedAt(java.time.OffsetDateTime.now());
        followUp.suggestionAttribution = null;
        followUp.userMessageId = "";
        followUp.steerSink = null;
        followUp.images = new java.util.ArrayList<>();
        followUp.attachments = new java.util.ArrayList<>();
        followUp.attachmentIDs = new java.util.ArrayList<>();
        followUp.attachmentMetas = new java.util.ArrayList<>();
        followUp.skipSSE = true;
        followUp.steerCarryOver = new java.util.ArrayList<>(rest);

        try {
            // persistTurnMessages 的 follow-up 形态（user 行 + assistant 行）
            Message userMsg = new Message();
            userMsg.setSessionId(followUp.sessionIdLong());
            userMsg.setRole("user");
            userMsg.setContent(followUp.query);
            userMsg.setRequestId(followUp.requestId);
            userMsg.setCreatedAt(java.time.OffsetDateTime.now());
            userMsg.setCompleted(true);
            userMsg.setChannel(followUp.channel);
            userMsg.setMentionedItems(followUp.mentionedItems);
            Message createdUser = messageService.createMessage(userMsg);
            followUp.userMessageId = IdCodec.format(createdUser.getId());
            followUp.userCreatedAt = createdUser.getCreatedAt();
            Message createdAssistant = messageService.createMessage(followUp.assistantMessage);
            followUp.assistantMessage = createdAssistant;
        } catch (RuntimeException e) {
            log.error("follow-up persist failed for session {}", prevReqCtx.sessionId, e);
            rollback(followUp);
            return null;
        }
        if (followUp.assistantMessage == null || followUp.assistantMessage.getId() == null) {
            rollback(followUp);
            return null;
        }
        try {
            streamManager.claimLiveRun(followUp.sessionId,
                    IdCodec.format(followUp.assistantMessage.getId()), followUp.requestId);
        } catch (RuntimeException e) {
            log.error("follow-up ClaimLiveRun failed for session {}", followUp.sessionId, e);
            rollback(followUp);
            return null;
        }

        markSteerEventsConsumed(prevReqCtx.sessionId, prevMessageId, backlog);

        // A send that landed on A while we persisted still sits on A's list.
        try {
            List<StreamEvent> lateAll = streamManager
                    .getSteerEvents(prevReqCtx.sessionId, prevMessageId, 0).events();
            List<StreamEvent> late = QaRequestAssembler.selectSteerBacklog(lateAll, injected);
            if (!late.isEmpty()) {
                markSteerEventsConsumed(prevReqCtx.sessionId, prevMessageId, late);
                followUp.steerCarryOver.addAll(late);
            }
        } catch (RuntimeException e) {
            log.warn("steer late-handoff read failed for session {}", prevReqCtx.sessionId, e);
        }

        if (!followUp.steerCarryOver.isEmpty()) {
            try {
                streamManager.appendSteerEvents(followUp.sessionId,
                        IdCodec.format(followUp.assistantMessage.getId()),
                        followUp.steerCarryOver);
                followUp.steerCarryOver = null;
            } catch (RuntimeException e) {
                log.warn("steer carry-over append failed for session {}", followUp.sessionId, e);
            }
        }
        return followUp;
    }

    private void markSteerEventsConsumed(String sessionId, String assistantId, List<StreamEvent> events) {
        for (StreamEvent evt : events) {
            try {
                streamManager.updateSteerEventData(sessionId, assistantId, evt.getId(),
                        java.util.Map.of(QaRequestAssembler.STEER_DATA_CONSUMED, true));
            } catch (RuntimeException e) {
                log.warn("steer consume flag failed for session {} steer {}", sessionId, evt.getId(), e);
            }
        }
    }

    private void rollback(QaRequestAssembler.QaRequestContext followUp) {
        try {
            if (!followUp.userMessageId.isEmpty()) {
                messageService.deleteMessage(followUp.sessionId, followUp.userMessageId);
            }
            if (followUp.assistantMessage != null && followUp.assistantMessage.getId() != null) {
                messageService.deleteMessage(followUp.sessionId,
                        IdCodec.format(followUp.assistantMessage.getId()));
            }
        } catch (RuntimeException e) {
            log.warn("follow-up rollback failed", e);
        }
    }

    /** 请求上下文的拷贝：标量字段直抄，集合字段换成新列表避免与源共享。 */
    private static QaRequestAssembler.QaRequestContext shallowCopy(QaRequestAssembler.QaRequestContext src) {
        QaRequestAssembler.QaRequestContext copy = new QaRequestAssembler.QaRequestContext();
        copy.sessionId = src.sessionId;
        copy.requestId = src.requestId;
        copy.receivedAt = src.receivedAt;
        copy.query = src.query;
        copy.session = src.session;
        copy.agentRow = src.agentRow;
        copy.agentConfig = src.agentConfig;
        copy.assistantMessage = src.assistantMessage;
        copy.knowledgeBaseIds = new java.util.ArrayList<>(src.knowledgeBaseIds);
        copy.knowledgeIds = new java.util.ArrayList<>(src.knowledgeIds);
        copy.tagScopes = new java.util.ArrayList<>(src.tagScopes);
        copy.tagIds = new java.util.ArrayList<>(src.tagIds);
        copy.mcpServiceIds = new java.util.ArrayList<>(src.mcpServiceIds);
        copy.skillNames = new java.util.ArrayList<>(src.skillNames);
        copy.summaryModelId = src.summaryModelId;
        copy.webSearchEnabled = src.webSearchEnabled;
        copy.mentionedItems = new java.util.ArrayList<>(src.mentionedItems);
        copy.effectiveTenantId = src.effectiveTenantId;
        copy.images = src.images;
        copy.userMessageId = src.userMessageId;
        copy.userCreatedAt = src.userCreatedAt;
        copy.channel = src.channel;
        copy.attachments = src.attachments;
        copy.attachmentIDs = src.attachmentIDs;
        copy.attachmentMetas = src.attachmentMetas;
        copy.suggestionAttribution = src.suggestionAttribution;
        copy.resourceRewriter = src.resourceRewriter;
        copy.steerSink = src.steerSink;
        copy.reqAgentEnabled = src.reqAgentEnabled;
        copy.reqAgentId = src.reqAgentId;
        copy.skipSSE = src.skipSSE;
        return copy;
    }
}
