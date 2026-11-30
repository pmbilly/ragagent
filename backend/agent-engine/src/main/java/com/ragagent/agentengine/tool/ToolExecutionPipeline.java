package com.ragagent.agentengine.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.agentengine.api.AgentTool;
import com.ragagent.agentengine.api.ToolCancellation;
import com.ragagent.agentengine.api.ToolExecContext;
import com.ragagent.agentengine.api.ToolOutput;
import com.ragagent.agentengine.api.ToolRequest;
import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.modelruntime.api.ToolDefinitions;
import com.ragagent.modelruntime.api.ToolResult;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 工具执行管线：取消探测、参数矫正/校验、执行、输出截断与结构化日志。
 */
final class ToolExecutionPipeline {

    private static final Logger log = LoggerFactory.getLogger(ToolExecutionPipeline.class);

    private ToolExecutionPipeline() {
    }

    // ── 校验失败的追加提示（文本属于各工具文件，registry 拼接点先就位） ──
    static final String WRITE_SANDBOX_MISSING_FIELD_HINT =
            "\nIf the previous call was truncated, retry with a complete JSON object: "
                    + "put `path` first (e.g. /workspace/output/script.py), then `content`. Split large files.";
    static final String EDIT_SANDBOX_MISSING_FIELD_HINT =
            "\nIf the previous call was truncated, retry with a complete JSON object: "
                    + "put `path` first, then `edits` as an array of {old_string, new_string}. "
                    + "Do not send the whole file — this tool replaces snippets.";

    /**
     * 直连调用与目录解析的 MCP 调用共用的执行管线。
     * 代理必须对目标 schema 做校验并保留原结果——不能只校验外层参数或绕过执行管线。
     */
    static ToolResult execute(ToolCancellation cancel, ToolExecContext meta, AgentTool tool,
            JsonNode args, int maxToolOutput, ErrorMessageRenderer errorRenderer) {
        String cancelErr = cancel.cancellationError();
        if (cancelErr != null) {
            ToolResult r = new ToolResult();
            r.setSuccess(false);
            r.setError(cancelErr);
            return r;
        }
        String name = tool.getName();
        // 执行前先按 schema 做参数矫正——处理 "true" 代替 true 之类的常见 LLM 怪癖。
        JsonNode castArgs = ParamCaster.castParams(args, JsonMappers.toJsonNode(tool.getParameters()));

        // 执行前按 JSON Schema 校验参数——尽早拦截，省掉一次白费的工具执行 + LLM 回合。
        List<ParamValidator.ValidationError> validationErrs;
        if (tool instanceof ArgumentValidator validator) {
            String errText = validator.validateArguments(castArgs);
            validationErrs = errText != null
                    ? List.of(new ParamValidator.ValidationError("", errText))
                    : List.of();
        } else {
            validationErrs = ParamValidator.validateParams(castArgs, JsonMappers.toJsonNode(tool.getParameters()));
        }
        if (!validationErrs.isEmpty()) {
            String errMsg = ParamValidator.formatValidationErrors(validationErrs);
            if (ToolDefinitions.TOOL_CALL_MCP_TOOL.equals(name)) {
                errMsg += ToolDefinitions.MCP_CALL_ARGUMENTS_HINT;
            }
            if (ToolDefinitions.TOOL_WRITE_SANDBOX_FILE.equals(name)) {
                errMsg += WRITE_SANDBOX_MISSING_FIELD_HINT;
            }
            if (ToolDefinitions.TOOL_EDIT_SANDBOX_FILE.equals(name)) {
                errMsg += EDIT_SANDBOX_MISSING_FIELD_HINT;
            }
            logExecution("validation_failed", meta, Map.of("tool", name, "errors", errMsg));
            ToolResult r = new ToolResult();
            r.setSuccess(false);
            r.setError(errMsg);
            return r;
        }

        // 把上限发布出去，让有预算意识的工具自己裁剪批量结果；下面的截断只是其余工具的兜底。
        int maxOutput = maxToolOutput;
        if (tool instanceof OutputLimitProvider provider) {
            int toolLimit = provider.outputLimitChars(castArgs);
            if (toolLimit > maxOutput) {
                maxOutput = toolLimit;
            }
        }
        ToolResult result;
        try {
            result = tool.execute(new ToolRequest(JsonMappers.toJavaValue(castArgs), meta, cancel, maxOutput));
        } catch (RuntimeException e) {
            // 工具抛了运行时异常时折进 error 文案：
            // BizException（AppError）要带 `error code: N, error message: `
            // 前缀；裸 getMessage() 会丢前缀（见 known-issues/09 第三节）。
            String text = ErrorTexts.wireText(e, errorRenderer);
            ToolResult r = new ToolResult();
            r.setSuccess(false);
            r.setError(text.isEmpty() ? "tool returned no result" : text);
            logExecution("execute_done", meta, Map.of("tool", name, "args", String.valueOf(castArgs),
                    "error", text), true);
            return r;
        }
        if (result == null) {
            result = new ToolResult();
            result.setSuccess(false);
            result.setError("tool returned no result");
        }

        // 截断超限的工具输出，防止上下文窗口被灌爆。上限按码点数计（与
        // ToolOutput.truncateToolOutput 一致）；这里若按字节比较，CJK 输出实际等于没封顶。
        if (result.getOutput() != null
                && result.getOutput().codePointCount(0, result.getOutput().length()) > maxOutput) {
            result.setOutput(ToolOutput.truncateToolOutput(result.getOutput(), maxOutput));
        }
        if (result.getError() != null
                && result.getError().codePointCount(0, result.getError().length()) > maxOutput) {
            result.setError(ToolOutput.truncateToolOutput(result.getError(), maxOutput));
        }

        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("tool", name);
        fields.put("args", String.valueOf(castArgs));
        fields.put("success", String.valueOf(result.isSuccess()));
        if (result.getError() != null && !result.getError().isEmpty()) {
            fields.put("error", result.getError());
        }
        boolean isError = false;
        logExecution("execute_done", meta, fields, isError);

        return result;
    }


    static void logExecution(String stage, ToolExecContext meta, Map<String, String> fields) {
        logExecution(stage, meta, fields, "execute_failed".equals(stage) || "validation_failed".equals(stage));
    }

    static void logExecution(String stage, ToolExecContext meta, Map<?, ?> fields, boolean warn) {
        if (!log.isInfoEnabled()) {
            return;
        }
        String session = meta != null ? meta.sessionId() : "";
        if (warn) {
            log.warn("[AgentTool] {} session={} {}", stage, session, fields);
        } else {
            log.info("[AgentTool] {} session={} {}", stage, session, fields);
        }
    }
}
