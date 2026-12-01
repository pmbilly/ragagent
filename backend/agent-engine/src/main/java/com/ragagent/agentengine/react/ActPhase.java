package com.ragagent.agentengine.react;

import static com.ragagent.agentengine.tool.ToolCallFormatting.*;

import com.ragagent.agentengine.api.AgentActionData;
import com.ragagent.agentengine.api.AgentStep;
import com.ragagent.agentengine.api.AgentToolCall;
import com.ragagent.agentengine.api.AgentToolResultData;
import com.ragagent.agentengine.api.ToolCancellation;
import com.ragagent.agentengine.tool.ToolRegistry;
import com.ragagent.agentengine.tool.runtime.NormalizeToolCallId;
import com.ragagent.framework.event.Event;
import com.ragagent.framework.event.EventBusInterface;
import com.ragagent.framework.event.EventType;
import com.ragagent.framework.tenant.TenantContextSnapshot;
import com.ragagent.modelruntime.api.ChatResponse;
import com.ragagent.modelruntime.api.ModelContext;
import com.ragagent.modelruntime.api.ToolCall;
import com.ragagent.modelruntime.api.ToolResult;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * ReAct「Act」段的协作者：工具调用编排——串行/并行执行、截断参数拒执、
 * 工具结果事件与持久化清洗、Langfuse 工具 span，以及工具结果图片的 VLM 描述。
 *
 * <p>持有 {@link AgentEngine} 回引以访问引擎字段；本类不得独立实例化。</p>
 */
final class ActPhase {

    private static final Logger log = LoggerFactory.getLogger(ActPhase.class);

    /** 拒执行截断参数的模型可见文案。 */
    static final String TRUNCATED_ARGUMENTS_ERROR = "Tool call was not executed: the model output was cut off "
            + "before the arguments finished, so they are incomplete rather than wrong. "
            + "Re-issue the call with a complete JSON object. If the payload is large, "
            + "split it across several smaller calls.";

    /** 图片描述提示词（工具结果图片的 VLM 分析）。 */
    static final String TOOL_IMAGE_ANALYSIS_PROMPT = "Describe the content of this image in detail. ";

    private final AgentEngine engine;
    private final ToolCallDispatcher dispatcher;

    ActPhase(AgentEngine engine) {
        this.engine = engine;
        this.dispatcher = new ToolCallDispatcher(new ToolCallDispatcher.Runtime() {
            @Override
            public ToolRegistry toolRegistry() {
                return engine.toolRegistry;
            }

            @Override
            public EventBusInterface eventBus() {
                return engine.eventBus;
            }

            @Override
            public ToolCancellation cancellation() {
                return engine::pollCancellation;
            }

            @Override
            public String wireText(Throwable error) {
                return engine.wireText(error);
            }

            @Override
            public ModelContext modelContext() {
                return engine.modelContext;
            }
        });
    }

    /** 补全预算切断响应时，把每个工具调用记为参数不可执行的失败结果。 */
    private void failTruncatedToolCalls(ChatResponse response, AgentStep step, int iteration,
            String sessionId) {
        List<ToolCall> calls = response.getToolCalls();
        for (int i = 0; i < calls.size(); i++) {
            ToolCall tc = calls.get(i);
            AgentToolCall toolCall = new AgentToolCall();
            toolCall.setId(NormalizeToolCallId.normalize(tc.getId(), tc.getFunction().getName(), i));
            toolCall.setName(tc.getFunction().getName());
            Map<String, Object> rawArgs = new LinkedHashMap<>();
            rawArgs.put("_raw", tc.getFunction().getArguments());
            toolCall.setArgs(rawArgs);
            toolCall.setProviderMetadata(tc.getProviderMetadata());
            ToolResult r = new ToolResult();
            r.setSuccess(false);
            r.setError(TRUNCATED_ARGUMENTS_ERROR);
            toolCall.setResult(r);
            step.getToolCalls().add(toolCall);
            emitToolOutcome(toolCall, iteration, sessionId);
        }
    }

