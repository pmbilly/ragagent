package com.ragagent.session.domain.message;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.ragagent.agentengine.api.AgentStep;
import com.ragagent.agentengine.api.MentionedItem;
import com.ragagent.channel.api.MessageAttachment;
import com.ragagent.channel.api.MessageExecutionContext;
import com.ragagent.channel.api.MessageImage;
import com.ragagent.channel.api.UsedMemory;
import com.ragagent.framework.persistence.PgJsonTypeHandler;
import com.ragagent.framework.stream.TokenUsage;
import com.ragagent.modelruntime.api.SearchResult;
import com.ragagent.retrieval.api.MessageArtifact;
import com.ragagent.session.domain.AgentStepListTypeHandler;
import com.ragagent.session.domain.MentionedItemListTypeHandler;
import com.ragagent.session.domain.SearchResultListTypeHandler;
import com.ragagent.session.domain.UsedMemoryListTypeHandler;
import com.ragagent.session.support.SessionIdStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * messages 表实体。
 *
 * <p><b>响应形态</b>：加载消息返回**裸数组** {@code [Message]}（无信封）；
 * JSON 键名＝Java 字段名、键序＝声明序、**全部键恒输出**（空列表写 {@code []}、缺值写 {@code null}）。</p>
 *
 * <h2>落库隐式行为清单</h2>
 * <ol>
 * <li><b>插入前</b>：无条件生成新 UUID，并把
 * KnowledgeReferences / AgentSteps / MentionedItems / Images / Attachments / Artifacts
 * 这六个 null 列表**就地置为空列表**——所以落库时写的是 {@code []} 而不是 SQL NULL
 * （jsonb 序列化也做同样的 null→[] 兜底）。<br>
 * 等效 Java：这六个字段**默认值是空列表**，实体的 create 路径无条件覆盖 ID。</li>
 * <li><b>软删除</b>：deleted_at 列。不用 {@code @TableLogic}，
 * 查询显式 {@code deleted_at IS NULL}，删除是 UPDATE。</li>
 * <li><b>⚠️ updateMessage 的落库语义</b>：实体式整行更新会**跳过零值字段**（string ""、数值 0、
 * bool false、指针 null、集合 null）。所以"把 content 改成空串"在这条路径上**不会生效**。
 * 这是既定落库行为，不是缺陷（见 {@code MessageRepository.update}）。</li>
 * <li><b>默认排序</b>：各查询自带 {@code created_at ASC/DESC}。</li>
 * <li><b>各 jsonb 列</b>：元素类型已知的走 {@code AbstractJsonListTypeHandler} 的
 * 子类（泛型擦除会让元素退化成 map）；{@code usage} / {@code execution_context}
 * 是单个对象，走 {@code PgJsonTypeHandler}。</li>
 * </ol>
 *
 * <h2>跨模块类型的处置</h2>
 * <p>{@code knowledge_references} 与 {@code agent_steps} 是有类型的列表
 * （{@link com.ragagent.modelruntime.api.SearchResult} / {@link AgentStep}）——
 * 二者都直接出现在消息响应体里；若按不透明的 {@code List<Object>} 透传，读回来的元素
 * 会退化成 {@code LinkedHashMap}，键序变成 PG jsonb 的规范化序，**是实打实的契约偏差**。</p>
 * <p>仍按不透明类型处理的一处：{@code execution_context} 的字段本身是 {@code json:"-"}，
 * 不出响应，子结构见 {@link MessageExecutionContext}。</p>
 */
@TableName(value = "messages", autoResultMap = true)
public class Message {

    public static final String ROLE_USER = "user";
    public static final String ROLE_ASSISTANT = "assistant";
    public static final String ROLE_SYSTEM = "system";

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    @JsonSerialize(using = SessionIdStringSerializer.class)
    @Schema(type = "string")
    private Long id;

    @JsonSerialize(using = SessionIdStringSerializer.class)
    @Schema(type = "string")
    private Long sessionId;

    /** 本行归属租户：创建时从 session 复制，不随更新变化。**刻意不进 JSON**。 */
    @TableField("tenant_id")
    @JsonIgnore
    private long tenantId;

    /** 追踪 API 请求用的请求 ID；同一次问答的用户/助手两条消息**共用一个**。 */
    private String requestId = "";

