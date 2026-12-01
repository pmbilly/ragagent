package com.ragagent.agentengine.react;

import static com.ragagent.agentengine.tool.ToolCallFormatting.*;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.agentengine.api.AgentToolCall;
import com.ragagent.agentengine.api.AgentToolCallData;
import com.ragagent.agentengine.api.ToolCallTarget;
import com.ragagent.agentengine.api.ToolCancellation;
import com.ragagent.agentengine.api.ToolExecContext;
import com.ragagent.agentengine.consts.AgentConsts;
import com.ragagent.agentengine.tool.ToolRegistry;
import com.ragagent.agentengine.tool.ToolSpanRecorder;
import com.ragagent.agentengine.tool.runtime.JsonRepair;
import com.ragagent.agentengine.tool.runtime.NormalizeToolCallId;
import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.framework.event.Event;
import com.ragagent.framework.event.EventBusInterface;
import com.ragagent.framework.event.EventType;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.framework.tenant.TenantContextSnapshot;
import com.ragagent.framework.tenant.TenantScope;
import com.ragagent.framework.tracing.langfuse.Span;
import com.ragagent.modelruntime.api.FunctionCall;
import com.ragagent.modelruntime.api.ModelContext;
import com.ragagent.modelruntime.api.ToolCall;
import com.ragagent.modelruntime.api.ToolResult;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 单条工具调用的执行管线：参数解析、MCP/内置分发、超时、span 收尾与失败形状。
 *
 * <p>只经 {@link Runtime} 窄口访问引擎，不持有 AgentEngine。</p>
 */
final class ToolCallDispatcher {

    private static final Logger log = LoggerFactory.getLogger(ToolCallDispatcher.class);
    private static final ObjectMapper JSON = JsonMappers.lenient();
    private static final int LANGFUSE_TOOL_OUTPUT_PREVIEW = 4000;

    interface Runtime {
        ToolRegistry toolRegistry();

        EventBusInterface eventBus();

        ToolCancellation cancellation();

        String wireText(Throwable error);

        ModelContext modelContext();
    }

    private final Runtime runtime;

    ToolCallDispatcher(Runtime runtime) {
        this.runtime = runtime;
    }

    AgentToolCall run(ToolCall tc, int i, int iteration, int round,
            String sessionId, String assistantMessageId, TenantContextSnapshot tenant) {
        if (tenant == null) {
            return runToolCallInner(tc, i, iteration, round, sessionId, assistantMessageId);
        }
        return TenantScope.supply(tenant,
                () -> runToolCallInner(tc, i, iteration, round, sessionId, assistantMessageId));
    }

    /**
     * 并行批：在引擎线程捕获身份快照后交给 {@link ToolBatchExecutor}（读写屏障与并发上限
     * 由执行器负责，结果按调用序回填）。
     */
    List<AgentToolCall> executeParallel(List<ToolCall> calls, int iteration, String sessionId,
            String assistantMessageId, ErrorMessageRenderer errorRenderer) {
        int round = iteration + 1;
        TenantContextSnapshot tenant = TenantContextSnapshot.capture();
        return ToolBatchExecutor.execute(calls, round, tenant,
                (idx, call, inWorker) -> run(call, idx, iteration, round, sessionId,
                        assistantMessageId, inWorker ? null : tenant), errorRenderer);
    }

    /** 参数解析结果：{@code Ok} 可执行；{@code Failed} 已是可直接返回的失败调用。 */
    sealed interface ArgumentsOutcome {

        record Ok(Map<String, Object> args) implements ArgumentsOutcome {
        }

        record Failed(AgentToolCall call) implements ArgumentsOutcome {
        }
    }

    /** 一次可执行调用的不可变上下文（参数、目标身份与起表时刻）。 */
    private record PreparedCall(ToolCall tc, int index, int iteration, int round,
            String sessionId, String assistantMessageId, String toolTag,
            Map<String, Object> args, ToolCallTarget target, String executionName,
            Map<String, Object> executionArgs, Instant startTime) {
    }

    /** 一次执行的原始产物：结果、异常与耗时。 */
    private record ExecOutcome(ToolResult result, RuntimeException error, long durationMs) {
    }

