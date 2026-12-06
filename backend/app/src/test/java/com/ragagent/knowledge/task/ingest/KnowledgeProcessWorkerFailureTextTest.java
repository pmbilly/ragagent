package com.ragagent.knowledge.task.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.fixtures.ErrorHandlerTestFixtures;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.CodeCache;
import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.knowledge.api.KnowledgeCode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 回归：异步失败原因落库前必须渲染，不得把 {@code code_<业务码>} 占位写进 error_message。
 */
class KnowledgeProcessWorkerFailureTextTest {

    private static final ErrorMessageRenderer RENDERER = ErrorHandlerTestFixtures.renderer();

    @BeforeAll
    static void registerCodes() {
        CodeCache.register(KnowledgeCode.class, KnowledgeCode.values());
    }

    @Test
    @DisplayName("cause 链上的业务码按默认语言渲染")
    void rendersBusinessCodeFromCauseChain() {
        BizException cause = BizException.of(KnowledgeCode.EMBEDDING_GENERATION_FAILED, 400);

        String text = KnowledgeProcessWorker.failureText(
                new IllegalStateException(cause.getMessage(), cause), RENDERER);

        assertThat(text).isEqualTo("failed to generate embeddings");
    }

    @Test
    @DisplayName("无业务码的异常保留原文本")
    void keepsPlainMessage() {
        assertThat(KnowledgeProcessWorker.failureText(
                new IllegalStateException("boom"), RENDERER)).isEqualTo("boom");
    }

    @Test
    @DisplayName("message 为 null 时退回 toString")
    void fallsBackToExceptionToString() {
        IllegalStateException error = new IllegalStateException();

        assertThat(KnowledgeProcessWorker.failureText(error, RENDERER)).isEqualTo(error.toString());
    }
}
