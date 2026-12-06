package com.ragagent.knowledge.task.ingest;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantScopes;
import com.ragagent.framework.tracing.langfuse.LangfuseTaskScope;
import com.ragagent.framework.tracing.langfuse.LangfuseTracing;
import com.ragagent.framework.tracing.langfuse.TracingContext;
import com.ragagent.knowledge.domain.Chunk;
import com.ragagent.knowledge.domain.Knowledge;
import com.ragagent.knowledge.domain.KnowledgeBase;
import com.ragagent.knowledge.domain.ingest.IngestJob;
import com.ragagent.knowledge.domain.ingest.IngestStage;
import com.ragagent.knowledge.domain.span.SpanRecorder;
import com.ragagent.knowledge.repository.KnowledgeBaseRepository;
import com.ragagent.knowledge.repository.KnowledgeRepository;
import com.ragagent.knowledge.task.queue.KnowledgeProcessingQueue;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 知识处理后台 worker：虚拟线程队列消费 knowledge 的解析主链路
 * （接管 → 预清理 → 取文本 → 分块落库 → 向量化 → 富化 fan-out / 完成），对外仅暴露
 * {@link #enqueue(String)}。跨线程显式传值（TenantContext 不共享，各阶段自行解析租户）。
 * <p><b>队列语义（名字易误解）</b>：本类实现 {@code KnowledgeProcessingQueue}，但投递走的是
 * <b>进程内虚拟线程执行器</b>（{@code newVirtualThreadPerTaskExecutor}）——<b>没有跨实例队列</b>。
 * 多副本部署时，上传请求落到哪个副本就由哪个副本处理；进程重启会丢掉在飞任务
 * （由启动恢复任务扫 pending 补投）。跨实例队列只覆盖<b>富化子任务</b>
 * （`JobOutboxQuestionGenerationQueue` / `JobOutboxChunkExtractQueue` → JobRunr）。</p>
 * <p>状态机：pending →(CAS)→ processing →（无富化子任务）→ completed +
 * enable_status=enabled + processed_at；任一步失败 → failed + error_message；
 * deleting/cancelled 检查点短路。</p>
 * <p><b>事务边界</b>：整条链路<b>不包一个大事务</b>——每阶段独立提交，靠上述状态机 +
 * 幂等重入保证最终一致（解析/向量化是外部调用，包在事务里会长时间持锁）。需要原子性的
 * 多步写（如 chunk 行 + 向量索引元数据）各自经 {@code framework.persistence.TxTemplate}。</p>
 * <p>三个关键不变量：</p>
 * <ol>
 * <li><b>索引文本形态</b>：嵌入文本与 embeddings.content 一致，均为
 * title 前缀 + ContextHeader + trim 正文（BM25 与向量评分对象必须同源）；</li>
 * <li><b>重处理预清理</b>：先删旧 chunks 行（无条件）+ 全部向量行（仅向量化启用
 * 且模型可用时），失败清理只清本次产物；模型解析失败发生在预清理之前——
 * 既有数据保持不动；</li>
 * <li><b>wiki 交接</b>：wiki_enabled 且有文本 chunk 时 processing 原子晋升
 * finalizing（pending_subtasks_count 由子任务持有）再入队 ingest，
 * 由 WikiKnowledgeFinalizer 递减并晋升 completed。</li>
 * </ol>
 */
@Service
public class KnowledgeProcessWorker implements KnowledgeProcessingQueue {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeProcessWorker.class);

    /** 任务观测的 span/根名。 */
    static final String TASK_TYPE_DOCUMENT_PROCESS = "document:process";

    private final ExecutorService executor =
            Executors.newVirtualThreadPerTaskExecutor();

    private final KnowledgeRepository knowledgeRepository;
    private final IngestStateMachine stateMachine;
    private final KnowledgeBaseRepository kbRepository;
    private final SpanRecorder spanTracker;
    private final KnowledgeIngestPipeline pipeline;
    private final ErrorMessageRenderer errorRenderer;

    public KnowledgeProcessWorker(KnowledgeRepository knowledgeRepository,
                                  IngestStateMachine stateMachine,
                                  KnowledgeBaseRepository kbRepository,
                                  SpanRecorder spanTracker,
                                  KnowledgeIngestPipeline pipeline,
                                  ErrorMessageRenderer errorRenderer) {
        this.knowledgeRepository = knowledgeRepository;
        this.stateMachine = stateMachine;
        this.kbRepository = kbRepository;
        this.spanTracker = spanTracker;
        this.pipeline = pipeline;
        this.errorRenderer = errorRenderer;
    }

    @Override
    public void enqueue(String knowledgeId) {
        // 入队侧注入：在提交线程
        // （HTTP 请求线程）capture 当前 traceparent，随任务带到 worker 线程续接同一棵树。
        TracingContext tracing =
                LangfuseTracing.inject();
        // 租户同理在提交线程 capture（worker 线程查不到自建模型 ⇒ 1003，见 KnowledgeTenantResolver）。
        Long tenantId = TenantContext.currentTenantId();
        executor.submit(() -> process(knowledgeId, tracing, tenantId));
    }

    /** 任务入口：接 trace + 包 document:process span；并进入知识行租户作用域（见
     * {@link KnowledgeTenantResolver}）。包级可见以供同包回归测试驱动。 */
    void process(String knowledgeId,
                 TracingContext tracing,
                 Long capturedTenantId) {
        LangfuseTaskScope scope =
                LangfuseTaskScope.start(
                        TASK_TYPE_DOCUMENT_PROCESS, tracing,
                        Map.of("knowledge_id", knowledgeId),
                        LangfuseTaskScope.previewPayload(knowledgeId));
        try {
            try (TenantScopes.TenantScope ignored =
                         TenantScopes.enterCaptured(KnowledgeTenantResolver.resolve(
                         knowledgeRepository, knowledgeId, capturedTenantId))) {
                processInner(knowledgeId, scope);
            }
        } finally {
            scope.close();
        }
    }

    private void processInner(String knowledgeId,
                              LangfuseTaskScope scope) {
        // 先读代次再 CAS：重解析后旧 attempt 的 CAS 会因代次不匹配而 0 行退出
        IngestStateMachine.StartGate gate = stateMachine.startProcessing(knowledgeId);
        if (gate == null) {
            return;
        }
        Knowledge current = gate.knowledge();
        long parseAttempt = gate.parseAttempt();
        // 分配本 attempt 的 span 树（best-effort——追踪器绝不阻断处理）
        int attempt = 0;
        try {
            attempt = spanTracker.openAttempt(
                    IdCodec.required(knowledgeId, "knowledge_id"), current.getTenantId(),
                    LangfuseTracing.currentTraceId()).attempt();
        } catch (RuntimeException e) {
            log.warn("[SpanRecorder] openAttempt failed kid={}", knowledgeId, e);
        }
        IngestJob job = IngestJob.start(knowledgeId, attempt);
        try {
            Knowledge k = knowledgeRepository.findByIdAny(
                    IdCodec.required(knowledgeId, "knowledge_id"));
            // 同一快照上先判空再判中止：删除/重建竞争下 null 快照不得继续派生阶段
            // （abort 二次读保留——取消/删除在此窗口内仍立即生效）
            if (k == null || stateMachine.isAborted(knowledgeId)) {
                return;
            }
            KnowledgeBase kb = kbRepository.findByIdAny(k.getKnowledgeBaseId());
            if (kb == null) {
                throw new IllegalStateException("knowledge base not found");
            }
            String embeddingModelId = pipeline.indexStage().resolveEmbeddingModelId(k, kb);
            pipeline.indexStage().preClean(k, kb, embeddingModelId, knowledgeId);
            //：记下本次尝试的 chunk id——失败清场只删它们（见 cleanupFailedAttempt）。
            List<String> attemptChunkIds = List.of();
            try {
                job = job.progress(IngestStage.DOC_READER);
                String markdown = pipeline.textExtractor().extract(k, attempt, knowledgeId);
                if (stateMachine.isAborted(knowledgeId)) {
                    return; // 中途取消检查点
                }
                job = job.progress(IngestStage.CHUNKING);
                List<Chunk> chunks = pipeline.chunkWriter().chunkAndPersist(
                        k, kb, knowledgeId, markdown, attempt);
                attemptChunkIds = chunks.stream().map(c -> IdCodec.format(c.getId())).toList();
                job = job.progress(IngestStage.EMBEDDING);
                pipeline.indexStage().embedChunks(k, kb, embeddingModelId, chunks, knowledgeId, attempt);
                job = job.progress(IngestStage.POST_PROCESS);
                pipeline.finalizingStage().finalizeProcessing(k, kb, knowledgeId, attempt, parseAttempt, chunks);
                job = job.completed();
                log.debug("process knowledge {} completed at {}", knowledgeId, job.stage());
            } catch (Exception inner) {
                // 代次已变（被重解析接管）时只删本次清单里的 chunks，不按知识粒度动向量
                boolean stillOwner = stateMachine.stillOwns(knowledgeId, parseAttempt);
                pipeline.indexStage().cleanupFailedAttempt(
                        knowledgeId, attemptChunkIds, k, kb, embeddingModelId, stillOwner);
                throw inner;
            }
        } catch (Exception e) {
            String message = failureText(e, errorRenderer);
            // 处理体抛错 → span/根记 outcome=error（scope.finish 幂等，随后的 close 不会覆盖）
            scope.finish("error", message);
            job = job.failed();
            log.warn("process knowledge {} failed stage={} status={}",
                    knowledgeId, job.stage(), job.status(), e);
            pipeline.finalizingStage().failOrComplete(knowledgeId, attempt, parseAttempt, message);
        }
    }

    /**
     * 失败原因的落库文案：沿 cause 链找最近的带业务码 {@link BizException}，按默认语言渲染后
     * 写入 {@code error_message}；无业务码时保留原异常文本。worker 没有请求 Locale，取默认
     * 资源（en-US），不把 {@code code_<业务码>} 占位交给用户。
     */
    static String failureText(Throwable error, ErrorMessageRenderer renderer) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof BizException biz && biz.hasBusinessCode()) {
                try {
                    return renderer.render(biz.appError(), Locale.ROOT);
                } catch (RuntimeException renderFailure) {
                    log.warn("失败原因渲染失败，退回原异常文本: code={}",
                            biz.appError().code(), renderFailure);
                    break;
                }
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return error.getMessage() == null ? error.toString() : error.getMessage();
    }

}
