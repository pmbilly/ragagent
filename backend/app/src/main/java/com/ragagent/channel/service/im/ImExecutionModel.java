package com.ragagent.channel.service.im;

import com.ragagent.agentmanagement.api.AgentLookup;
import com.ragagent.channel.api.SessionView;
import com.ragagent.channel.domain.ImChannelEntity;
import com.ragagent.channel.runtime.AdapterInterfaces.Adapter;
import com.ragagent.channel.runtime.IncomingMessage;
import com.ragagent.channel.runtime.QaQueue;

import java.util.function.BooleanSupplier;

/**
 * IM 执行模型的包内类型：排队任务、QA 输入束、结果与在途登记。
 */
final class ImInflightEntry {
    /** 队列层请求（/stop 取消与引擎取消探针共享同一取消标志）。 */
    final QaQueue.QaRequest queueReq;
    final BooleanSupplier cancel;
    volatile String sessionId = "";
    volatile String assistantMessageId = "";

    ImInflightEntry(QaQueue.QaRequest queueReq, BooleanSupplier cancel) {
        this.queueReq = queueReq;
        this.cancel = cancel;
    }
}

/** QA 输入束（qaRequest 的业务字段 + 在途登记句柄）。 */
record ImQaAttach(IncomingMessage msg, SessionView session, AgentLookup.AgentView agent,
        Adapter adapter, ImChannelEntity channel, String channelId, String userKey,
        String customerId, ImInflightEntry inflight) {
}

record ImQaOutcome(String answer, Exception error) {
}

/** 排队任务：QaRequest（队列面）+ 业务束。 */
final class ImQaTask {
    private QaQueue.QaRequest queueReq;
    final IncomingMessage msg;
    final SessionView session;
    final AgentLookup.AgentView agent;
    final Adapter adapter;
    final ImChannelEntity channel;
    final String channelId;
    final String userKey;
    /** 绑定的客户 id（空串 = 未绑定，主体按 openid 隔离）。 */
    private String customerId = "";

    ImQaTask(IncomingMessage msg, SessionView session, AgentLookup.AgentView agent,
            Adapter adapter, ImChannelEntity channel, String channelId, String userKey) {
        this.msg = msg;
        this.session = session;
        this.agent = agent;
        this.adapter = adapter;
        this.channel = channel;
        this.channelId = channelId;
        this.userKey = userKey;
    }

    QaQueue.QaRequest queueReq() {
        return queueReq;
    }

    void bind(QaQueue.QaRequest r) {
        this.queueReq = r;
    }

    void bindCustomer(String id) {
        this.customerId = id == null ? "" : id;
    }

    String customerId() {
        return customerId;
    }

    long tenantId() {
        return channel.getTenantId();
    }

    ImQaAttach attach(ImInflightEntry entry) {
        return new ImQaAttach(msg, session, agent, adapter, channel, channelId, userKey,
                customerId, entry);
    }
}
