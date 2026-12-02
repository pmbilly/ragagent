package com.ragagent.session.qa;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.stream.StreamManager;
import com.ragagent.session.qa.QaRequestAssembler.QaRequestContext;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * steer follow-up 的执行器：虚拟线程启动、失败兜底（完成半成品 assistant、清 live-run）。
 *
 * <p>只依赖窄执行回调和收尾所需协作者，单向依赖 {@link QaTurnExecutor} 的调用方关系；
 * 不回引执行器、不运行时查 Bean。</p>
 */
final class SteerFollowUpRunner {

    private static final Logger log = LoggerFactory.getLogger(SteerFollowUpRunner.class);

    /** skip-SSE 单轮执行（由执行器传入其内部执行方法）。 */
    @FunctionalInterface
    interface FollowUpExecution {
        void execute(QaRequestContext followUp) throws IOException;
    }

    private final QaTurnFinalizer turnFinalizer;
    private final StreamManager streamManager;

    SteerFollowUpRunner(QaTurnFinalizer turnFinalizer, StreamManager streamManager) {
        this.turnFinalizer = turnFinalizer;
        this.streamManager = streamManager;
    }

    /** 启动 follow-up 虚拟线程；执行异常走自救收尾，避免 live-run 把会话锁死。 */
    void run(QaRequestContext followUp, FollowUpExecution execution) {
        // follow-up 是 skipSSE 的服务端自启轮（新虚拟线程执行）
        Thread.ofVirtual().start(() -> {
            try {
                execution.execute(followUp);
            } catch (Throwable e) {
                // follow-up 失败必须自救：claimNextSteerFollowUp 已落 user/assistant 两行并
                // 抢占 live-run，异常路径若不清理会把这个会话的 agent 模式持续 409 锁死。
                log.error("steer follow-up run failed", e);
                recoverFailedFollowUp(followUp);
            }
        });
    }

    /** follow-up 启动失败的兜底：收尾半成品 assistant 行 + 清 live-run（尽力而为）。 */
    private void recoverFailedFollowUp(QaRequestContext followUp) {
        try {
            String amId = followUp.assistantMessage == null ? ""
                    : IdCodec.format(followUp.assistantMessage.getId());
            long sessionTenant = followUp.session == null ? 0 : followUp.session.getTenantId();
            if (followUp.assistantMessage != null && !amId.isEmpty() && sessionTenant != 0) {
                turnFinalizer.runWithTenant(sessionTenant, () -> turnFinalizer.completeAssistantMessage(
                        followUp.assistantMessage, followUp.query, followUp.userMessageId, sessionTenant));
            }
        } catch (RuntimeException e) {
            log.warn("follow-up completion recovery failed", e);
        }
        try {
            String amId = followUp.assistantMessage == null ? ""
                    : IdCodec.format(followUp.assistantMessage.getId());
            if (!amId.isEmpty()) {
                streamManager.clearLiveRun(followUp.sessionId, amId);
            }
        } catch (RuntimeException e) {
            log.warn("follow-up live-run cleanup failed for session {}", followUp.sessionId, e);
        }
    }
}
