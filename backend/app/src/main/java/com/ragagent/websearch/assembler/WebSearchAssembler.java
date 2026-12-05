package com.ragagent.websearch.assembler;

import com.ragagent.websearch.controller.vo.WebSearchProviderRespVo;
import com.ragagent.websearch.controller.vo.WebSearchProviderTypeVo;
import com.ragagent.websearch.dto.WebSearchProviderResponse;
import com.ragagent.websearch.dto.WebSearchProviderTypes;
import java.util.ArrayList;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;

/** 搜索域响应 DTO 到 HTTP VO 的装配（MapStruct）。 */
@Mapper
public interface WebSearchAssembler {

    WebSearchAssembler INSTANCE = Mappers.getMapper(WebSearchAssembler.class);

    /** 装配提供方资源行。 */
    WebSearchProviderRespVo toProviderVo(WebSearchProviderResponse src);

    /** 批量装配提供方，保持原有顺序（空仓库是空列表）。 */
    default List<WebSearchProviderRespVo> toProviderVoList(List<WebSearchProviderResponse> src) {
        if (src == null) {
            return List.of();
        }
        List<WebSearchProviderRespVo> out = new ArrayList<>(src.size());
        for (WebSearchProviderResponse item : src) {
            out.add(toProviderVo(item));
        }
        return out;
    }

    /** 装配类型元数据列表，顺序即注册表声明序。 */
    default List<WebSearchProviderTypeVo> toTypeVoList(List<WebSearchProviderTypes.TypeInfo> src) {
        if (src == null) {
            return List.of();
        }
        List<WebSearchProviderTypeVo> out = new ArrayList<>(src.size());
        for (WebSearchProviderTypes.TypeInfo item : src) {
            out.add(toTypeVo(item));
        }
        return out;
    }

    /** 装配单个类型元数据。 */
    WebSearchProviderTypeVo toTypeVo(WebSearchProviderTypes.TypeInfo src);
}