    /** 构造「参数不可用」的失败调用（三处失败分支共用同一形状）。 */
    private static AgentToolCall failedCall(ToolCall tc, String rawJson, String errorMessage) {
        AgentToolCall c = new AgentToolCall();
        c.setId(tc.getId());
        c.setName(tc.getFunction().getName());
        Map<String, Object> rawArgs = new LinkedHashMap<>();
        rawArgs.put("_raw", rawJson);
        c.setArgs(rawArgs);
        c.setProviderMetadata(tc.getProviderMetadata());
        ToolResult r = new ToolResult();
        r.setSuccess(false);
        r.setError(errorMessage);
        c.setResult(r);
        return c;
    }

    /**
     * 解析工具参数；坏 JSON 走修复，修复后仍不可用或**被截断**则返回失败调用。
     *
     * <p>截断必须拒绝：补齐未终止的字符串/括号能让 payload 解析，但值是 provider 挤出的
     * 残缺值——执行会写半个文件或搜半个查询还报成功。这是无 finish reason 断流的保险带。</p>
     */
    private ArgumentsOutcome parseArguments(ToolCall tc, String argsStr, String toolTag) {
        try {
            return new ArgumentsOutcome.Ok(parseArgsMap(argsStr));
        } catch (Exception firstError) {
            JsonRepair.RepairResult repaired = JsonRepair.repairJsonDetail(argsStr);
            try {
                parseArgsMap(repaired.repaired());
            } catch (Exception ignored) {
                log.error("{} Failed to parse arguments (repair failed)", toolTag, firstError);
                return new ArgumentsOutcome.Failed(failedCall(tc, argsStr,
                        "Failed to parse tool arguments: " + firstError.getMessage()
                                + "\n\nIf the JSON looks cut off, the previous round likely hit the output "
                                + "token cap. Retry with complete JSON (required fields first) and a smaller "
                                + "payload.\n\n[Analyze the error above and try a different approach.]"));
            }
            if (repaired.truncated()) {
                log.warn("{} Arguments were cut off mid-emission ({} bytes); refusing to execute",
                        toolTag, argsStr == null ? 0 : argsStr.length());
                return new ArgumentsOutcome.Failed(failedCall(tc, argsStr, ActPhase.TRUNCATED_ARGUMENTS_ERROR));
            }
            log.warn("{} Repaired malformed JSON arguments", toolTag);
            // 首趟 model-context 扫不动坏 JSON：执行前解码修复后的 payload，
            // 同时保留 tc.ModelArguments 里的原始 provider 载荷。
            ToolCall decoded = new ToolCall();
            decoded.setId(tc.getId());
            decoded.setType(tc.getType());
            decoded.setModelArguments("");
            decoded.setFunction(new FunctionCall(tc.getFunction().getName(), repaired.repaired()));
            decoded.setProviderMetadata(tc.getProviderMetadata());
            runtime.modelContext().decodeToolCalls(List.of(decoded));
            tc.getFunction().setArguments(decoded.getFunction().getArguments());
            tc.setArgumentResolution(decoded.getArgumentResolution());
            tc.setUnresolvedHandles(decoded.getUnresolvedHandles());
            try {
                return new ArgumentsOutcome.Ok(parseArgsMap(tc.getFunction().getArguments()));
            } catch (Exception e) {
                return new ArgumentsOutcome.Failed(failedCall(tc, tc.getFunction().getArguments(),
                        "Failed to parse repaired tool arguments: " + e.getMessage()));
            }
        }
    }

    private AgentToolCall runToolCallInner(ToolCall tc, int i, int iteration,
            int round, String sessionId, String assistantMessageId) {
        log.info("[Agent][Round-{}][Tool {}] tenantId={}", round, tc.getFunction().getName(),
                TenantContext.currentTenantId());
        tc.setId(NormalizeToolCallId.normalize(tc.getId(), tc.getFunction().getName(), i));
        String toolTag = toolTag(round, tc, i);

        String argsStr = tc.getFunction().getArguments();
        ArgumentsOutcome outcome = parseArguments(tc, argsStr, toolTag);
        if (outcome instanceof ArgumentsOutcome.Failed failed) {
            return failed.call();
        }
        PreparedCall call = prepare(tc, i, iteration, round, sessionId, assistantMessageId,
                ((ArgumentsOutcome.Ok) outcome).args());
        log.debug("{} Args: {}", toolTag, tc.getFunction().getArguments());

        emitToolHint(call);
        Span span = startToolSpan(call);
        ExecOutcome exec = execute(call);
        AgentToolCall toolCall = assembleToolCall(call, exec);
        ToolSpanRecorder.finish(span, toolCall, exec.error(), exec.durationMs());
        logResult(call, toolCall, exec);
        return toolCall;
    }

