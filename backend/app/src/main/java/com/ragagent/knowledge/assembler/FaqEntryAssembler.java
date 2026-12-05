package com.ragagent.knowledge.assembler;

import com.ragagent.framework.pagination.PageResult;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.knowledge.controller.vo.FaqEntryRespVo;
import com.ragagent.knowledge.dto.faq.FaqEntry;
import java.util.ArrayList;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;
import org.mapstruct.ReportingPolicy;
import org.mapstruct.factory.Mappers;

/** 领域对象到 FAQ 响应 VO 的装配（MapStruct）。 */
@Mapper(unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface FaqEntryAssembler {

    FaqEntryAssembler INSTANCE = Mappers.getMapper(FaqEntryAssembler.class);

    /**
     * 装配条目响应。
     *
     * <p>命中信息（{@code match}）只在检索结果里出现，普通查询为空。</p>
     */
    @Mapping(target = "id", qualifiedByName = "idToString")
    FaqEntryRespVo toVo(FaqEntry entry);

    /** 批量装配，保持原有顺序。 */
    default List<FaqEntryRespVo> toVoList(List<FaqEntry> entries) {
        if (entries == null) {
            return List.of();
        }
        List<FaqEntryRespVo> out = new ArrayList<>(entries.size());
        for (FaqEntry entry : entries) {
            out.add(toVo(entry));
        }
        return out;
    }

    /** 分页装配：页号与页大小原样透传，只换元素形状。 */
    default PageResult<FaqEntryRespVo> toVoPage(PageResult<FaqEntry> page) {
        if (page == null) {
            return null;
        }
        return PageResult.of(
                toVoList(page.items()), page.total(), page.page(), page.pageSize());
    }

    /** long id → 十进制字符串。 */
    @Named("idToString")
    default String idToString(long id) {
        return IdCodec.format(id);
    }
}