    private String content = "";

    /** {@code user} / {@code assistant} / {@code system}。 */
    private String role = "";

    /** 检索引用。恒输出（空列表写 {@code []}）。跨模块类型见类注释（元素键名由所属域定义）。 */
    @TableField(value = "knowledge_references", typeHandler = SearchResultListTypeHandler.class)
    private List<SearchResult> knowledgeReferences = new ArrayList<>();

    /** agent 执行步骤。跨模块类型见类注释。 */
    @TableField(value = "agent_steps", typeHandler = AgentStepListTypeHandler.class)
    private List<AgentStep> agentSteps = new ArrayList<>();

    /** 用户消息里 @ 到的知识库/文件等。 */
    @TableField(value = "mentioned_items", typeHandler = MentionedItemListTypeHandler.class)
    private List<MentionedItem> mentionedItems = new ArrayList<>();

    @TableField(value = "images", typeHandler = MessageImageListTypeHandler.class)
    private List<MessageImage> images = new ArrayList<>();

    @TableField(value = "attachments", typeHandler = MessageAttachmentListTypeHandler.class)
    private List<MessageAttachment> attachments = new ArrayList<>();

    /** skill 产出、由 ArtifactCollector 在沙箱结束后回填（仅助手消息）。 */
    @TableField(value = "artifacts", typeHandler = MessageArtifactListTypeHandler.class)
    private List<MessageArtifact> artifacts = new ArrayList<>();

    /**
 * 是否生成完毕。恒输出（线格式键是 {@code completed}， 不带 is 前缀）。
 *
 * <p>字段名不带 {@code is} 前缀——理由见 {@link com.ragagent.session.domain.conversation.Session} 上同名字段的注释。</p>
 */
    @TableField("is_completed")
    private boolean completed;

    /** 是否兜底回答（没匹配到知识库）。恒输出（键 {@code fallback}）。 */
    @TableField("is_fallback")
    private boolean fallback;

    /** 从发起查询到答案开始的耗时（毫秒）。恒输出（0 也写）。 */
    private long agentDurationMs;

    /**
     * 本轮所有 round 聚合的 token 用量。持久化是为了让历史读取在实时流消失后
     * 仍能归因成本；用户消息与存量数据行为 null。
     */
    @TableField(value = "usage", typeHandler = PgJsonTypeHandler.class)
    private TokenUsage usage;

    /** 发给 LLM 的完整 RAG 增强正文（带检索上下文）。**不进 JSON**，只落库。 */
    @TableField("rendered_content")
    @JsonIgnore
    private String renderedContent = "";

    /** 消息来源渠道：{@code web} / {@code api} / {@code im}。 */
    private String channel;

    /** 本轮用的 agent。与 session 的 last_request_state 不同，它不随用户切换 agent 而变。 */
    private String agentId;

    /** 解析共享 agent 的模型/知识库所用的有效租户。**刻意不进 JSON**。 */
    @TableField("agent_tenant_id")
    @JsonIgnore
    private long agentTenantId;

    /** 本轮请求/生效的对话模型。 */
    @JsonSerialize(using = SessionIdStringSerializer.class)
    @Schema(type = "string")
    private Long modelId;

    /** 本轮的机密无关作用域快照，供流结束后派生追问建议。**不进 JSON**。 */
    @TableField(value = "execution_context", typeHandler = PgJsonTypeHandler.class)
    @JsonIgnore
    private MessageExecutionContext executionContext;

    /** 指向聊天历史知识库里的 Knowledge 条目（用于向量检索）。 */
    @JsonSerialize(using = SessionIdStringSerializer.class)
    @Schema(type = "string")
    private Long knowledgeId;

    /** 注入到本回答的长期记忆，供 UI 展示与就地删除。 */
    @TableField(value = "used_memories", typeHandler = UsedMemoryListTypeHandler.class)
    private List<UsedMemory> usedMemories;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    private OffsetDateTime deletedAt;

    public Message() {
    }

