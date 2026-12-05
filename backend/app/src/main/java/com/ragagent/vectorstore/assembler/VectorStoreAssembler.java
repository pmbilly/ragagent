package com.ragagent.vectorstore.assembler;

import com.ragagent.retrieval.api.VectorStoreEngineDescriptor;
import com.ragagent.retrieval.api.VectorStoreFieldDescriptor;
import com.ragagent.vectorstore.controller.vo.VectorStoreRespVo;
import com.ragagent.vectorstore.controller.vo.VectorStoreTypeVo;
import com.ragagent.vectorstore.dto.VectorStoreResponse;
import java.util.ArrayList;
import java.util.List;
import org.mapstruct.IterableMapping;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;
import org.mapstruct.factory.Mappers;

/** 向量库响应 DTO 到 HTTP VO 的装配（MapStruct）。 */
@Mapper
public interface VectorStoreAssembler {

    VectorStoreAssembler INSTANCE = Mappers.getMapper(VectorStoreAssembler.class);

    /** 装配向量库资源；配置已由源 DTO 掩码，此处原样透传。 */
    VectorStoreRespVo toVo(VectorStoreResponse src);

    /** 批量装配向量库，保持原有顺序。 */
    default List<VectorStoreRespVo> toVoList(List<VectorStoreResponse> src) {
        if (src == null) {
            return List.of();
        }
        List<VectorStoreRespVo> out = new ArrayList<>(src.size());
        for (VectorStoreResponse item : src) {
            out.add(toVo(item));
        }
        return out;
    }

    /** 装配类型元数据列表，顺序即引擎目录声明序。 */
    default List<VectorStoreTypeVo> toTypeVoList(List<VectorStoreEngineDescriptor> src) {
        if (src == null) {
            return List.of();
        }
        List<VectorStoreTypeVo> out = new ArrayList<>(src.size());
        for (VectorStoreEngineDescriptor item : src) {
            out.add(toTypeVo(item));
        }
        return out;
    }

    /** 装配单个类型元数据。 */
    VectorStoreTypeVo toTypeVo(VectorStoreEngineDescriptor src);

    /** 字段描述列表：null → null；逐项装配（null 项 → null）。 */
    @IterableMapping(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_NULL)
    List<VectorStoreTypeVo.FieldInfoVo> toFieldVoList(List<VectorStoreFieldDescriptor> src);
}
