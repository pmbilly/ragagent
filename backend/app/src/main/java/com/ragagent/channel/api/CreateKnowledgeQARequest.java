package com.ragagent.channel.api;

import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.ArrayList;
import java.util.List;


/** 知识问答/Agent 问答请求体（/knowledge-chat、/agent-chat；embed 改写后走同一对端点）。 */
public class CreateKnowledgeQARequest {
    public String query = "";
    public List<String> knowledgeBaseIds;
    public List<String> knowledgeIds;
    public boolean agentEnabled;
    public String agentId = "";
@Schema(type = "string")
    public long agentSourceTenantId;
    public boolean webSearchEnabled;
    public String summaryModelId = "";
    public List<String> mcpServiceIds;
    public List<String> skillNames;
    public List<String> tagIds;
    public List<MentionedItemRequest> mentionedItems;
    public boolean disableTitle;
    public List<ImageAttachment> images;
    public List<AttachmentUpload> attachmentUploads;
    public List<String> attachmentIds;
    public String channel = "";
    public JsonNode suggestionAttribution;

    public List<String> knowledgeBaseIds() {
        return knowledgeBaseIds == null ? new ArrayList<>() : knowledgeBaseIds;
    }

    public List<String> knowledgeIds() {
        return knowledgeIds == null ? new ArrayList<>() : knowledgeIds;
    }

    public List<MentionedItemRequest> mentionedItems() {
        return mentionedItems == null ? new ArrayList<>() : mentionedItems;
    }

    public List<String> tagIds() {
        return tagIds == null ? new ArrayList<>() : tagIds;
    }

    public List<String> mcpServiceIds() {
        return mcpServiceIds == null ? new ArrayList<>() : mcpServiceIds;
    }

    public List<String> skillNames() {
        return skillNames == null ? new ArrayList<>() : skillNames;
    }

    public List<ImageAttachment> images() {
        return images == null ? new ArrayList<>() : images;
    }

    public List<AttachmentUpload> attachmentUploads() {
        return attachmentUploads == null ? new ArrayList<>() : attachmentUploads;
    }

    public List<String> attachmentIds() {
        return attachmentIds == null ? new ArrayList<>() : attachmentIds;
    }
}
