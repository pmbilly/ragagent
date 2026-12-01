package com.ragagent.session.conversation;

import com.ragagent.knowledge.api.catalog.KnowledgeBaseReadPort;
import com.ragagent.knowledge.api.catalog.KnowledgeContentWritePort;
import com.ragagent.knowledge.api.catalog.KnowledgeDeletePort;
import com.ragagent.knowledge.api.chunk.KnowledgeRowView;
import com.ragagent.knowledge.api.kb.KnowledgeBaseRowView;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 聊天历史知识面：消息知识索引、尽力而为删除与 KB 统计取数。
 *
 * <p>持有三个 knowledge 窄端口；{@link MessageService} 保留消息读写/检索/统计入口并委托，
 * 响应语义（清理失败不影响删除响应、索引失败降级）由本类以 best-effort + 日志承接。</p>
 */
@Service
public class ChatHistoryKnowledgeService {

    private static final Logger log = LoggerFactory.getLogger(ChatHistoryKnowledgeService.class);

    private final KnowledgeDeletePort deletePort;
    private final KnowledgeBaseReadPort kbRead;
    private final KnowledgeContentWritePort contentWrite;

    public ChatHistoryKnowledgeService(KnowledgeDeletePort deletePort,
                                       KnowledgeBaseReadPort kbRead,
                                       KnowledgeContentWritePort contentWrite) {
        this.deletePort = deletePort;
        this.kbRead = kbRead;
        this.contentWrite = contentWrite;
    }

    /** 单条聊天历史知识的尽力删除：失败只记日志，不影响调用方响应。 */
    void deleteKnowledgeQuietly(String knowledgeId) {
        try {
            deletePort.deleteKnowledge(knowledgeId);
        } catch (RuntimeException e) {
            log.warn("Failed to delete chat history knowledge {}", knowledgeId, e);
        }
    }

    /** 会话级批量尽力删除（先读后删的读取由调用方完成，避免与消息软删竞态）。 */
    void deleteSessionKnowledgeQuietly(String sessionId, List<String> knowledgeIds) {
        for (String knowledgeId : knowledgeIds) {
            try {
                deletePort.deleteKnowledge(knowledgeId);
            } catch (RuntimeException e) {
                log.warn("Failed to delete chat history knowledge for session {}", sessionId, e);
            }
        }
    }

    /**
     * 问答对入聊天历史 KB（{@code createFromPassageSync} 同步落库，
     * 异步性由调用方后台线程承接）。失败返回 null 并记日志——尽力而为语义。
     */
    KnowledgeRowView indexQaPassage(String kbId, String sessionId, String query, String answer) {
        // Q&A 合成一条 passage：同段对语义搜索更友好
        String passage = "[Session: " + sessionId + "]\nQ: " + query + "\nA: " + answer;
        try {
            return contentWrite.createFromPassageSync(kbId, List.of(passage), "");
        } catch (RuntimeException e) {
            log.warn("Failed to index message to chat history KB", e);
            return null;
        }
    }

    /** 统计用 KB 行；读失败返回 null 并记日志（stats 端点照常返回其余字段）。 */
    KnowledgeBaseRowView getKbForStats(String kbId) {
        try {
            return kbRead.getKnowledgeBase(kbId);
        } catch (RuntimeException e) {
            log.warn("Failed to load chat history KB {}", kbId, e);
            return null;
        }
    }
}
