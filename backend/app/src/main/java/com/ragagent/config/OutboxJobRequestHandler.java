package com.ragagent.config;

import com.ragagent.framework.persistence.TenantSystemScope;
import com.ragagent.framework.task.JobOutboxRepository;
import com.ragagent.framework.task.OutboxTaskHandler;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.session.qa.budget.TokenBudgetService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jobrunr.jobs.lambdas.JobRequestHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** JobRunr worker 入口：恢复租户上下文，按 jobType 分派到域 handler。 */
@Component
public class OutboxJobRequestHandler implements JobRequestHandler<OutboxJobRequest> {

    private static final Logger log = LoggerFactory.getLogger(OutboxJobRequestHandler.class);

    private final Map<String, OutboxTaskHandler> handlers;
    private final JobOutboxRepository outbox;
    private final TokenBudgetService tokenBudget;

    public OutboxJobRequestHandler(List<OutboxTaskHandler> handlers, JobOutboxRepository outbox,
                                   TokenBudgetService tokenBudget) {
        this.outbox = outbox;
        this.tokenBudget = tokenBudget;
        Map<String, OutboxTaskHandler> byType = new LinkedHashMap<>();
        for (OutboxTaskHandler handler : handlers) {
            OutboxTaskHandler previous = byType.put(handler.type(), handler);
            if (previous != null) {
                throw new IllegalStateException("duplicate outbox handler type: " + handler.type());
            }
        }
        this.handlers = Map.copyOf(byType);
    }

    @Override
    public void run(OutboxJobRequest request) {
        run(request, jobContext().currentRetry());
    }

    /** 显式重试次数的执行入口（JobRunr 运行时走 {@link #run(OutboxJobRequest)}）。 */
    public void run(OutboxJobRequest request, int retry) {
        OutboxTaskHandler handler = handlers.get(request.jobType());
        if (handler == null) {
            throw new IllegalStateException("no outbox handler for type: " + request.jobType());
        }
        // 幂等前置：租约回收会把"中继崩溃前已入队"的行重投一次，已收口的行直接跳过，
        // 避免同一 outbox 行把业务真跑两遍（重复入库/重复生成问题/重复扣预算）。
        if (outbox.isSent(request.outboxId())) {
            log.info("outbox duplicate dispatch skipped: type={} outbox={}",
                    request.jobType(), request.outboxId());
            return;
        }
        TenantContext.set(request.tenantId(), null, null, false, null, false);
        boolean terminal = retry >= request.maxRetries();
        // 后台任务只受租户预算约束（无用户主体）；超限按失败重试，终态进死信。
        tokenBudget.checkBackground(request.tenantId());
        try {
            handler.handle(request.outboxId(), request.tenantId(), request.payload(), terminal);
            TenantSystemScope.run("outbox-mark-sent", () -> outbox.markSent(request.outboxId()));
        } catch (RuntimeException e) {
            log.warn("outbox task failed: type={} outbox={}", request.jobType(), request.outboxId(), e);
            if (terminal) {
                // 终态失败直接 dead，不回 pending：回 pending 会触发 relay 再入队、整个
                // JobRunr 生命周期重跑（重试预算在 JobRunr 单轮内已用完）。
                TenantSystemScope.run("outbox-mark-dead",
                        () -> outbox.markDead(request.outboxId(), e.getMessage()));
            }
            throw e;
        } finally {
            TenantContext.clear();
        }
    }
}
