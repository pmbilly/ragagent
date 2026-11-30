package com.ragagent.agentengine.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.ragagent.agentengine.api.AgentTool;
import com.ragagent.agentengine.api.Cleanable;
import com.ragagent.agentengine.api.McpCatalogGuardedTool;
import com.ragagent.agentengine.api.McpToolingGateway;
import com.ragagent.agentengine.api.ToolCallTarget;
import com.ragagent.agentengine.api.ToolCancellation;
import com.ragagent.agentengine.api.ToolExecContext;
import com.ragagent.agentengine.api.ToolOutput;
import com.ragagent.agentengine.api.ToolRegistryPort;
import com.ragagent.framework.error.ErrorMessageRenderer;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.jsonbind.ToolJson;
import com.ragagent.modelruntime.api.ChatMessage;
import com.ragagent.modelruntime.api.FunctionDef;
import com.ragagent.modelruntime.api.ToolDefinitions;
import com.ragagent.modelruntime.api.ToolResult;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 工具注册表。
 *
 * <p><b>first-wins 注册</b>：同名工具重复注册时保留先到者（GHSA-67q9-58vj-32qx——
 * 防止借名字冲突劫持工具执行），后到者被拒并记 warn。</p>
 *
 * <p><b>排序决定字节稳定</b>：listTools / getFunctionDefinitions 都按工具名排序——
 * 不排序则每次请求发给 LLM 的工具块都会重排，
 * 按"字节级前缀匹配"做提示词缓存的 provider（如 Qwen 显式缓存）会全部失手。</p>
 *
 * <p><b>deferred 注册</b>：registerDeferredTool 保留执行能力但不把完整定义发给模型
 * （getModelFunctionDefinitions 会滤掉）；注册在执行前已完成，所以按名执行不受影响。</p>
 *
 * <p>错误通道约定：工具不存在/取消/工具抛错都折叠为返回 {@link ToolResult}——
 * {@code getError()} 已置好文案。取消探测走
 * {@link ToolCancellation}，元数据走 {@link ToolExecContext}。</p>
 */
public class ToolRegistry {

    private static final Logger log = LoggerFactory.getLogger(ToolRegistry.class);

    private final Map<String, AgentTool> tools = new HashMap<>();
    private final Map<String, Boolean> deferred = new HashMap<>();
    /** MCP 编排端口（逻辑在 MCP 适配层，装配期注入）。 */
    private McpToolingGateway mcpTooling;
    /** 工具输出上限（字符数）；0 = 用 {@code ToolOutput.DEFAULT_MAX_TOOL_OUTPUT}。 */
    private int maxToolOutputSize;
    /** 内部诊断渲染器（装配期注入；缺省时退回静态 wireText）。 */
    private ErrorMessageRenderer errorRenderer;

    /** 内部诊断渲染器（可选；不注入时沿用静态 {@code wireText} 口径）。 */
    public void setErrorRenderer(ErrorMessageRenderer errorRenderer) {
        this.errorRenderer = errorRenderer;
    }

    /** 设置工具输出最大字符数；≤0 时用 {@code ToolOutput.DEFAULT_MAX_TOOL_OUTPUT}。 */
    public void setMaxToolOutputSize(int maxChars) {
        this.maxToolOutputSize = maxChars;
    }

    /** 生效的输出上限。 */
    private int effectiveMaxToolOutput() {
        return maxToolOutputSize > 0 ? maxToolOutputSize : ToolOutput.DEFAULT_MAX_TOOL_OUTPUT;
    }

    /**
     * 注册工具（first-wins：同名已注册时保留先到者）。
     */
    public synchronized void registerTool(AgentTool tool) {
        registerTool(tool, false);
    }

    /**
     * 注册"延迟暴露"工具：保留执行能力但不把完整定义发给模型；注册在执行前已完成。
     */
    public synchronized void registerDeferredTool(AgentTool tool) {
        registerTool(tool, true);
    }

    private synchronized void registerTool(AgentTool tool, boolean deferredFlag) {
        String name = tool.getName();
        if (tools.containsKey(name)) {
            log.warn("[ToolRegistry] Duplicate tool registration rejected: {} (first-wins policy)", name);
            return;
        }
        tools.put(name, tool);
        deferred.put(name, deferredFlag);
    }

