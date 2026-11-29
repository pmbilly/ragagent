package com.ragagent.agentengine.api;


/** 提及项元素（QA 请求体）：与 session 域 MentionedItem 同字段名。 */
public class MentionedItemRequest {
    public String id = "";
    public String name = "";
    /** "kb", "file", "tag", "mcp", "skill" */
    public String type = "";
    /** "document" or "faq" (only for kb type) */
    public String kbType = "";
    public String kbId = "";
    public String kbName = "";
    public String serviceId = "";
    public String skillName = "";
}
