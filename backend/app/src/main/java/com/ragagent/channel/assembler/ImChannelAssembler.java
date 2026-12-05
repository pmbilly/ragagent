package com.ragagent.channel.assembler;

import com.ragagent.channel.controller.vo.ImChannelOverviewRespVo;
import com.ragagent.channel.controller.vo.ImChannelRowRespVo;
import com.ragagent.channel.controller.vo.ImChannelSummaryRespVo;
import com.ragagent.channel.dto.ImChannelRows;
import java.util.ArrayList;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.ReportingPolicy;
import org.mapstruct.factory.Mappers;

/** IM 渠道响应 DTO 到 HTTP VO 的装配（MapStruct）。 */
@Mapper(unmappedTargetPolicy = ReportingPolicy.ERROR)
public interface ImChannelAssembler {

    ImChannelAssembler INSTANCE = Mappers.getMapper(ImChannelAssembler.class);

    /** 装配渠道资源行。 */
    ImChannelRowRespVo toChannelVo(ImChannelRows.ChannelRow src);

    /** 装配渠道列表行。 */
    ImChannelSummaryRespVo toSummaryVo(ImChannelRows.ChannelSummary src);

    /** 装配跨 agent 总览行。 */
    ImChannelOverviewRespVo toOverviewVo(ImChannelRows.ChannelOverview src);

    /** 批量装配总览行，保持原有顺序；null → null。 */
    default List<ImChannelOverviewRespVo> toOverviewVoList(
            List<ImChannelRows.ChannelOverview> src) {
        if (src == null) {
            return null;
        }
        List<ImChannelOverviewRespVo> out = new ArrayList<>(src.size());
        for (ImChannelRows.ChannelOverview item : src) {
            out.add(toOverviewVo(item));
        }
        return out;
    }

    /** 批量装配列表行，保持原有顺序；null → null。 */
    default List<ImChannelSummaryRespVo> toSummaryVoList(List<ImChannelRows.ChannelSummary> src) {
        if (src == null) {
            return null;
        }
        List<ImChannelSummaryRespVo> out = new ArrayList<>(src.size());
        for (ImChannelRows.ChannelSummary item : src) {
            out.add(toSummaryVo(item));
        }
        return out;
    }
}
