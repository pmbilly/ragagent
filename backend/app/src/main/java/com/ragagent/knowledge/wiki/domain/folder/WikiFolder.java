package com.ragagent.knowledge.wiki.domain.folder;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.ragagent.knowledge.wiki.domain.WikiIdStringSerializer;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;

/**
 * wiki_folders 表实体（表结构以 migrations/versioned/V1__baseline.sql 为准）。
 * JSON 键为 snake（前端按此解析）。
 *
 * <p>wiki 浏览器里的一等目录节点。文件夹独立于页面存在——空文件夹会保留，
 * 用户可以先把骨架搭好、之后再往里归档页面。树是邻接表（parent_id，"" = 根）；
 * path 是物化的 "/" 连接名链，纯粹为了廉价展示/排序。页面的实际归属是
 * {@link com.ragagent.knowledge.wiki.domain.WikiPage#getFolderId()}。</p>
 *
 * <p>落库行为约定：</p>
 * <ol>
 *   <li><b>软删除</b>：每条查询显式 {@code deleted_at IS NULL}。</li>
 *   <li><b>无钩子</b>：ID 由 service 生成。</li>
 *   <li><b>默认值</b>：SQL 中 tenant_id/depth/sort_order DEFAULT 0，parent_id/path
 *       DEFAULT ''。Java 零值即 0/""。</li>
 *   <li><b>唯一索引</b>：{@code (knowledge_base_id, parent_id, name) WHERE deleted_at IS NULL}
 *       （部分唯一索引，只约束未删除行）。服务层的
 *       CreateFolder 靠它兜住并发同名创建。</li>
 *   <li><b>子文件夹列表排序</b>：{@code ORDER BY sort_order ASC, name ASC}。</li>
 *   <li><b>全量文件夹列表排序</b>：{@code ORDER BY depth ASC, path ASC}。</li>
 * </ol>
 */
@TableName(value = "wiki_folders", autoResultMap = true)
public class WikiFolder {

    @TableId(type = IdType.ASSIGN_ID)
    @JsonSerialize(
            using = WikiIdStringSerializer.class)
    @Schema(type = "string")
    private Long id;

    @Schema(type = "string")
    private Long tenantId;

    @JsonSerialize(
            using = WikiIdStringSerializer.class)
    @Schema(type = "string")
    private Long knowledgeBaseId;

    /** 父文件夹 id；{@link com.ragagent.knowledge.wiki.WikiConstants#FOLDER_ROOT_ID}（0）= 根 */
    @TableField(value = "parent_id")
    @JsonSerialize(
            using = WikiIdStringSerializer.class)
    @Schema(type = "string")
    private long parentId;

    private String name = "";

    /** 物化的 "/" 连接名链，如 "AI/LLM"；仅用于展示与排序 */
    private String path = "";

    private int depth;

    private int sortOrder;

    private OffsetDateTime createdAt;

    private OffsetDateTime updatedAt;

    private OffsetDateTime deletedAt;

    // ── 访问器 ──

    public Long getId() { return id; }
    public void setId(Long v) { this.id = v; }

    public Long getTenantId() { return tenantId; }
    public void setTenantId(Long v) { this.tenantId = v; }

    public Long getKnowledgeBaseId() { return knowledgeBaseId; }
    public void setKnowledgeBaseId(Long v) { this.knowledgeBaseId = v; }

    public long getParentId() { return parentId; }
    public void setParentId(long v) { this.parentId = v; }

    public String getName() { return name; }
    public void setName(String v) { this.name = v == null ? "" : v; }

    public String getPath() { return path; }
    public void setPath(String v) { this.path = v == null ? "" : v; }

    public int getDepth() { return depth; }
    public void setDepth(int v) { this.depth = v; }

    public int getSortOrder() { return sortOrder; }
    public void setSortOrder(int v) { this.sortOrder = v; }

    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime v) { this.createdAt = v; }

    public OffsetDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(OffsetDateTime v) { this.updatedAt = v; }

    public OffsetDateTime getDeletedAt() { return deletedAt; }
    public void setDeletedAt(OffsetDateTime v) { this.deletedAt = v; }
}
