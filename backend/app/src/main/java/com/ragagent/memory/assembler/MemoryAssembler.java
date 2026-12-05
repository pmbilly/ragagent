package com.ragagent.memory.assembler;

import com.ragagent.framework.pagination.PageResult;
import com.ragagent.memory.controller.vo.MemoryConsolidationRespVo;
import com.ragagent.memory.controller.vo.MemoryDocRespVo;
import com.ragagent.memory.controller.vo.MemoryExportRespVo;
import com.ragagent.memory.controller.vo.MemoryItemRespVo;
import com.ragagent.memory.controller.vo.MemoryListRespVo;
import com.ragagent.memory.controller.vo.MemoryTopicRespVo;
import com.ragagent.memory.dto.MemoryConsolidationResult;
import com.ragagent.memory.dto.MemoryDocView;
import com.ragagent.memory.dto.MemoryExportResponse;
import com.ragagent.memory.dto.MemoryItemResponse;
import com.ragagent.memory.dto.MemoryTopicView;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.mapstruct.Mapper;
import org.mapstruct.ReportingPolicy;
import org.mapstruct.factory.Mappers;

/** 记忆域对象到 HTTP 响应 VO 的装配（MapStruct）。 */
@Mapper(unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface MemoryAssembler {

    MemoryAssembler INSTANCE = Mappers.getMapper(MemoryAssembler.class);

    /** 装配单个条目。 */
    MemoryItemRespVo toItemVo(MemoryItemResponse src);

    /** 批量装配条目，保持原有顺序；null → null。 */
    default List<MemoryItemRespVo> toItemVoList(List<MemoryItemResponse> src) {
        if (src == null) {
            return null;
        }
        List<MemoryItemRespVo> out = new ArrayList<>(src.size());
        for (MemoryItemResponse item : src) {
            out.add(toItemVo(item));
        }
        return out;
    }

    /** 装配导出结果；空仓库的 {@code items} 保持 null，不兜底成空列表。 */
    default MemoryExportRespVo toExportVo(MemoryExportResponse src) {
        if (src == null) {
            return null;
        }
        return new MemoryExportRespVo(
                toItemVoList(src.items()), src.total(), src.truncated());
    }

    /** 装配话题计数。 */
    MemoryTopicRespVo toTopicVo(MemoryTopicView src);

    /** 装配文档亲和度。 */
    MemoryDocRespVo toDocVo(MemoryDocView src);

    /** 装配回顾结果。 */
    MemoryConsolidationRespVo toConsolidationVo(MemoryConsolidationResult src);

    /**
     * 装配分页壳：页号与页大小由 offset/limit 换算，元素逐项换形。
     *
     * <p>元素列表为 null 时保持 null（端点级空列表语义由 service 保证）。</p>
     */
    static <S, V> MemoryListRespVo<V> toListVo(
            PageResult<S> page, Function<S, V> mapper, int limit, int offset) {
        List<S> items = page.items();
        List<V> voItems = items == null ? null : items.stream().map(mapper).toList();
        return new MemoryListRespVo<>(
                voItems, offset / limit + 1L, limit, page.total());
    }
}