    /**
     * 按名取工具；不存在抛 {@link ToolNotFoundException}（message = "tool not found: %s"）。
     */
    public synchronized AgentTool getTool(String name) {
        AgentTool tool = tools.get(name);
        if (tool == null) {
            throw new ToolNotFoundException("tool not found: " + name);
        }
        return tool;
    }

    /** 工具不存在（message 固定 "tool not found: %s"）。 */
    public static class ToolNotFoundException extends RuntimeException {
        public ToolNotFoundException(String message) {
            super(message);
        }
    }

    /** 已注册工具名，按字母序。 */
    public synchronized List<String> listTools() {
        SortedMap<String, AgentTool> sorted = new TreeMap<>(tools);
        return new ArrayList<>(sorted.keySet());
    }

    /** 全部已注册工具的函数定义，按名排序后发给 LLM。 */
    public synchronized List<FunctionDef> getFunctionDefinitions() {
        return functionDefinitions(false);
    }

    /** 面向模型的稳定投影：滤掉 deferred 注册的工具。 */
    public synchronized List<FunctionDef> getModelFunctionDefinitions() {
        return functionDefinitions(true);
    }

    private synchronized List<FunctionDef> functionDefinitions(boolean modelOnly) {
        SortedMap<String, AgentTool> sorted = new TreeMap<>(tools);
        List<FunctionDef> definitions = new ArrayList<>(sorted.size());
        for (Map.Entry<String, AgentTool> e : sorted.entrySet()) {
            if (modelOnly && Boolean.TRUE.equals(deferred.get(e.getKey()))) {
                continue;
            }
            AgentTool tool = e.getValue();
            definitions.add(new FunctionDef(tool.getName(), tool.getDescription(),
                    JsonMappers.toJsonNode(tool.getParameters())));
        }
        return definitions;
    }

    /**
     * 按名执行工具：取消检查 → 取工具 → 已下线工具重定向 →
     * MCP 目录守卫（鉴权先于 schema 校验）→ {@link #execute}。
     */
    public ToolResult executeTool(ToolCancellation cancellation, ToolExecContext meta, String name, JsonNode args) {
        ToolCancellation cancel = cancellation != null ? cancellation : ToolCancellation.LIVE;
        String cancelErr = cancel.cancellationError();
        if (cancelErr != null) {
            ToolResult r = new ToolResult();
            r.setSuccess(false);
            r.setError(cancelErr);
            return r;
        }
        ToolExecutionPipeline.logExecution("execute_start", meta, Map.of("tool", name, "args", String.valueOf(args)));
        AgentTool tool;
        try {
            tool = getTool(name);
        } catch (ToolNotFoundException e) {
            String replacement = ToolDefinitions.retiredToolReplacement(name);
            if (!replacement.isEmpty()) {
                ToolExecutionPipeline.logExecution("retired_tool", meta, Map.of("tool", name, "error", replacement));
                ToolResult r = new ToolResult();
                r.setSuccess(false);
                r.setError(replacement);
                return r;
            }
            ToolExecutionPipeline.logExecution("execute_failed", meta, Map.of("tool", name, "error", e.getMessage()));
            ToolResult r = new ToolResult();
            r.setSuccess(false);
            r.setError(e.getMessage());
            return r;
        }

        if (tool instanceof McpCatalogGuardedTool guarded) {
            // 鉴权先于 schema 校验：连参数错误的 details 都不能暴露其他引擎主体的注册工具定义。
            String authErr = guarded.authorizeCatalog();
            if (authErr != null) {
                return mcpDiscoveryFailure(authErr, "unavailable");
            }
        }
        return execute(cancel, meta, tool, args);
    }

    /** 直连执行（无取消源、无元数据）的便捷重载。 */
    public ToolResult executeTool(String name, JsonNode args) {
        return executeTool(ToolCancellation.LIVE, null, name, args);
    }

    /** 薄委托：执行管线见 {@link ToolExecutionPipeline#execute}。 */
    private ToolResult execute(ToolCancellation cancel, ToolExecContext meta, AgentTool tool,
            JsonNode args) {
        return ToolExecutionPipeline.execute(cancel, meta, tool, args,
                effectiveMaxToolOutput(), errorRenderer);
    }

