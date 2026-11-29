package com.ragagent.session.controller.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** steer 列表：无活轮时只剩 {@code items: []}；有活轮时先出 assistantMessageId。 */
public record SteerListRespVo(
        @JsonInclude(JsonInclude.Include.NON_NULL) String assistantMessageId,
        List<SteerQueueItemVo> items) {
}
