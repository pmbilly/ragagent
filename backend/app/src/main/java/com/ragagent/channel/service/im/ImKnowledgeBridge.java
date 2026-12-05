package com.ragagent.channel.service.im;

import com.ragagent.channel.runtime.ImCommandSet;
import java.util.List;

/**
 * IM 与知识库域的只读接面：命令面的 KB 清单与检索读取。
 *
 * <p><b>当前实现边界</b>：{@link #kbLister()} 与 {@link #knowledgeSearcher()} 返回空列表，
 * {@link ImCommandSet.InfoCommand}/{@code SearchCommand} 会读到它们，因此生产上
 * {@code /info} 与 {@code /search} 的 KB/检索面为空。缺口登记见 {@code HANDOFF 11.1} 第 17 条。</p>
 *
 * <p>IM 附件**不入知识库**：附件只作为本轮问答的临时上下文（会话附件），与
 * console/widget 会话附件口径一致。</p>
 */
final class ImKnowledgeBridge {

    /** 命令注册用（门面在构造期调用）；当前返回空列表，边界见类注释。 */
    ImCommandSet.KnowledgeBaseLister kbLister() {
        return new ImCommandSet.KnowledgeBaseLister() {
            @Override
            public List<KbView> listKnowledgeBases() {
                return List.of();
            }

            @Override
            public List<KbView> listKnowledgeBasesByTenantId(long tenantId) {
                return List.of();
            }
        };
    }

    /** 命令注册用（门面在构造期调用）；当前返回空列表，边界见类注释。 */
    ImCommandSet.KnowledgeSearcher knowledgeSearcher() {
        return (kbIds, knowledgeIds, documentIds, query) -> List.of();
    }
}
