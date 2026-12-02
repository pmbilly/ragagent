package com.ragagent.session.qa;

import com.ragagent.channel.api.MessageAttachment;
import com.ragagent.channel.api.MessageExecutionContext;
import com.ragagent.channel.api.MessageImage;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.session.api.SessionCode;
import com.ragagent.session.conversation.MessageService;
import com.ragagent.session.domain.message.Message;
import com.ragagent.session.qa.QaRequestAssembler.QaRequestContext;
import com.ragagent.session.support.AgentConfigSnapshot;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 轮次消息的构造、落库与回滚（用户/助手两条消息的创建规则由调用方决定）。
 *
 * <p>显式依赖 {@link MessageService}；不持有执行器。落库异常仍映射
 * {@code TURN_PERSIST_FAILED}/500，回滚失败为尽力而为（记 warn 后继续）。</p>
 */
@Component
public final class QaTurnMessageWriter {

    private static final Logger log = LoggerFactory.getLogger(QaTurnMessageWriter.class);

    private final MessageService messageService;

    public QaTurnMessageWriter(MessageService messageService) {
        this.messageService = messageService;
    }

    /** 消息落库；此刻流尚未建立，失败可直接走 HTTP 500。 */
    void persistTurnOrFail(QaRequestContext reqCtx) {
        try {
            persistTurnMessages(reqCtx);
        } catch (RuntimeException e) {
            log.warn("Failed to persist turn", e);
            throw BizException.of(SessionCode.TURN_PERSIST_FAILED, 500);
        }
    }

    void persistTurnMessages(QaRequestContext reqCtx) {
        if (reqCtx.assistantMessage == null) {
            Message am = new Message();
            am.setSessionId(reqCtx.sessionIdLong());
            am.setRole("assistant");
            am.setCompleted(false);
            am.setRequestId(reqCtx.requestId);
            am.setCreatedAt(OffsetDateTime.now());
            reqCtx.assistantMessage = am;
        }
        applyAgentConfigSnapshot(reqCtx.assistantMessage, reqCtx);
        if (reqCtx.userMessageId.isEmpty() && reqCtx.assistantMessage.getId() == null) {
            // 两条消息同事务写入：任一失败一起回滚，避免孤儿 user 行
            List<MessageAttachment> userMessageAttachments = new ArrayList<>(reqCtx.attachments);
            userMessageAttachments.addAll(reqCtx.attachmentMetas);
            Message[] created = messageService.createTurnMessages(
                    buildUserMessage(reqCtx, userMessageAttachments), reqCtx.assistantMessage);
            reqCtx.userMessageId = IdCodec.format(created[0].getId());
            reqCtx.userCreatedAt = created[0].getCreatedAt();
            reqCtx.assistantMessage = created[1];
            return;
        }
        if (reqCtx.userMessageId.isEmpty()) {
            List<MessageAttachment> userMessageAttachments = new ArrayList<>(reqCtx.attachments);
            userMessageAttachments.addAll(reqCtx.attachmentMetas);
            Message userMsg = messageService.createMessage(buildUserMessage(reqCtx, userMessageAttachments));
            reqCtx.userMessageId = IdCodec.format(userMsg.getId());
            reqCtx.userCreatedAt = userMsg.getCreatedAt();
        }
        if (reqCtx.assistantMessage.getId() == null) {
            reqCtx.assistantMessage.setCreatedAt(OffsetDateTime.now());
            Message created = messageService.createMessage(reqCtx.assistantMessage);
            reqCtx.assistantMessage = created;
        }
    }

    /**
     * 把智能体配置快照挂到 assistant 消息上：追问建议在主流程结束后异步发起，
     * 那时只能靠这份快照判断「是否开启 / 用哪个模型 / 配置有没有变」。
     */
    private void applyAgentConfigSnapshot(Message assistant, QaRequestContext reqCtx) {
        if (assistant == null) {
            return;
        }
        AgentConfigSnapshot.Snapshot snapshot = AgentConfigSnapshot.of(reqCtx.agentConfig);
        MessageExecutionContext ctx = assistant.getExecutionContext();
        if (ctx == null) {
            ctx = new MessageExecutionContext();
        }
        ctx.setAgentConfigHash(snapshot.configHash());
        ctx.setQuestionSuggestions(snapshot.questionSuggestions());
        assistant.setExecutionContext(ctx);
    }

    private Message buildUserMessage(QaRequestContext reqCtx, List<MessageAttachment> attachments) {
        Message m = new Message();
        m.setSessionId(reqCtx.sessionIdLong());
        m.setRole("user");
        m.setContent(reqCtx.query);
        m.setRequestId(reqCtx.requestId);
        m.setCreatedAt(OffsetDateTime.now());
        m.setCompleted(true);
        m.setMentionedItems(reqCtx.mentionedItems);
        List<MessageImage> images = new ArrayList<>();
        for (QaRequestAssembler.QaRequestsImage img : reqCtx.images) {
            MessageImage mi = new MessageImage();
            mi.setUrl(img.url);
            mi.setCaption(img.caption);
            images.add(mi);
        }
        m.setImages(images);
        m.setAttachments(attachments);
        m.setChannel(reqCtx.channel);
        if (reqCtx.suggestionAttribution != null) {
            MessageExecutionContext ctx =
                    new MessageExecutionContext();
            ctx.setSuggestionAttribution(reqCtx.suggestionAttribution);
            m.setExecutionContext(ctx);
        }
        return m;
    }

    void rollbackTurnMessages(QaRequestContext reqCtx, boolean user, boolean assistant) {
        String sessionId = reqCtx.sessionId;
        if (user && !reqCtx.userMessageId.isEmpty()) {
            try {
                messageService.deleteMessage(sessionId, reqCtx.userMessageId);
                reqCtx.userMessageId = "";
            } catch (RuntimeException e) {
                log.warn("turn rollback failed for user message {}", reqCtx.userMessageId, e);
            }
        }
        if (assistant && reqCtx.assistantMessage != null
                && reqCtx.assistantMessage.getId() != null) {
            try {
                messageService.deleteMessage(sessionId,
                        IdCodec.format(reqCtx.assistantMessage.getId()));
                reqCtx.assistantMessage.setId(null);
            } catch (RuntimeException e) {
                log.warn("turn rollback failed for assistant message {}", reqCtx.assistantMessage.getId(), e);
            }
        }
    }
}
