package com.ragagent.session.rag.plugin;

import com.ragagent.modelruntime.api.ChatOptions;
import com.ragagent.modelruntime.api.ChatResponse;
import com.ragagent.modelruntime.api.LlmChatClient;
import com.ragagent.modelruntime.api.ModelContextFactory;
import com.ragagent.modelruntime.api.ModelFactoryPort;
import com.ragagent.session.qa.budget.UsageRecorder;
import com.ragagent.session.rag.PipelineCommon;
import com.ragagent.session.rag.PipelineEventType;
import com.ragagent.session.rag.PipelineLog;
import com.ragagent.session.rag.PipelineState;
import com.ragagent.session.rag.support.ChatReferenceAssembler;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * CHAT_COMPLETION 阶段插件：
 * 非流式生成——组消息（历史 + 模型上下文句柄化）→ 调模型 → 解码响应 →
 * ChatResponse 挂回 PipelineState。
 *
 * <p>提示词缓存指纹元数据不接线（LLM 客户端无 ctx 形参、无消费点）。</p>
 */
public final class PluginChatCompletion implements Plugin {

    private final ModelFactoryPort modelService;
    private final ModelContextFactory modelContextFactory;
    private final UsageRecorder usageRecorder;

    public PluginChatCompletion(ModelFactoryPort modelService, ModelContextFactory modelContextFactory,
                                UsageRecorder usageRecorder) {
        this.modelService = modelService;
        this.modelContextFactory = modelContextFactory;
        this.usageRecorder = usageRecorder;
    }

    @Override
    public PipelineEventType[] activationEvents() {
        return new PipelineEventType[] {PipelineEventType.CHAT_COMPLETION};
    }

    @Override
    public PluginError onEvent(PipelineEventType eventType, PipelineState chatManage, Plugin.Chain next) {
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("sessionId", chatManage.getSessionId());
        in.put("user_question", chatManage.getAnswer().getUserContent());
        in.put("history_rounds", chatManage.getHistory() == null ? 0 : chatManage.getHistory().size());
        in.put("chat_model", chatManage.getChatModelId());
        PipelineLog.info("Completion", "input", in);

        // 模型与参数（失败 → GET_CHAT_MODEL）
        PipelineCommon.PreparedChatModel prepared;
        try {
            prepared = PipelineCommon.prepareChatModel(modelService, chatManage);
        } catch (RuntimeException e) {
            return PluginError.GET_CHAT_MODEL.withError(e);
        }
        ChatOptions opt = prepared.options();

        Map<String, Object> mr = new LinkedHashMap<>();
        mr.put("message_count",
                (chatManage.getHistory() == null ? 0 : chatManage.getHistory().size()) + 2);
        PipelineLog.info("Completion", "messages_ready", mr);

        LlmChatClient chatModel = prepared.chatModel();
        var assembly = ChatReferenceAssembler.prepareMessagesWithModelContext(chatManage, modelContextFactory);
        var chatMessages = assembly.registry().encodeMessages(assembly.messages());

        Map<String, Object> mc = new LinkedHashMap<>();
        mc.put("chat_model", chatManage.getChatModelId());
        PipelineLog.info("Completion", "model_call", mc);

        ChatResponse chatResponse;
        try {
            chatResponse = chatModel.chat(chatMessages, opt);
        } catch (RuntimeException e) {
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("chat_model", chatManage.getChatModelId());
            f.put("error", e.getMessage());
            PipelineLog.error("Completion", "model_call", f);
            return PluginError.MODEL_CALL.withError(e);
        }

        assembly.registry().decodeResponse(chatResponse);
        var orphans = assembly.registry().orphanResourceHandles(chatResponse.getContent());
        if (orphans != null && !orphans.isEmpty()) {
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("sessionId", chatManage.getSessionId());
            f.put("handles", orphans);
            PipelineLog.warn("Completion", "orphan_resource_handles", f);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("answer_preview", chatResponse.getContent());
        out.put("finish_reason", chatResponse.getFinishReason());
        out.put("completion_tokens", chatResponse.getUsage() == null
                ? 0 : chatResponse.getUsage().getCompletionTokens());
        out.put("prompt_tokens", chatResponse.getUsage() == null
                ? 0 : chatResponse.getUsage().getPromptTokens());
        PipelineLog.info("Completion", "output", out);
        chatManage.getAnswer().setChatResponse(chatResponse);
        String content = chatResponse.getContent();
        if (usageRecorder != null && (chatResponse.getUsage() != null
                || (content != null && !content.isEmpty()))) {
            usageRecorder.record(chatResponse.getUsage(), "qa_nonstream",
                    content == null ? 0 : content.length());
        }
        return next.next();
    }
}
