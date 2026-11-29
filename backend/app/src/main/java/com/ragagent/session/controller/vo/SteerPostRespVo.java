package com.ragagent.session.controller.vo;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * steer 创建/注入回执：{@code status} 恒输出；new_run 只出 status，
 * 排队成功按 {assistantMessageId, delivery, status, steerId} 键序输出。
 */
public record SteerPostRespVo(
        @JsonInclude(JsonInclude.Include.NON_NULL) String assistantMessageId,
        @JsonInclude(JsonInclude.Include.NON_NULL) String delivery,
        String status,
        @JsonInclude(JsonInclude.Include.NON_NULL) String steerId) {
}
