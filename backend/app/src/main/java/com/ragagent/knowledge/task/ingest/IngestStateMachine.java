package com.ragagent.knowledge.task.ingest;

import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.repository.IngestStateRepository;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.stereotype.Component;

/**
 * 入库状态机：{@code parse_status} 的合法性、代次归属与 CAS 条件唯一归属。
 *
 * <p>只做状态决策，SQL 仍在 {@link IngestStateRepository}；Worker、
 * finalizing 阶段与 wiki 收口都经本类推进状态。所有方法返回 {@code false}
 * 表示条件未命中（行已被取消/删除或被新一代次抢走）。</p>
 */
@Component
public class IngestStateMachine {

    private final KnowledgeRepository knowledgeRepository;
    private final IngestStateRepository stateRepository;

    public IngestStateMachine(KnowledgeRepository knowledgeRepository,
                              IngestStateRepository stateRepository) {
        this.knowledgeRepository = knowledgeRepository;
        this.stateRepository = stateRepository;
    }

    /** 启动闸门：读到的代次 + 通过 CAS 的行快照。 */
    public record StartGate(Knowledge knowledge, long parseAttempt) {}

    /**
     * {@code pending → processing}：先读当前代次再 CAS；0 行返回 {@code null}
     * （已被抢占、取消、删除或重解析）。
     */
    public StartGate startProcessing(String knowledgeId) {
        Knowledge current = knowledgeRepository.findByIdAny(IdCodec.required(knowledgeId, "knowledge_id"));
        if (current == null) {
            return null;
        }
        long parseAttempt = current.getParseAttempt();
        return claimPending(IdCodec.required(knowledgeId, "knowledge_id"), parseAttempt)
                ? new StartGate(current, parseAttempt) : null;
    }

    /** 显式代次的 pending→processing CAS（生产入口与代次测试共用）。 */
    public boolean claimPending(long knowledgeId, long parseAttempt) {
        return stateRepository.casPendingToProcessing(knowledgeId, parseAttempt,
                OffsetDateTime.now(ZoneOffset.UTC)) > 0;
    }

    /** 行缺失或已进入终态视为中止；Worker 的中途取消检查点。 */
    public boolean isAborted(String knowledgeId) {
        Knowledge current = knowledgeRepository.findByIdAny(IdCodec.required(knowledgeId, "knowledge_id"));
        return current == null || current.isAborted();
    }

    /** 失败清场前的归属判断：最新代次仍等于本次尝试。 */
    public boolean stillOwns(String knowledgeId, long parseAttempt) {
        Knowledge latest = knowledgeRepository.findByIdAny(IdCodec.required(knowledgeId, "knowledge_id"));
        return latest != null && latest.getParseAttempt() == parseAttempt;
    }

    /** 索引完成推进启用态：仅 {@code processing}/{@code finalizing} 且代次未变。 */
    public boolean markIndexedIfOwned(String knowledgeId, long parseAttempt) {
        return stateRepository.markIndexedEnabledIfOwned(
                IdCodec.required(knowledgeId, "knowledge_id"), parseAttempt,
                OffsetDateTime.now(ZoneOffset.UTC)) > 0;
    }

    /** {@code processing → finalizing} 并写子任务计数；0 行 = 已被 cancel/delete/新代次抢走。 */
    public boolean enterFinalizing(String knowledgeId, long parseAttempt, int pendingSubtasks) {
        return stateRepository.promoteToFinalizing(IdCodec.required(knowledgeId, "knowledge_id"),
                parseAttempt, pendingSubtasks,
                OffsetDateTime.now(ZoneOffset.UTC)) > 0;
    }

    /** 终态 completed：仅仍由本次尝试占用（processing/finalizing）的行。 */
    public boolean completeIfOwned(String knowledgeId, long parseAttempt, boolean resetSummaryStatus) {
        return stateRepository.completeIfOwned(IdCodec.required(knowledgeId, "knowledge_id"),
                parseAttempt, resetSummaryStatus,
                OffsetDateTime.now(ZoneOffset.UTC)) > 0;
    }

    /** 终态 failed：仅仍 {@code processing} 且代次未变的行。 */
    public boolean failIfProcessing(String knowledgeId, long parseAttempt, String errorMessage) {
        return stateRepository.failIfProcessing(IdCodec.required(knowledgeId, "knowledge_id"),
                parseAttempt, errorMessage,
                OffsetDateTime.now(ZoneOffset.UTC)) > 0;
    }

    /** 富化子任务槽递减（钳在零）。 */
    public boolean decrementPendingSubtasks(String knowledgeId, OffsetDateTime now) {
        return knowledgeRepository.decrementPendingSubtasks(
                IdCodec.required(knowledgeId, "knowledge_id"), now) > 0;
    }

    /** finalizing 且计数归零 → completed（wiki 收口）。 */
    public boolean promoteFinalizingToCompleted(String knowledgeId, OffsetDateTime now) {
        return stateRepository.promoteFinalizingToCompleted(
                IdCodec.required(knowledgeId, "knowledge_id"), now) > 0;
    }
}
