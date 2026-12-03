package com.ragagent.storage.api;

import java.util.List;

/**
 * 存储引用提供者：storage 域声明，knowledge 实现。
 *
 * <p>{@code resource_bindings} 归 storage 属主，知识文档与知识库归 knowledge 属主；
 * 前者由 storage 先读，后者经本端口校验，避免任一域直查对方表。方法只接收
 * 知识文档 id（绑定行里的 {@code owner_id}），不接收资源 id。</p>
 */
public interface StorageReferenceProvider {

    /** 当前租户下绑定到该存储后端的未软删知识库数（删除存储后端前的引用检查）。 */
    int countBoundKnowledgeBases(long tenantId, long storageBackendId);

    /** 给定知识文档 id 中是否有属于 {@code kbId} 的存活文档（文件代理的 KB 绑定授权）。 */
    boolean isReferencedByKnowledgeBase(long tenantId, long kbId, List<Long> knowledgeIds);

    /** 给定知识文档对应的存活知识库 id（去重；消息文件绑定的事实来源之一）。 */
    List<Long> knowledgeBaseIdsForBinding(long tenantId, List<Long> knowledgeIds);
}
