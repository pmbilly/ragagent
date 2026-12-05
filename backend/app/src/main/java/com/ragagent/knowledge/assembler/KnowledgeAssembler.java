package com.ragagent.knowledge.assembler;

import com.ragagent.knowledge.controller.vo.*;
import com.ragagent.knowledge.dto.TaskIdResponse;
import com.ragagent.knowledge.dto.chunk.*;
import com.ragagent.knowledge.dto.doc.*;
import com.ragagent.knowledge.dto.kb.*;
import com.ragagent.knowledge.dto.tag.*;
import java.util.List;
import java.util.function.Function;
import org.mapstruct.Mapper;
import org.mapstruct.ReportingPolicy;
import org.mapstruct.factory.Mappers;

/** 知识运营与检索相关响应的装配（MapStruct；只做字段搬运）。 */
@Mapper(unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface KnowledgeAssembler {

    KnowledgeAssembler INSTANCE = Mappers.getMapper(KnowledgeAssembler.class);

    /** {@code BatchTaskData} -> {@code BatchTaskRespVo}。 */
    BatchTaskRespVo toVo(BatchTaskData src);

    /** {@code FolderMoveResponse} -> {@code FolderMoveRespVo}。 */
    FolderMoveRespVo toVo(FolderMoveResponse src);

    /** {@code KnowledgeMoveProgress} -> {@code KnowledgeMoveProgressRespVo}。 */
    KnowledgeMoveProgressRespVo toVo(KnowledgeMoveProgress src);

    /** {@code MoveKnowledgeResponse} -> {@code MoveKnowledgeRespVo}。 */
    MoveKnowledgeRespVo toVo(MoveKnowledgeResponse src);

    /** {@code ReparseTaskData} -> {@code ReparseTaskDataRespVo}。 */
    ReparseTaskDataRespVo toVo(ReparseTaskData src);

    /** {@code KnowledgeResponse} -> {@code KnowledgeRespVo}。 */
    KnowledgeRespVo toVo(KnowledgeResponse src);

    /** 任务 id 响应。 */
    TaskIdRespVo toVo(TaskIdResponse src);

    /** 清空结果响应。 */
    ClearContentsRespVo toVo(ClearContentsResponse src);

    /** {@code CopyKnowledgeBaseResponse} -> {@code CopyKnowledgeBaseRespVo}。 */
    CopyKnowledgeBaseRespVo toVo(CopyKnowledgeBaseResponse src);

    /** {@code DuplicateKnowledgeBaseResponse} -> {@code DuplicateKnowledgeBaseRespVo}。 */
    DuplicateKnowledgeBaseRespVo toVo(DuplicateKnowledgeBaseResponse src);

    /** {@code KBCloneProgress} -> {@code KbCloneProgressRespVo}。 */
    KbCloneProgressRespVo toVo(KBCloneProgress src);

    /** {@code RebuildIndexResponse} -> {@code RebuildIndexRespVo}。 */
    RebuildIndexRespVo toVo(RebuildIndexResponse src);

    /** {@code KnowledgeTagResponse} -> {@code KnowledgeTagRespVo}。 */
    KnowledgeTagRespVo toVo(KnowledgeTagResponse src);

    /** {@code KnowledgeTagWithStats} -> {@code KnowledgeTagWithStatsRespVo}。 */
    KnowledgeTagWithStatsRespVo toVo(KnowledgeTagWithStats src);

    /** 检索响应：逐项装配。 */
    default KnowledgeSearchRespVo toVo(KnowledgeSearchResponse src) {
        if (src == null) {
            return null;
        }
        return new KnowledgeSearchRespVo(
                toVoList(src.items(), item -> toVo(item)), src.hasMore(), src.total());
    }

    /** 知识条目列表的分页响应。 */
    default KnowledgeListRespVo toVo(KnowledgeListResponse src) {
        if (src == null) {
            return null;
        }
        return new KnowledgeListRespVo(
                toVoList(src.items(), item -> toVo(item)), src.page(), src.pageSize(), src.total());
    }

    /** 列表装配，保持原有顺序；null → 空列表。 */
    static <S, T> List<T> toVoList(List<S> src, Function<S, T> mapper) {
        if (src == null) {
            return List.of();
        }
        return src.stream().map(mapper).toList();
    }
}
