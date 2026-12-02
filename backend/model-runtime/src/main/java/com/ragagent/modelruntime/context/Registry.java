package com.ragagent.modelruntime.context;

import com.ragagent.modelruntime.api.ChatMessage;
import com.ragagent.modelruntime.api.ChatResponse;
import com.ragagent.modelruntime.api.ChatTool;
import com.ragagent.modelruntime.api.ModelContext;
import com.ragagent.modelruntime.api.SearchResult;
import com.ragagent.modelruntime.api.ToolCall;
import com.ragagent.modelruntime.api.ToolResult;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * 请求局部模型句柄的唯一边界。
 *
 * <p>边界是刻意的：</p>
 * <ul>
 *   <li>UUID、wiki slug、URL、resource:// 句柄是持久身份。</li>
 *   <li>cN/dN/bN/wN/iN/res://NNNN/ref-N 是临时模型句柄。</li>
 *   <li>临时句柄绝不持久化，也绝不在其 registry 之外被接受。</li>
 *   <li>每个模型响应在工具、存储或 UI 消费之前先解码。</li>
 * </ul>
 *
 * <p>持久资源引用先于 source 标识编码。这个顺序是刻意私有的：
 * summary/&lt;knowledge-id&gt; wiki slug 必须先整体变成 resource 类句柄，
 * 内嵌的 document ID 才能被压缩成 dN。调用方无法意外颠倒两个编解码器。</p>
 *
 * <p>JSON 字节语义：需要保原始字节的路径（MCP envelope、
 * 路由 enum、目录行）用 RawJson 扫描器保原始字节、按键序重组；走值级处理的
 * 路径（值级处理），数字按 double 语义经 ToolJson 重编。</p>
 */
public final class Registry implements ModelContext {

    public static final String ARGUMENT_RESOLUTION_UNCHANGED = "unchanged";
    public static final String ARGUMENT_RESOLUTION_RESOLVED = "resolved";
    public static final String ARGUMENT_RESOLUTION_PARTIALLY_RESOLVED = "partially_resolved";
    public static final String ARGUMENT_RESOLUTION_UNRESOLVED = "unresolved";

    static final String RESOURCE_HANDLE_PROTOCOL_PROMPT = "\n\n## Resource handle protocol (system-owned)\n"
            + "- res://NNNN and iN are request-local handles; copy them exactly. Never reuse or invent a handle not supplied in this request.\n"
            + "- When a retrieved document carries a `<media>` block, please cite that media: output "
            + "`![poster](<poster>)` and `[play video](<play>)` (or `[play audio](<play>)`) with the values "
            + "copied exactly; never invent media links.";

    final SourceRegistry sources;
    final ResourceRegistry resources;
    final HandleTable issues;
    final McpHandleCodec mcp;
    final McpSourceCandidates mcpSources;

    /** 为一次模型请求 / Agent 执行创建 registry。 */
    public Registry(boolean citationsEnabled) {
        this.sources = new SourceRegistry(citationsEnabled);
        this.resources = new ResourceRegistry();
        this.issues = new HandleTable("i", 0, 1);
        this.mcp = new McpHandleCodec();
        this.mcpSources = new McpSourceCandidates(sources);
    }

    SourceRegistry sources() {
        return sources;
    }

    /** 系统私有的模型句柄与引用协议（字节即契约）。 */
    public String protocolPrompt() {
        return sources.protocolPrompt() + RESOURCE_HANDLE_PROTOCOL_PROMPT
                + "\nMCP uses msN server IDs and mtN tool references; copy them exactly; never invent them.\n";
    }

    /**
     * 返回带全部临时句柄、按唯一安全顺序编码的模型面消息副本。
     */
    public List<ChatMessage> encodeMessages(List<ChatMessage> messages) {
        if (messages == null) {
            return messages;
        }
        messages = resources.encodeMessages(messages);
        // 在编码任何 assistant 调用之前，先从全部回放结果注册工具私有 ID。
        // 扫描刻意与顺序无关，匹配 source 编解码的两遍回放行为
        for (ChatMessage m : messages) {
            if ("system".equals(m.getRole()) || "user".equals(m.getRole())) {
                m.setContent(mcp.encodeRoutingText(m.getContent()));
            }
            if ("tool".equals(m.getRole())) {
                m.setContent(encodeToolPrivateResult(m.getName(), m.getContent()));
            }
        }
        List<ChatMessage> out = sources.encodeMessagesWithPolicies(messages, ToolPolicy::sourceArgumentAllowed, ToolPolicy::sourceOutputAllowed);
        for (ChatMessage m : out) {
            if (m.getToolCalls() == null || m.getToolCalls().isEmpty()) {
                continue;
            }
            List<ToolCall> calls = new ArrayList<>(m.getToolCalls());
            m.setToolCalls(calls);
            for (ToolCall call : calls) {
                ToolPolicy.encodeReplayedToolPolicies(this, call);
            }
        }
        return out;
    }

