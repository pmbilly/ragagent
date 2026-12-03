package com.ragagent.session.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ragagent.channel.api.MessageAttachment;
import com.ragagent.retrieval.api.MessageArtifact;
import com.ragagent.session.domain.message.Message;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * messages 的 MyBatis-Plus 基础仓储。
 *
 * <p>软删处置同 sessions：查询显式 {@code deleted_at IS NULL}，删除是 UPDATE。
 * 9 个 jsonb 列的读写映射在 {@code resources/mapper/session/MessageMapper.xml}
 * 逐列显式挂 TypeHandler；{@code is_completed}/{@code is_fallback} 映射到
 * 实体属性 {@code completed}/{@code fallback}。</p>
 */
@Mapper
public interface MessageMapper extends BaseMapper<Message> {

    /** 取某会话里指定角色的第一条消息。 */
    Message selectFirstBySessionAndRole(@Param("sessionId") long sessionId,
                                        @Param("role") String role);

    /** 取某会话里每条消息的 artifacts（空列表由调用方跳过）。 */
    List<ArtifactRow> selectArtifactRows(@Param("sessionId") long sessionId);

    /** 取某会话里每条消息的 attachments（空列表原样返回）。 */
    List<AttachmentRow> selectAttachmentRows(@Param("sessionId") long sessionId);

    /** 只写 images 列。 */
    int updateImages(@Param("sessionId") long sessionId,
                     @Param("messageId") long messageId,
                     @Param("images") Object images);

    /** 只写 rendered_content 列。 */
    int updateRenderedContent(@Param("sessionId") long sessionId,
                              @Param("messageId") long messageId,
                              @Param("renderedContent") String renderedContent);

    /** 只写 knowledge_id 列（只按主键，无 session_id 条件）。 */
    int updateKnowledgeId(@Param("messageId") long messageId,
                          @Param("knowledgeId") long knowledgeId);

    /** 向量搜索回映射：INNER JOIN sessions 排除已软删会话的消息。 */
    List<MessageWithSessionRow> selectMessagesByKnowledgeIds(
            @Param("knowledgeIds") List<Long> knowledgeIds);

    /** artifacts 投影行。 */
    class ArtifactRow {
        private List<MessageArtifact> artifacts;

        public List<MessageArtifact> getArtifacts() {
            return artifacts;
        }

        public void setArtifacts(List<MessageArtifact> v) {
            artifacts = v;
        }
    }

    /** attachments 投影行。 */
    class AttachmentRow {
        private List<MessageAttachment> attachments;

        public List<MessageAttachment> getAttachments() {
            return attachments;
        }

        public void setAttachments(List<MessageAttachment> v) {
            attachments = v;
        }
    }

    /** {@code selectMessagesByKnowledgeIds} 的投影行：Message ＋ JOIN 出来的 session_title。 */
    class MessageWithSessionRow extends Message {
        private String sessionTitle = "";

        public String getSessionTitle() {
            return sessionTitle;
        }

        public void setSessionTitle(String v) {
            sessionTitle = v == null ? "" : v;
        }
    }
}
