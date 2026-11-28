package com.ragagent.initialization.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/** multimodal 预检结果：成功时 caption/ocr，失败时 message。 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MultimodalTestResponse(
        String caption, String ocr, String message, long processingTime, boolean success) {
}