    /** 还原工具调用参数里的全部临时句柄。 */
    public void decodeToolCalls(List<ToolCall> toolCalls) {
        if (toolCalls == null) {
            return;
        }
        for (ToolCall call : toolCalls) {
            if (call.getModelArguments() == null || call.getModelArguments().isEmpty()) {
                call.setModelArguments(call.getFunction().getArguments());
            }
        }
        ToolPolicy.normalizeWebFetchItems(toolCalls);
        ToolPolicy.normalizeMCPCallArguments(toolCalls);
        resources.decodeToolCalls(toolCalls);
        sources.decodeToolCallsWithPolicy(toolCalls, ToolPolicy::sourceArgumentAllowed);
        for (ToolCall call : toolCalls) {
            ToolPolicy.decodeToolPolicies(this, call);
            McpHandleCodec.DecodedMCP decodedMCP = mcp.decodeArguments(
                    call.getFunction().getName(), call.getFunction().getArguments());
            call.getFunction().setArguments(decodedMCP.arguments());
            String resolved = call.getFunction().getArguments();
            List<String> unresolved = new ArrayList<>();
            addAll(unresolved, resources.orphanHandles(resolved));
            addAll(unresolved, sources.unresolvedToolHandlesWithPolicy(
                    call.getFunction().getName(), resolved, ToolPolicy::sourceArgumentAllowed));
            addAll(unresolved, ToolPolicy.unresolvedPrivateToolHandles(this, call.getFunction().getName(), resolved));
            addAll(unresolved, decodedMCP.unresolved());
            call.setUnresolvedHandles(uniqueSorted(unresolved));
            boolean changed = !ModelJsonValues.jsonEquivalent(call.getModelArguments(), resolved);
            if (changed && !call.getUnresolvedHandles().isEmpty()) {
                call.setArgumentResolution(ARGUMENT_RESOLUTION_PARTIALLY_RESOLVED);
            } else if (!call.getUnresolvedHandles().isEmpty()) {
                call.setArgumentResolution(ARGUMENT_RESOLUTION_UNRESOLVED);
            } else if (changed) {
                call.setArgumentResolution(ARGUMENT_RESOLUTION_RESOLVED);
            } else {
                call.setArgumentResolution(ARGUMENT_RESOLUTION_UNCHANGED);
            }
        }
    }

    private static void addAll(List<String> dst, List<String> src) {
        if (src != null) {
            dst.addAll(src);
        }
    }

    static List<String> uniqueSorted(List<String> values) {
        TreeSet<String> seen = new TreeSet<>();
        if (values != null) {
            for (String value : values) {
                if (value != null && !value.isEmpty()) {
                    seen.add(value);
                }
            }
        }
        return new ArrayList<>(seen);
    }

    /** 非流式响应的统一解码：还原资源、展开引用、解码工具参数。 */
    public void decodeResponse(ChatResponse response) {
        if (response == null) {
            return;
        }
        response.setContent(decodeOutputText(response.getContent()));
        response.setReasoningContent(decodeOutputText(response.getReasoningContent()));
        decodeToolCalls(response.getToolCalls());
    }

    /** 一个响应文本通道的有序解码器。 */
    public StreamDecoder streamDecoder() {
        return new StreamDecoder(resources, sources, issues, mcp.mcpServers, mcp.mcpTools);
    }

    /** 模型自造、无持久引用背书的 resource 句柄。 */
    public List<String> orphanResourceHandles(String decoded) {
        return resources.orphanHandles(decoded);
    }

    public String registerChunk(SourceRegistry.ChunkReference ref) {
        return sources.registerChunk(ref);
    }

    /** 让目录条目可被工具寻址，但不允许它在检索前支撑答案。 */
    public String registerContextChunk(SourceRegistry.ChunkReference ref) {
        return sources.registerChunk(ref, false);
    }

    /**
     * 引擎桥接（新增公开重载，无行为变更）：{@code ChunkReference} 是包内类型，
     * agent 引擎（{@code com.ragagent.agentengine.react.ConversationAssembler} 的 registerRuntimeReferences；跨模块类型故用 {@code}）
     * 拿不到构造面，按字段透传。
     */
    public String registerContextChunk(String chunkId, String knowledgeId, String knowledgeBaseId,
            String documentTitle, int chunkIndex, String chunkType) {
        SourceRegistry.ChunkReference ref = new SourceRegistry.ChunkReference();
        ref.chunkId = chunkId == null ? "" : chunkId;
        ref.knowledgeId = knowledgeId == null ? "" : knowledgeId;
        ref.knowledgeBaseId = knowledgeBaseId == null ? "" : knowledgeBaseId;
        ref.documentTitle = documentTitle == null ? "" : documentTitle;
        ref.chunkIndex = chunkIndex;
        ref.chunkType = chunkType == null ? "" : chunkType;
        return sources.registerChunk(ref, false);
    }

