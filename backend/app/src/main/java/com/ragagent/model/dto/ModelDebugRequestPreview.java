package com.ragagent.model.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.Map;

/**
 * 调试请求预览（只含非密字段）。键序＝声明序（与旧 TreeMap 字母序一致）；
 * 未给出的可选字段不输出。
 */
public record ModelDebugRequestPreview(
        @JsonInclude(JsonInclude.Include.NON_NULL) List<String> customHeaderNames,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<String> documents,
        @JsonInclude(JsonInclude.Include.NON_NULL) FileInfo file,
        String input,
        @JsonInclude(JsonInclude.Include.NON_NULL) Map<String, String> modelExtraConfig,
        String modelId,
        String modelName,
        String modelType,
        Options options,
        String provider,
        String source) {

    /** 文件元信息（不输出内容）。 */
    public record FileInfo(String name, long size) {
    }

    /** 调试选项（null 表示未显式给出）。 */
    public record Options(
            @JsonInclude(JsonInclude.Include.NON_EMPTY) String systemPrompt,
            @JsonInclude(JsonInclude.Include.NON_NULL) Double temperature,
            @JsonInclude(JsonInclude.Include.NON_NULL) Double topP,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer maxTokens,
            @JsonInclude(JsonInclude.Include.NON_NULL) Boolean thinking) {
    }
}
