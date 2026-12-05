package com.ragagent.storage.assembler;

import com.ragagent.storage.controller.vo.StorageBackendRespVo;
import com.ragagent.storage.dto.StorageBackendResponse;
import java.util.ArrayList;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;

/** 存储后端响应 DTO 到 HTTP VO 的装配（MapStruct）。 */
@Mapper
public interface StorageBackendAssembler {

    StorageBackendAssembler INSTANCE = Mappers.getMapper(StorageBackendAssembler.class);

    /** 装配单个后端；配置节点原样透传。 */
    StorageBackendRespVo toVo(StorageBackendResponse src);

    /** 批量装配，保持原有顺序；null → null。 */
    default List<StorageBackendRespVo> toVoList(List<StorageBackendResponse> src) {
        if (src == null) {
            return null;
        }
        List<StorageBackendRespVo> out = new ArrayList<>(src.size());
        for (StorageBackendResponse item : src) {
            out.add(toVo(item));
        }
        return out;
    }
}