    public String registerDocument(String id) {
        return sources.registerDocument(id);
    }

    public String registerKnowledgeBase(String id) {
        return sources.registerKnowledgeBase(id);
    }

    public String registerWeb(String rawURL, String title) {
        return sources.registerWeb(rawURL, title);
    }

    public void registerSearchResults(List<SearchResult> results) {
        sources.registerSearchResults(results);
    }

    public String chunkHandle(String id) {
        return sources.chunkHandle(id);
    }

    /** 只替换此前已注册的持久 source ID。 */
    public String compactKnownText(String text) {
        String encoded = resources.encodeText(text);
        return sources.compactKnownText(encoded);
    }

    /** 用已注册句柄渲染工具结果。 */
    public String modelToolResult(ToolResult result) {
        return modelToolResultForTool("", result);
    }

    /** 渲染结果并应用该内建工具族显式持有的私有 ID 策略。 */
    public String modelToolResultForTool(String toolName, ToolResult result) {
        if (result == null) {
            return "";
        }
        // 先保护持久资源与含 UUID 的 summary slug，source 编解码才能看到内嵌 document ID
        ToolResult copyResult = copyResult(result);
        // 错误文本与 Output 同路编码：失败的工具调用常把肇事参数回显在错误里。
        // 之后对来自结构化 ToolResult.Data 的资源引用再编码一次
        copyResult.setOutput(resources.encodeText(encodeToolPrivateResult(toolName, result.getOutput())));
        copyResult.setError(resources.encodeText(encodeToolPrivateResult(toolName, result.getError())));
        String modelOutput;
        if (ToolPolicy.sourceOutputAllowed(toolName)) {
            modelOutput = ModelOutput.modelOutput(sources, copyResult);
        } else if (copyResult.isSuccess()) {
            modelOutput = copyResult.getOutput();
        } else {
            modelOutput = ModelOutput.failedToolModelText(copyResult.getOutput(), copyResult.getError());
        }
        // 没有结构化 source 结果的工具也会在校验错误或状态文本里露出已知持久 ID。
        // 只压缩显式声明的内建；动态 MCP 输出保持完全不透明
        if (ToolPolicy.sourceCompactionAllowed(toolName)) {
            modelOutput = sources.compactKnownText(modelOutput);
        }
        if (result.isSuccess() && ("call_mcp_tool".equals(toolName) || toolName.startsWith("mcp_"))) {
            modelOutput += mcpSources.candidates(result.getOutput());
        }
        return resources.encodeText(modelOutput) + outputFilesPrompt(result);
    }

    private static ToolResult copyResult(ToolResult result) {
        ToolResult copy = new ToolResult();
        copy.setOutputFiles(result.getOutputFiles());
        copy.setSuccess(result.isSuccess());
        copy.setOutput(result.getOutput());
        copy.setData(result.getData());
        copy.setError(result.getError());
        copy.setImages(result.getImages());
        return copy;
    }

    static String outputFilesPrompt(ToolResult result) {
        if (result == null || result.getOutputFiles() == null || result.getOutputFiles().isEmpty()) {
            return "";
        }
        return "\nOutput files: `" + String.join("`, `", result.getOutputFiles()) + "`";
    }

    /** 对完整文本应用公共引用策略。 */
    public String decodeOutputText(String text) {
        text = resources.decodeText(text);
        text = resources.stripOrphanHandles(text);
        text = sources.expandText(text);
        return mcp.decodeKnownText(issues.decodeKnownText(text));
    }

    /** 引擎在 observe/act 里登记工具私有结果。 */
    String encodeToolPrivateResult(String toolName, String output) {
        return ToolPolicy.encodeToolPrivateResult(this, toolName, output);
    }

    // ── MCP 句柄/工具清单（实现见 McpHandleCodec、McpSourceCandidates） ──

    String encodeMCPArguments(String toolName, String raw) {
        return mcp.encodeArguments(toolName, raw);
    }

    String encodeMCPDirectory(String output) {
        return mcp.encodeDirectory(output);
    }

    /** 运行时上下文文本只压缩系统私有的路由语法（表征测试 seam）。 */
    String encodeMCPRoutingText(String text) {
        return mcp.encodeRoutingText(text);
    }

    /** MCP 结果链接旁路（表征测试 seam）。 */
    String mcpSourceCandidates(String output) {
        return mcpSources.candidates(output);
    }

    /** 模型面工具清单副本；registry/executor 保留原 UUID enum。 */
    public List<ChatTool> encodeTools(List<ChatTool> tools) {
        return mcp.encodeTools(tools);
    }

}