    /**
     * 落库前的列表字段兜底：调用方显式 setNull 之后这里把六个列表字段
     * 置回空列表，不会退化成 SQL NULL（字段默认值本就是空列表，见字段声明）。
     */
    public void normalizeListsForInsert() {
        if (knowledgeReferences == null) {
            knowledgeReferences = new ArrayList<>();
        }
        if (agentSteps == null) {
            agentSteps = new ArrayList<>();
        }
        if (mentionedItems == null) {
            mentionedItems = new ArrayList<>();
        }
        if (images == null) {
            images = new ArrayList<>();
        }
        if (attachments == null) {
            attachments = new ArrayList<>();
        }
        if (artifacts == null) {
            artifacts = new ArrayList<>();
        }
    }

    // ── 访问器 ──────────────────────────────────────────────────────────────

    public Long getId() {
        return id;
    }

    public void setId(Long v) {
        this.id = v;
    }

    public Long getSessionId() {
        return sessionId;
    }

    public void setSessionId(Long v) {
        this.sessionId = v;
    }

    public long getTenantId() {
        return tenantId;
    }

    public void setTenantId(long v) {
        this.tenantId = v;
    }

    public String getRequestId() {
        return requestId;
    }

    public void setRequestId(String v) {
        this.requestId = v == null ? "" : v;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String v) {
        this.content = v == null ? "" : v;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String v) {
        this.role = v == null ? "" : v;
    }

    public List<SearchResult> getKnowledgeReferences() {
        return knowledgeReferences;
    }

    public void setKnowledgeReferences(List<SearchResult> v) {
        this.knowledgeReferences = v;
    }

    public List<AgentStep> getAgentSteps() {
        return agentSteps;
    }

    public void setAgentSteps(List<AgentStep> v) {
        this.agentSteps = v;
    }

    public List<MentionedItem> getMentionedItems() {
        return mentionedItems;
    }

    public void setMentionedItems(List<MentionedItem> v) {
        this.mentionedItems = v;
    }

    public List<MessageImage> getImages() {
        return images;
    }

    public void setImages(List<MessageImage> v) {
        this.images = v;
    }

    public List<MessageAttachment> getAttachments() {
        return attachments;
    }

    public void setAttachments(List<MessageAttachment> v) {
        this.attachments = v;
    }

    public List<MessageArtifact> getArtifacts() {
        return artifacts;
    }

    public void setArtifacts(List<MessageArtifact> v) {
        this.artifacts = v;
    }

    public boolean isCompleted() {
        return completed;
    }

    public void setCompleted(boolean v) {
        this.completed = v;
    }

    public boolean isFallback() {
        return fallback;
    }

    public void setFallback(boolean v) {
        this.fallback = v;
    }

    public long getAgentDurationMs() {
        return agentDurationMs;
    }

    public void setAgentDurationMs(long v) {
        this.agentDurationMs = v;
    }

    public TokenUsage getUsage() {
        return usage;
    }

    public void setUsage(TokenUsage v) {
        this.usage = v;
    }

    public String getRenderedContent() {
        return renderedContent;
    }

    public void setRenderedContent(String v) {
        this.renderedContent = v == null ? "" : v;
    }

    public String getChannel() {
        return channel;
    }

    public void setChannel(String v) {
        this.channel = v;
    }

    public String getAgentId() {
        return agentId;
    }

    public void setAgentId(String v) {
        this.agentId = v;
    }

    public long getAgentTenantId() {
        return agentTenantId;
    }

    public void setAgentTenantId(long v) {
        this.agentTenantId = v;
    }

    public Long getModelId() {
        return modelId;
    }

    public void setModelId(Long v) {
        this.modelId = v;
    }

    public MessageExecutionContext getExecutionContext() {
        return executionContext;
    }

    public void setExecutionContext(MessageExecutionContext v) {
        this.executionContext = v;
    }

    public Long getKnowledgeId() {
        return knowledgeId;
    }

    public void setKnowledgeId(Long v) {
        this.knowledgeId = v;
    }

    public List<UsedMemory> getUsedMemories() {
        return usedMemories;
    }

    public void setUsedMemories(List<UsedMemory> v) {
        this.usedMemories = v;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(OffsetDateTime v) {
        this.createdAt = v;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(OffsetDateTime v) {
        this.updatedAt = v;
    }

    public OffsetDateTime getDeletedAt() {
        return deletedAt;
    }

    public void setDeletedAt(OffsetDateTime v) {
        this.deletedAt = v;
    }
}
