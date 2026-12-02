package com.ragagent.session.qa;

import com.ragagent.framework.event.EventBusInterface;
import com.ragagent.session.qa.QaRequestAssembler.QaMode;
import com.ragagent.session.qa.QaRequestAssembler.QaRequest;
import com.ragagent.session.qa.agent.SessionAgentQaService;
import com.ragagent.session.qa.knowledge.SessionKnowledgeQaService;
import org.springframework.stereotype.Component;

/**
 * NORMAL/AGENT 二选一：隔离两个问答 service 与异步执行器，避免执行器构造器膨胀。
 */
@Component
public final class QaEngineDispatcher {

    private final SessionKnowledgeQaService knowledgeQaService;
    private final SessionAgentQaService agentQaService;

    public QaEngineDispatcher(SessionKnowledgeQaService knowledgeQaService,
            SessionAgentQaService agentQaService) {
        this.knowledgeQaService = knowledgeQaService;
        this.agentQaService = agentQaService;
    }

    /** 执行一轮；返回 AGENT 引擎是否以 FAILED 终态返回（NORMAL 恒 false）。 */
    boolean dispatch(QaRequest qaReq, QaMode mode, EventBusInterface eventBus) {
        if (mode == QaMode.NORMAL) {
            knowledgeQaService.knowledgeQA(qaReq, eventBus);
            return false;
        }
        return agentQaService.agentQA(qaReq, eventBus) == TurnLifecycle.State.FAILED;
    }
}
