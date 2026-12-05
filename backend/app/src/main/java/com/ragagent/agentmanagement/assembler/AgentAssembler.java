package com.ragagent.agentmanagement.assembler;

import com.ragagent.agentmanagement.controller.vo.AgentListRespVo;
import com.ragagent.agentmanagement.controller.vo.AgentViewRespVo;
import com.ragagent.agentmanagement.dto.AgentResponses;
import com.ragagent.agentmanagement.dto.AgentView;
import java.util.ArrayList;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.factory.Mappers;

/** 智能体视图到 HTTP VO 的装配（MapStruct）。 */
@Mapper
public interface AgentAssembler {

    AgentAssembler INSTANCE = Mappers.getMapper(AgentAssembler.class);

    /** 装配单个智能体。 */
    AgentViewRespVo toVo(AgentView src);

    /** 批量装配，保持原有顺序；null → null。 */
    default List<AgentViewRespVo> toVoList(List<AgentView> src) {
        if (src == null) {
            return null;
        }
        List<AgentViewRespVo> out = new ArrayList<>(src.size());
        for (AgentView item : src) {
            out.add(toVo(item));
        }
        return out;
    }

    /** 装配清单载荷；{@code disabledOwnAgentIds} 的空值兜底已在构造侧完成。 */
    default AgentListRespVo toListVo(AgentResponses.AgentListPayload src) {
        if (src == null) {
            return null;
        }
        return new AgentListRespVo(toVoList(src.agents()), src.disabledOwnAgentIds());
    }
}
