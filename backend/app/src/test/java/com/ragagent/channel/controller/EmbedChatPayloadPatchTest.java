package com.ragagent.channel.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.ragagent.channel.api.AttachmentUpload;
import com.ragagent.channel.api.CreateKnowledgeQARequest;
import com.ragagent.channel.api.ImageAttachment;
import com.ragagent.channel.domain.EmbedChannelEntity;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * embed 访客请求改写器的渠道约束契约（§14.9l S4）。
 *
 * <p>改写器直接作用于会话域请求 VO {@code CreateKnowledgeQARequest}（与 HTTP
 * 端点是同一个类型）：渠道 agent / KB / 搜索 / 上传 / MCP 约束必须真的落到字段上。
 * 写错字段不报错，只会静默丢掉渠道约束——KB 注入失效意味着访客能拿渠道外的检索面。</p>
 */
class EmbedChatPayloadPatchTest {

    private EmbedChannelEntity channel(boolean allowWebSearch, boolean allowFileUpload) {
        EmbedChannelEntity ch = new EmbedChannelEntity();
        ch.setId(1L);
        ch.setAgentId("agent-1");
        ch.setAllowWebSearch(allowWebSearch);
        ch.setAllowFileUpload(allowFileUpload);
        return ch;
    }

    private CreateKnowledgeQARequest request() {
        CreateKnowledgeQARequest req = new CreateKnowledgeQARequest();
        req.query = "访客问题";
        req.knowledgeBaseIds = new ArrayList<>(List.of("客户端乱给的"));
        req.agentId = "客户端乱给的";
        req.mcpServiceIds = new ArrayList<>(List.of("客户端乱给的"));
        req.channel = "web";
        return req;
    }

    @Test
    void injectsChannelScopeIntoSessionRequestVo() {
        CreateKnowledgeQARequest req = request();
        req.webSearchEnabled = true;
        req.agentEnabled = false;

        CreateKnowledgeQARequest patched =
                EmbedChannelPresentation.patchEmbedChatPayload(req, channel(true, true), true);

        // 渠道值覆盖客户端值
        assertThat(patched.agentId).isEqualTo("agent-1");
        assertThat(patched.agentEnabled).isTrue();
        assertThat(patched.mcpServiceIds()).isEmpty();
        assertThat(patched.channel).isEqualTo("web");
        // 渠道 KB 由服务端注入（此处渠道未配 KB → 空集合，不是 null）
        assertThat(patched.knowledgeBaseIds()).isEmpty();
    }

    @Test
    void clientWebSearchCountsOnlyWhenChannelAllowsIt() {
        CreateKnowledgeQARequest allowed = request();
        allowed.webSearchEnabled = true;
        assertThat(EmbedChannelPresentation.patchEmbedChatPayload(
                allowed, channel(true, true), false).webSearchEnabled).isTrue();

        CreateKnowledgeQARequest denied = request();
        denied.webSearchEnabled = true;
        assertThat(EmbedChannelPresentation.patchEmbedChatPayload(
                denied, channel(false, true), false).webSearchEnabled).isFalse();
    }

    @Test
    void fileUploadDisabledStripsClientPayloads() {
        CreateKnowledgeQARequest req = request();
        ImageAttachment image = new ImageAttachment();
        image.data = "x";
        req.images = new ArrayList<>(List.of(image));
        AttachmentUpload upload = new AttachmentUpload();
        upload.data = "x";
        upload.fileName = "a.txt";
        upload.fileSize = 1;
        req.attachmentUploads = new ArrayList<>(List.of(upload));
        req.attachmentIds = new ArrayList<>(List.of("att-1"));

        CreateKnowledgeQARequest stripped =
                EmbedChannelPresentation.patchEmbedChatPayload(req, channel(true, false), false);

        assertThat(stripped.images).isNull();
        assertThat(stripped.attachmentUploads).isNull();
        assertThat(stripped.attachmentIds).isNull();

        // 渠道允许上传时原样保留
        CreateKnowledgeQARequest kept = request();
        kept.attachmentIds = new ArrayList<>(List.of("att-1"));
        assertThat(EmbedChannelPresentation.patchEmbedChatPayload(
                kept, channel(true, true), false).attachmentIds).containsExactly("att-1");
    }

    @Test
    void emptyBodyBecomesEmptyRequest() {
        CreateKnowledgeQARequest patched =
                EmbedChannelPresentation.patchEmbedChatPayload(null, channel(true, true), false);
        assertThat(patched.query).isEmpty();
        assertThat(patched.agentId).isEqualTo("agent-1");
        assertThat(patched.knowledgeBaseIds()).isEmpty();
    }
}