    /** MCP 目录不可用的统一失败形态。 */
    static ToolResult mcpDiscoveryFailure(String err, String status) {
        ToolResult r = new ToolResult();
        r.setSuccess(false);
        r.setError(err);
        Map<String, Object> data = new HashMap<>();
        data.put("status", status);
        r.setData(data);
        return r;
    }

    /**
     * 会话收尾时释放实现了 {@link Cleanable} 的工具资源（map 迭代序无所谓，
     * 各工具清理互不依赖）。
     */
    public synchronized void cleanup() {
        for (Map.Entry<String, AgentTool> e : tools.entrySet()) {
            if (e.getValue() instanceof Cleanable cleanable) {
                log.info("[ToolRegistry] Cleaning up tool: {}", e.getKey());
                cleanable.cleanup();
            }
        }
    }

    // MCP 编排端口（逻辑在 MCP 适配层 McpTooling，装配期注入）

    /** 注入 MCP 编排端口（未接线时所有 MCP 调用为空操作 / null）。 */
    public void setMcpTooling(McpToolingGateway gateway) {
        this.mcpTooling = gateway;
    }

    /**
     * 注册表端口：MCP 适配层注册/摘除工具与共享执行管线的唯一通道。
     * 实现是包内顶层类（{@link ToolRegistryPortImpl}），注册表的包内封装不被打开。
     */
    public ToolRegistryPort port() {
        return registryPort;
    }

    /** 目录是否已 Prepare 过（转发）。 */
    public boolean isMcpPrepared() {
        McpToolingGateway gateway = mcpTooling;
        return gateway != null && gateway.isPrepared();
    }

    /** 完整暴露是否开启（转发）。 */
    public boolean isMcpDirect() {
        McpToolingGateway gateway = mcpTooling;
        return gateway != null && gateway.isDirect();
    }

    /** 目录解析后的共享执行管线入口。 */
    ToolResult executeInternal(ToolCancellation cancellation, ToolExecContext meta, AgentTool tool, JsonNode args) {
        return execute(cancellation, meta, tool, args);
    }

    /** 预先广告来源，describe 之后才加载完整函数（转发 MCP 编排；未接线忽略）。 */
    public void prepareMcpTools() {
        McpToolingGateway gateway = mcpTooling;
        if (gateway != null) {
            gateway.prepare(false);
        }
    }

    /** 完整暴露的兼容路径。 */
    public void prepareMcpToolsDirect() {
        McpToolingGateway gateway = mcpTooling;
        if (gateway != null) {
            gateway.prepare(true);
        }
    }

    /** 在模型请求之间发布就绪定义（转发 MCP 编排）。 */
    public void refreshMcpTools() {
        McpToolingGateway gateway = mcpTooling;
        if (gateway != null) {
            gateway.refresh();
        }
    }

    /** 把本会话已 describe 或调用过的工具重新发布（转发 MCP 编排）。 */
    public void rememberMcpHistory(List<ChatMessage> messages) {
        McpToolingGateway gateway = mcpTooling;
        if (gateway != null) {
            gateway.rememberHistory(messages);
        }
    }


    /** 展示层的调用目标解析（转发 MCP 编排；未接线返回 null）。 */
    public ToolCallTarget mcpCallTarget(String name, JsonNode raw) {
        McpToolingGateway gateway = mcpTooling;
        return gateway == null ? null : gateway.callTarget(name, raw);
    }


    /** 双引号字符串形态（registry 侧 MCP 文案需要，标准 Jackson 转义，经 {@link ToolJson#quoted}）。 */
    static String quotedGo(String s) {
        return ToolJson.quoted(s);
    }


    /** 注册表端口的包内实现（抽为同包顶层类，见 {@link ToolRegistryPortImpl}）。 */
    private final ToolRegistryPort registryPort = new ToolRegistryPortImpl(this);

    // ── 端口实现用的包内访问器（锁口径与此前匿名实现逐字一致：实例锁）──────────

    AgentTool toolOrNull(String name) {
        synchronized (this) {
            return tools.get(name);
        }
    }

    List<AgentTool> toolsSnapshot() {
        synchronized (this) {
            return new ArrayList<>(tools.values());
        }
    }

    void removeBoth(String name) {
        synchronized (this) {
            tools.remove(name);
            deferred.remove(name);
        }
    }

    void putDeferred(String name, boolean deferredFlag) {
        synchronized (this) {
            deferred.put(name, deferredFlag);
        }
    }

}
