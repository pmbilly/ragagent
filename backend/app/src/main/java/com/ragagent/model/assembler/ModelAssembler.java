package com.ragagent.model.assembler;

import com.ragagent.model.controller.vo.ModelCredentialsRespVo;
import com.ragagent.model.controller.vo.ModelDebugRespVo;
import com.ragagent.model.controller.vo.ModelDetailRespVo;
import com.ragagent.model.controller.vo.ModelProviderRespVo;
import com.ragagent.model.dto.ModelCredentialsResponse;
import com.ragagent.model.dto.ModelDebugResult;
import com.ragagent.model.dto.ModelDetailResponse;
import com.ragagent.model.dto.ModelProviderDto;
import java.util.ArrayList;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;

/** 模型域响应 DTO 到 HTTP VO 的装配（MapStruct）。 */
@Mapper
public interface ModelAssembler {

    ModelAssembler INSTANCE = Mappers.getMapper(ModelAssembler.class);

    /** 装配模型详情；凭据可见性由源 DTO 的 null 语义决定，此处原样透传。 */
    ModelDetailRespVo toDetailVo(ModelDetailResponse src);

    /** 批量装配模型详情，保持原有顺序；null → null。 */
    default List<ModelDetailRespVo> toDetailVoList(List<ModelDetailResponse> src) {
        if (src == null) {
            return null;
        }
        List<ModelDetailRespVo> out = new ArrayList<>(src.size());
        for (ModelDetailResponse item : src) {
            out.add(toDetailVo(item));
        }
        return out;
    }

    /** 装配提供方列表项。 */
    ModelProviderRespVo toProviderVo(ModelProviderDto src);

    /** 批量装配提供方列表项，保持注册表声明序；null → null。 */
    default List<ModelProviderRespVo> toProviderVoList(List<ModelProviderDto> src) {
        if (src == null) {
            return null;
        }
        List<ModelProviderRespVo> out = new ArrayList<>(src.size());
        for (ModelProviderDto item : src) {
            out.add(toProviderVo(item));
        }
        return out;
    }

    /** 装配凭据子资源。 */
    ModelCredentialsRespVo toCredentialsVo(ModelCredentialsResponse src);

    /** 装配调试结果；{@code rawResponse} 多态原样透传。 */
    ModelDebugRespVo toDebugVo(ModelDebugResult src);
}