    /**
     * 并发执行（读并行、写屏障、并发上限 8、中断取消+等齐——语义都在 {@link ToolBatchExecutor}）。
     * 租户/主体在引擎线程解析成显式值传入虚拟线程——不共享 ThreadLocal。
     */
    private void executeToolCallsParallel(ChatResponse response, AgentStep step, int iteration,
            String sessionId, String assistantMessageId) {
        // 结果按调用序返回（乱序完成也稳定回填）；身份快照与屏障语义在 dispatcher 内。
        List<AgentToolCall> results = dispatcher.executeParallel(response.getToolCalls(), iteration,
                sessionId, assistantMessageId, engine.errorRenderer());

        for (AgentToolCall toolCall : results) {
            step.getToolCalls().add(toolCall);
            emitToolOutcome(toolCall, iteration, sessionId);
        }
    }

    /** 一个完成工具调用的结果/动作事件（所有路径共用）。 */
    private void emitToolOutcome(AgentToolCall toolCall, int iteration, String sessionId) {
        ToolResult result = toolCall.getResult();
        if (result == null) {
            result = new ToolResult();
            result.setSuccess(false);
            result.setError("no result");
        }

        engine.eventBus.emit(new Event(toolCall.getId() + "-tool-result",
                EventType.EVENT_AGENT_TOOL_RESULT, sessionId,
                new AgentToolResultData(toolCall.getId(), toolCall.getExecutionName(),
                        result.getOutput(), result.getError(), result.isSuccess(),
                        toolCall.getDuration(), iteration,
                        deepSortedMap(sanitizeToolDataForPersist(toolCall.getName(),
                                result.getData()))),
                null, ""));

        engine.eventBus.emit(new Event(toolCall.getId() + "-tool-exec",
                EventType.EVENT_AGENT_TOOL, sessionId,
                new AgentActionData(iteration, toolCall.getExecutionName(),
                        deepSortedMap(toolCall.getExecutionArgs()), result.getOutput(),
                        result.isSuccess(), result.getError(), toolCall.getDuration()),
                null, ""));
    }

    private void executeSingleToolCall(ToolCall tc, int i, AgentStep step,
            int iteration, int round, String sessionId, String assistantMessageId) {
        AgentToolCall toolCall = runToolCall(tc, i, iteration, round, sessionId, assistantMessageId, null);
        step.getToolCalls().add(toolCall);
        emitToolOutcome(toolCall, iteration, sessionId);
    }

    /**
     * 单个工具调用：参数解析、执行、日志。可从多线程调用；
     * tenant 为 null 时用当前线程上下文（顺序路径）。
     */
    AgentToolCall runToolCall(ToolCall tc, int i, int iteration, int round,
            String sessionId, String assistantMessageId, TenantContextSnapshot tenant) {
        return dispatcher.run(tc, i, iteration, round, sessionId, assistantMessageId, tenant);
    }


    /** 工具调用分发：补全截断拒执，否则按配置并行/串行执行。 */
    void executeToolCalls(ChatResponse response, AgentStep step, int iteration,
            String sessionId, String assistantMessageId) {
        if (response.getToolCalls() == null || response.getToolCalls().isEmpty()) {
            return;
        }
        int round = iteration + 1;
        int n = response.getToolCalls().size();

        // 补全预算从中间切断响应 → 每个调用的参数都可能不完整。执行比失败更糟：
        // 截断的 write_sandbox_file 会写半个文件还报成功。
        if (AgentEngine.isLengthFinishReason(response.getFinishReason())) {
            log.warn("[Agent][Round-{}] Response hit the completion-token cap (finish={}); refusing {} tool call(s) with possibly truncated arguments",
                    round, response.getFinishReason(), n);
            failTruncatedToolCalls(response, step, iteration, sessionId);
            return;
        }

        log.info("[Agent][Round-{}] Executing {} tool call(s)", round, n);

        if (engine.config.isParallelToolCalls() && n >= 2) {
            executeToolCallsParallel(response, step, iteration, sessionId, assistantMessageId);
            return;
        }
        for (int i = 0; i < n; i++) {
            executeSingleToolCall(response.getToolCalls().get(i), i, step, iteration, round,
                    sessionId, assistantMessageId);
        }
    }
}
