package com.ragagent.knowledge.assembler;

import com.ragagent.framework.pagination.PageResult;
import com.ragagent.knowledge.controller.vo.*;
import com.ragagent.knowledge.dto.chunk.*;
import com.ragagent.knowledge.dto.faq.GeneratedQuestionResponse;
import java.util.List;
import java.util.function.Function;
import org.mapstruct.Mapper;
import org.mapstruct.ReportingPolicy;
import org.mapstruct.factory.Mappers;

/** 知识域分片相关对象的响应装配（MapStruct；只做字段搬运与空值处理）。 */
@Mapper(unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface ChunkAssembler {

    ChunkAssembler INSTANCE = Mappers.getMapper(ChunkAssembler.class);

    /** ChunkResponse -> ChunkRespVo。 */
    ChunkRespVo toVo(ChunkResponse src);

    /** ChunkRevisionResponse -> ChunkRevisionRespVo。 */
    ChunkRevisionRespVo toVo(ChunkRevisionResponse src);

    /** ChunkUpdateResponse -> ChunkUpdateRespVo。 */
    ChunkUpdateRespVo toVo(ChunkUpdateResponse src);

    /** GeneratedQuestionResponse -> GeneratedQuestionRespVo。 */
    GeneratedQuestionRespVo toVo(GeneratedQuestionResponse src);

    /** 批量装配，保持原有顺序；null → 空列表。 */
    static <S, T> List<T> toVoList(List<S> src, Function<S, T> mapper) {
        if (src == null) {
            return List.of();
        }
        return src.stream().map(mapper).toList();
    }

    /** 分页装配：页号与页大小原样透传。 */
    static <S, T> PageResult<T> toVoPage(PageResult<S> page, Function<S, T> mapper) {
        if (page == null) {
            return null;
        }
        return PageResult.of(
                toVoList(page.items(), mapper), page.total(), page.page(), page.pageSize());
    }
}