    private static String toolTag(int round, ToolCall tc, int i) {
        String total = "?"; // 孤立时未知；调用方记批量大小
        return String.format("[Agent][Round-%d][Tool %s (%d/%s)]",
                round, tc.getFunction().getName(), i + 1, total);
    }

    /** 解析目标身份并固定本次执行名与参数。 */
    private PreparedCall prepare(ToolCall tc, int i, int iteration, int round,
            String sessionId, String assistantMessageId, Map<String, Object> args) {
        // provider 可见的代理调用保持完整；为活事件/持久展示/追踪解析独立的目标身份。
        ToolCallTarget target = resolveTarget(tc);
        String executionName = tc.getFunction().getName();
        Map<String, Object> executionArgs = args;
        if (target != null) {
            executionName = target.getName();
            executionArgs = target.getArgs();
        }
        return new PreparedCall(tc, i, iteration, round, sessionId, assistantMessageId,
                toolTag(round, tc, i), args, target, executionName, executionArgs, Instant.now());
    }

    private ToolCallTarget resolveTarget(ToolCall tc) {
        if (tc.getUnresolvedHandles() != null && !tc.getUnresolvedHandles().isEmpty()) {
            return null;
        }
        try {
            JsonNode raw = JSON.readTree(tc.getFunction().getArguments() == null ? "null"
                    : tc.getFunction().getArguments());
            return runtime.toolRegistry().mcpCallTarget(tc.getFunction().getName(), raw);
        } catch (Exception e) {
            return null;
        }
    }

    /** UI 进度提示事件。 */
    private void emitToolHint(PreparedCall call) {
        String toolHint = formatToolHint(call.executionName(), call.executionArgs());
        runtime.eventBus().emit(new Event(call.tc().getId() + "-tool-hint",
                EventType.EVENT_AGENT_TOOL_CALL, call.sessionId(),
                new AgentToolCallData(call.tc().getId(), call.executionName(),
                        call.executionArgs(), call.iteration(), toolHint), null, ""));
        log.info("[PIPELINE] stage=Agent action=tool_call_start iteration={} round={} tool={} tool_call_id={} tool_index={}/{}",
                call.iteration(), call.round(), call.executionName(), call.tc().getId(),
                call.index() + 1, "?");
    }

    /** 工具执行的 Langfuse 子 span（挂在顶层执行 span 与每轮 span 之下）。 */
    private Span startToolSpan(PreparedCall call) {
        return ToolSpanRecorder.start(new ToolSpanRecorder.Context(call.tc(), call.index() + 1,
                call.iteration(), call.round(), call.sessionId(), call.executionName(),
                call.executionArgs(), call.target()));
    }

    /** 执行一次工具调用；异常折成 {@link ExecOutcome#error()}，不在此处抛出。 */
    private ExecOutcome execute(PreparedCall call) {
        ToolCall tc = call.tc();
        Duration execTimeout = AgentConsts.toolExecutionTimeout(tc.getFunction().getName(),
                tc.getFunction().getArguments());
        // 取消语义（不带每工具超时的父取消源）：approvalCancellation=null
        // 时回落外层取消源；人工审批长等待经 ApprovalBridge 桥接，不受工具超时限制。
        ToolExecContext toolExecCtx = new ToolExecContext(call.sessionId(),
                call.assistantMessageId(), "", tc.getId(),
                TenantContext.currentPrincipal() == null ? ""
                        : TenantContext.currentPrincipal().id(),
                runtime.eventBus(), null, execTimeout.toMillis());

        ToolResult result = null;
        RuntimeException execError = null;
        if (tc.getUnresolvedHandles() != null && !tc.getUnresolvedHandles().isEmpty()) {
            // 临时句柄不是应用身份：幻觉/过期的 cN/dN/bN/wN/iN/res:// 令牌不能到
            // 持久层、外部服务或路由判定。
            execError = new AgentEngineException(
                    "tool arguments contain unresolved model handles: " + tc.getUnresolvedHandles()
                            + ". Use only handles present in the current conversation; handle numbers are"
                            + " re-assigned every turn, so re-read the latest tool results and retry.");
        } else {
            try {
                JsonNode raw = JSON.readTree(tc.getFunction().getArguments() == null ? "null"
                        : tc.getFunction().getArguments());
                result = runtime.toolRegistry().executeTool(runtime.cancellation(), toolExecCtx,
                        tc.getFunction().getName(), raw);
            } catch (JsonProcessingException e) {
                execError = new AgentEngineException(e.getMessage());
            } catch (RuntimeException e) {
                execError = e;
            }
        }
        long duration = Duration.between(call.startTime(), Instant.now()).toMillis();
        return new ExecOutcome(result, execError, duration);
    }

