package com.ragagent.session.qa.knowledge;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.ragagent.knowledge.api.catalog.KnowledgeBaseReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeEntryReadPort;
import com.ragagent.session.qa.QaRequestAssembler;
import com.ragagent.session.rag.ChatManage;
import org.junit.jupiter.api.Test;

/**
 * {@code SessionQaResolution.applyAgentOverridesToChatManage} 的契约测试。
 *
 * <p>本类是 413 行的"平铺 20 个 if"，先用最小契约钉住两件事：① {@code agentConfig == null} 必须安全早返回；
 * ② 给了 agentConfig（含 system_prompt）也不能抛异常。更强的逐键断言（temperature / topK / prompts 落点）
 * 留到抽 applier 时逐步加密。</p>
 */
class SessionQaResolutionOverridesTest {

    private SessionQaResolution newResolution() {
        // WP5 后解析协作者只依赖端口，不再接收整个宿主
        return new SessionQaResolution(mock(com.ragagent.modelruntime.spi.ModelCatalogReader.class),
                mock(KnowledgeEntryReadPort.class), mock(KnowledgeBaseReadPort.class));
    }

    @Test
    void nullAgentConfigIsSafeNoOp() {
        SessionQaResolution r = newResolution();
        QaRequestAssembler.QaRequest req = new QaRequestAssembler.QaRequest();
        req.agentConfig = null;
        ChatManage cm = new ChatManage();
        assertThatCode(() -> r.applyAgentOverridesToChatManage(req, cm)).doesNotThrowAnyException();
    }

    @Test
    void agentConfigWithSystemPromptDoesNotThrow() {
        SessionQaResolution r = newResolution();
        QaRequestAssembler.QaRequest req = new QaRequestAssembler.QaRequest();
        ObjectNode cfg = new ObjectMapper().createObjectNode();
        cfg.put("systemPrompt", "S");
        req.agentConfig = cfg;
        ChatManage cm = new ChatManage();
        assertThatCode(() -> r.applyAgentOverridesToChatManage(req, cm)).doesNotThrowAnyException();
    }
}
