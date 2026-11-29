package com.ragagent.session.controller.vo;

import com.fasterxml.jackson.annotation.JsonInclude;

/** steer 删除回执：gone 只出 status；删除/已注入出 removed+status+steerId。 */
public record SteerDeleteRespVo(
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean removed,
        String status,
        @JsonInclude(JsonInclude.Include.NON_NULL) String steerId) {
}
