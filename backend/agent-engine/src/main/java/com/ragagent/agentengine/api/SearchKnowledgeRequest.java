package com.ragagent.agentengine.api;

import java.util.ArrayList;
import java.util.List;


/** 知识检索请求体（/knowledge-search）。 */
public class SearchKnowledgeRequest {
    public String query = "";
    public String knowledgeBaseId = "";
    public List<String> knowledgeBaseIds;
    public List<String> knowledgeIds;
    public List<String> tagIds;
    public List<MentionedItemRequest> mentionedItems;

    public List<String> knowledgeBaseIds() {
        return knowledgeBaseIds == null ? new ArrayList<>() : knowledgeBaseIds;
    }

    public List<String> knowledgeIds() {
        return knowledgeIds == null ? new ArrayList<>() : knowledgeIds;
    }

    public List<String> tagIds() {
        return tagIds == null ? new ArrayList<>() : tagIds;
    }

    public List<MentionedItemRequest> mentionedItems() {
        return mentionedItems == null ? new ArrayList<>() : mentionedItems;
    }
}
