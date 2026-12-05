package com.ragagent.session.assembler;

import com.ragagent.session.controller.vo.ArtifactRespVo;
import com.ragagent.session.controller.vo.ChatHistoryKbStatsRespVo;
import com.ragagent.session.controller.vo.GenerateTitleRespVo;
import com.ragagent.session.controller.vo.MessageSearchGroupItemVo;
import com.ragagent.session.controller.vo.MessageSearchRespVo;
import com.ragagent.session.controller.vo.MessageSuggestionRespVo;
import com.ragagent.session.controller.vo.SessionListItemVo;
import com.ragagent.session.controller.vo.SessionListRespVo;
import com.ragagent.session.controller.vo.SessionPinRespVo;
import com.ragagent.session.controller.vo.TemporaryDocumentRespVo;
import com.ragagent.session.dto.ArtifactView;
import com.ragagent.session.dto.ChatHistoryKbStats;
import com.ragagent.session.dto.MessageSearchGroupItem;
import com.ragagent.session.dto.MessageSearchResult;
import com.ragagent.session.dto.MessageSuggestionResponse;
import com.ragagent.session.dto.SessionListItem;
import com.ragagent.session.dto.SessionListResponse;
import com.ragagent.session.dto.TemporaryDocumentResponse;
import java.util.ArrayList;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.ReportingPolicy;
import org.mapstruct.factory.Mappers;

/** 会话域响应 DTO 到 HTTP VO 的装配（MapStruct）。 */
@Mapper(unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface SessionAssembler {

    SessionAssembler INSTANCE = Mappers.getMapper(SessionAssembler.class);

    /** 装配产物元数据。 */
    ArtifactRespVo toArtifactVo(ArtifactView src);

    /** 批量装配产物元数据，保持原列表下标顺序；null → null。 */
    default List<ArtifactRespVo> toArtifactVoList(List<ArtifactView> src) {
        if (src == null) {
            return null;
        }
        List<ArtifactRespVo> out = new ArrayList<>(src.size());
        for (ArtifactView item : src) {
            out.add(toArtifactVo(item));
        }
        return out;
    }

    /** 装配聊天历史知识库统计。 */
    ChatHistoryKbStatsRespVo toChatHistoryKbStatsVo(ChatHistoryKbStats src);

    /** 装配消息搜索响应；空结果的 items 是空数组而非 null。 */
    default MessageSearchRespVo toMessageSearchVo(MessageSearchResult src) {
        if (src == null) {
            return null;
        }
        List<MessageSearchGroupItem> items = src.getItems();
        List<MessageSearchGroupItemVo> voItems = null;
        if (items != null) {
            voItems = new ArrayList<>(items.size());
            for (MessageSearchGroupItem item : items) {
                voItems.add(toSearchItemVo(item));
            }
        }
        return new MessageSearchRespVo(voItems, src.getTotal());
    }

    /** 装配消息建议集合。 */
    MessageSuggestionRespVo toSuggestionVo(MessageSuggestionResponse src);

    /** 装配会话分页响应。 */
    default SessionListRespVo toSessionListVo(SessionListResponse src) {
        if (src == null) {
            return null;
        }
        List<SessionListItem> items = src.items();
        List<SessionListItemVo> voItems = null;
        if (items != null) {
            voItems = new ArrayList<>(items.size());
            for (SessionListItem item : items) {
                voItems.add(toSessionItemVo(item));
            }
        }
        return new SessionListRespVo(voItems, src.page(), src.pageSize(), src.total());
    }

    /** 装配置顶状态。 */
    static SessionPinRespVo toPinVo(boolean pinned) {
        return new SessionPinRespVo(pinned);
    }

    /** 装配生成标题响应。 */
    static GenerateTitleRespVo toGenerateTitleVo(String title) {
        return new GenerateTitleRespVo(title);
    }

    /** 装配会话附件。 */
    TemporaryDocumentRespVo toTemporaryDocumentVo(TemporaryDocumentResponse src);

    /** 批量装配会话附件，保持原有顺序；null → null。 */
    default List<TemporaryDocumentRespVo> toTemporaryDocumentVoList(
            List<TemporaryDocumentResponse> src) {
        if (src == null) {
            return null;
        }
        List<TemporaryDocumentRespVo> out = new ArrayList<>(src.size());
        for (TemporaryDocumentResponse item : src) {
            out.add(toTemporaryDocumentVo(item));
        }
        return out;
    }

    /** 装配消息搜索分组条目。 */
    MessageSearchGroupItemVo toSearchItemVo(MessageSearchGroupItem src);

    /** 装配会话列表条目。 */
    SessionListItemVo toSessionItemVo(SessionListItem src);
}
