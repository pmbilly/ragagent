package com.ragagent.knowledge.assembler;

import com.ragagent.knowledge.controller.vo.FaqImportProgressRespVo;
import com.ragagent.knowledge.dto.faq.FaqImportProgress;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;
import org.mapstruct.ReportingPolicy;
import org.mapstruct.factory.Mappers;

/** FAQ 导入进度到 HTTP 响应 VO 的装配（MapStruct）。 */
@Mapper(unmappedTargetPolicy = ReportingPolicy.ERROR,
        nullValueIterableMappingStrategy = NullValueMappingStrategy.RETURN_NULL)
public interface FaqImportAssembler {

    FaqImportAssembler INSTANCE = Mappers.getMapper(FaqImportAssembler.class);

    /** 装配导入进度；三个明细列表逐元素换形，null 列表保持 null。 */
    FaqImportProgressRespVo toVo(FaqImportProgress progress);
}
