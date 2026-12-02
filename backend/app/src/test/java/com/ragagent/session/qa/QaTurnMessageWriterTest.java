package com.ragagent.session.qa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ragagent.channel.api.MessageExecutionContext;
import com.ragagent.framework.error.BizException;
import com.ragagent.session.conversation.MessageService;
import com.ragagent.session.domain.message.Message;
import com.ragagent.session.qa.QaRequestAssembler.QaRequestContext;
import com.ragagent.session.support.AgentConfigSnapshot;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 轮次消息落库的既有行为：双消息同事务、单侧补齐、快照写入、失败映射与尽力回滚。
 */
class QaTurnMessageWriterTest {

    private static final String SESSION_ID = "5001";
    private static final long USER_MESSAGE_ID = 101L;
    private static final long ASSISTANT_MESSAGE_ID = 201L;

    private final MessageService messageService = mock(MessageService.class);
    private final QaTurnMessageWriter writer = new QaTurnMessageWriter(messageService);

    private QaRequestContext reqCtx() {
        QaRequestContext ctx = new QaRequestContext();
        ctx.sessionId = SESSION_ID;
        ctx.query = "问题";
        ctx.requestId = "r-1";
        return ctx;
    }

    private static Message message(long id) {
        Message m = new Message();
        m.setId(id);
        m.setCreatedAt(OffsetDateTime.now());
        return m;
    }

    @Test
    @DisplayName("user/assistant 同时创建：走 createTurnMessages，ID 与时间回填")
    void createsBothMessagesInOneTransaction() {
        QaRequestContext ctx = reqCtx();
        ctx.userMessageId = "";
        Message assistant = new Message();
        assistant.setId(null);
        ctx.assistantMessage = assistant;
        when(messageService.createTurnMessages(any(Message.class), any(Message.class)))
                .thenAnswer(inv -> {
                    Message assistantRow = inv.getArgument(1);
                    assistantRow.setId(ASSISTANT_MESSAGE_ID);
                    return new Message[] {message(USER_MESSAGE_ID), assistantRow};
                });

        writer.persistTurnOrFail(ctx);

        assertThat(ctx.userMessageId).isEqualTo(Long.toString(USER_MESSAGE_ID));
        assertThat(ctx.userCreatedAt).isNotNull();
        assertThat(ctx.assistantMessage.getId()).isEqualTo(ASSISTANT_MESSAGE_ID);
        assertThat(ctx.assistantMessage.getExecutionContext()).isNotNull();
        assertThat(ctx.assistantMessage.getExecutionContext().getAgentConfigHash())
                .isEqualTo(AgentConfigSnapshot.NO_CONFIG_HASH);
        verify(messageService).createTurnMessages(any(Message.class), any(Message.class));
    }

    @Test
    @DisplayName("只缺 user：只补 user，assistant 原样保留")
    void createsOnlyMissingUser() {
        QaRequestContext ctx = reqCtx();
        ctx.userMessageId = "";
        Message assistant = message(ASSISTANT_MESSAGE_ID);
        ctx.assistantMessage = assistant;
        when(messageService.createMessage(any(Message.class)))
                .thenAnswer(inv -> message(USER_MESSAGE_ID));

        writer.persistTurnOrFail(ctx);

        assertThat(ctx.userMessageId).isEqualTo(Long.toString(USER_MESSAGE_ID));
        assertThat(ctx.assistantMessage).isSameAs(assistant);
        verify(messageService).createMessage(any(Message.class));
    }

    @Test
    @DisplayName("只缺 assistant：补 assistant 并带创建时间")
    void createsOnlyMissingAssistant() {
        QaRequestContext ctx = reqCtx();
        ctx.userMessageId = Long.toString(USER_MESSAGE_ID);
        Message assistant = new Message();
        assistant.setId(null);
        ctx.assistantMessage = assistant;
        when(messageService.createMessage(any(Message.class)))
                .thenAnswer(inv -> message(ASSISTANT_MESSAGE_ID));

        writer.persistTurnOrFail(ctx);

        assertThat(ctx.assistantMessage.getId()).isEqualTo(ASSISTANT_MESSAGE_ID);
        assertThat(ctx.assistantMessage.getCreatedAt()).isNotNull();
        verify(messageService).createMessage(any(Message.class));
    }

    @Test
    @DisplayName("assistant 已有 executionContext：保留实例并写入快照")
    void keepsExistingExecutionContext() {
        QaRequestContext ctx = reqCtx();
        ctx.userMessageId = Long.toString(USER_MESSAGE_ID);
        Message assistant = message(ASSISTANT_MESSAGE_ID);
        MessageExecutionContext existing = new MessageExecutionContext();
        assistant.setExecutionContext(existing);
        ctx.assistantMessage = assistant;

        writer.persistTurnOrFail(ctx);

        assertThat(assistant.getExecutionContext()).isSameAs(existing);
        assertThat(existing.getAgentConfigHash()).isEqualTo(AgentConfigSnapshot.NO_CONFIG_HASH);
    }

    @Test
    @DisplayName("落库异常映射 TURN_PERSIST_FAILED / 500")
    void persistFailureMapsTurnPersistFailed() {
        QaRequestContext ctx = reqCtx();
        ctx.userMessageId = "";
        ctx.assistantMessage = new Message();
        when(messageService.createTurnMessages(any(Message.class), any(Message.class)))
                .thenThrow(new IllegalStateException("db down"));

        assertThatThrownBy(() -> writer.persistTurnOrFail(ctx))
                .isInstanceOf(BizException.class)
                .satisfies(e -> {
                    BizException biz = (BizException) e;
                    assertThat(biz.appError().code()).isEqualTo(1001018057);
                    assertThat(biz.appError().httpCode()).isEqualTo(500);
                });
    }

    @Test
    @DisplayName("回滚尽力而为：单条删除失败不阻断另一条")
    void rollbackIsBestEffort() {
        QaRequestContext ctx = reqCtx();
        ctx.userMessageId = Long.toString(USER_MESSAGE_ID);
        ctx.assistantMessage = message(ASSISTANT_MESSAGE_ID);
        doThrow(new IllegalStateException("delete failed"))
                .when(messageService).deleteMessage(eq(SESSION_ID),
                        eq(Long.toString(USER_MESSAGE_ID)));

        writer.rollbackTurnMessages(ctx, true, true);

        verify(messageService).deleteMessage(SESSION_ID, Long.toString(ASSISTANT_MESSAGE_ID));
        assertThat(ctx.assistantMessage.getId()).isNull();
    }
}