    /** 把执行产物装成领域工具调用；错误文本带业务码前缀（SSE 终止帧口径）。 */
    private AgentToolCall assembleToolCall(PreparedCall call, ExecOutcome exec) {
        ToolCall tc = call.tc();
        AgentToolCall toolCall = new AgentToolCall();
        toolCall.setTarget(call.target());
        toolCall.setId(tc.getId());
        toolCall.setName(tc.getFunction().getName());
        toolCall.setArgs(call.args());
        toolCall.setResult(exec.result());
        toolCall.setDuration(exec.durationMs());
        toolCall.setProviderMetadata(tc.getProviderMetadata());

        if (exec.error() != null) {
            // 错误文本要**带着 `error code: N, error message: ` 前缀**（BizException.wireText）。
            // 取 getMessage() 会把前缀丢掉，SSE 终止错误帧的 content 就与既有线格式不一致。
            String execText = runtime.wireText(exec.error());
            log.error("{} Failed in {}ms: {}", call.toolTag(), exec.durationMs(), execText);
            ToolResult r = new ToolResult();
            r.setSuccess(false);
            r.setError(execText);
            toolCall.setResult(r);
        } else {
            boolean success = toolCall.getResult() != null && toolCall.getResult().isSuccess();
            int outputLen = toolCall.getResult() == null ? 0 : toolCall.getResult().getOutput().length();
            log.info("{} Completed in {}ms: success={}, output={} chars", call.toolTag(),
                    exec.durationMs(), success, outputLen);
        }
        return toolCall;
    }

    /** Pipeline 监控事件（日志）与输出预览。 */
    private static void logResult(PreparedCall call, AgentToolCall toolCall, ExecOutcome exec) {
        boolean toolSuccess = toolCall.getResult() != null && toolCall.getResult().isSuccess();
        String pipelineError = toolCall.getResult() == null ? "" : toolCall.getResult().getError();
        if (exec.error() != null) {
            log.error("[PIPELINE] stage=Agent action=tool_call_result iteration={} round={} tool={} tool_call_id={} duration_ms={} success={} error=\"{}\"",
                    call.iteration(), call.round(), call.executionName(), call.tc().getId(),
                    exec.durationMs(), toolSuccess, pipelineError);
        } else if (toolSuccess) {
            log.info("[PIPELINE] stage=Agent action=tool_call_result iteration={} round={} tool={} tool_call_id={} duration_ms={} success={}",
                    call.iteration(), call.round(), call.executionName(), call.tc().getId(),
                    exec.durationMs(), toolSuccess);
        } else {
            log.warn("[PIPELINE] stage=Agent action=tool_call_result iteration={} round={} tool={} tool_call_id={} duration_ms={} success={} error=\"{}\"",
                    call.iteration(), call.round(), call.executionName(), call.tc().getId(),
                    exec.durationMs(), toolSuccess, pipelineError);
        }

        if (toolCall.getResult() != null && !toolCall.getResult().getOutput().isEmpty()) {
            String preview = toolCall.getResult().getOutput();
            if (preview.length() > 500) {
                preview = preview.substring(0, 500) + "... (truncated)";
            }
            log.debug("{} Output preview:\n{}", call.toolTag(), preview);
        }
        if (toolCall.getResult() != null && !toolCall.getResult().getError().isEmpty()) {
            log.debug("{} Tool error: {}", call.toolTag(), toolCall.getResult().getError());
        }
    }

    /** 解析参数 JSON；"null" 输入 → null map。 */
    private static Map<String, Object> parseArgsMap(String argsStr) throws Exception {
        return JSON.readValue(argsStr == null ? "null" : argsStr,
                JSON.getTypeFactory().constructMapType(LinkedHashMap.class, String.class, Object.class));
    }
}
