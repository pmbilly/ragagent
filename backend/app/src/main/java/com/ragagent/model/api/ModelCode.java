package com.ragagent.model.api;

import com.ragagent.framework.error.DomainCode;

/**
 * model 域业务码（模块号 006）：模型 CRUD、凭据、调试端点与 Ollama 管理。
 *
 * <p>调试端点的选项校验按字段拆码（同一段文案一个码）；连接/调试执行的失败由
 * model-runtime 的业务码承载。SSRF 拦截保留白名单指引，不用通用文案覆盖。</p>
 */
public enum ModelCode implements DomainCode {

    // ── 模型 CRUD ──
    /** 400 Workspace ID cannot be empty */
    WORKSPACE_ID_REQUIRED(1001006001, 400, 1000),
    /** 400 Model ID cannot be empty */
    MODEL_ID_REQUIRED(1001006002, 400, 1000),
    /** 404 Model not found */
    MODEL_NOT_FOUND(1001006003, 404, 1003),
    /** 500 model ID cannot be empty（服务层状态闸门面，旧对外码 1000） */
    MODEL_ID_REQUIRED_INTERNAL(1001006004, 500, 1000),
    /** 500 model is currently downloading */
    MODEL_DOWNLOADING(1001006005, 500, 1007),
    /** 500 model download failed */
    MODEL_DOWNLOAD_FAILED(1001006006, 500, 1007),
    /** 500 abnormal model status */
    MODEL_STATUS_ABNORMAL(1001006007, 500, 1007),
    /** 403 only system administrators can update builtin models */
    BUILTIN_UPDATE_FORBIDDEN(1001006008, 403, 1002),
    /** 403 only system administrators can modify builtin model credentials */
    BUILTIN_CREDENTIALS_FORBIDDEN(1001006009, 403, 1002),
    /** 400 unknown credential field: {0} */
    CREDENTIAL_FIELD_UNKNOWN(1001006010, 400, 1000),
    /** 500 unknown credential field: {0}（服务层清除面，旧对外码 1000） */
    CREDENTIAL_FIELD_UNKNOWN_INTERNAL(1001006011, 500, 1000),
    /** 400 builtin models cannot be deleted */
    BUILTIN_DELETE_FORBIDDEN(1001006012, 400, 1000),
    /** 400 model is used by {0}; reconfigure or remove those references before deleting */
    MODEL_IN_USE(1001006013, 400, 2300),
    /** 400 {0} failed the security check. If the address is trusted, add its host to SSRF_WHITELIST_EXTRA on the server. */
    SSRF_BLOCKED(1001006014, 400, 1000),

    // ── 调试端点 ──
    /** 400 input is too long */
    DEBUG_INPUT_TOO_LONG(1001006015, 400, 1000),
    /** 400 documents cannot exceed 100 items */
    DEBUG_DOCUMENTS_TOO_MANY(1001006016, 400, 1000),
    /** 400 file cannot exceed {0} MB */
    DEBUG_FILE_TOO_LARGE(1001006017, 400, 1000),
    /** 400 failed to read uploaded file */
    DEBUG_FILE_READ_FAILED(1001006018, 400, 1000),
    /** 400 unsupported model type */
    DEBUG_MODEL_TYPE_UNSUPPORTED(1001006019, 400, 1000),
    /** 400 query cannot be empty */
    DEBUG_QUERY_REQUIRED(1001006020, 400, 1000),
    /** 400 input cannot be empty */
    DEBUG_INPUT_REQUIRED(1001006021, 400, 1000),
    /** 400 query and documents cannot be empty */
    DEBUG_QUERY_DOCUMENTS_REQUIRED(1001006022, 400, 1000),
    /** 400 image file is required */
    DEBUG_IMAGE_REQUIRED(1001006023, 400, 1000),
    /** 400 audio file is required */
    DEBUG_AUDIO_REQUIRED(1001006024, 400, 1000),
    /** 400 invalid options: malformed JSON */
    DEBUG_OPTIONS_MALFORMED(1001006025, 400, 1000),
    /** 400 invalid options: expected a JSON object */
    DEBUG_OPTIONS_OBJECT_REQUIRED(1001006026, 400, 1000),
    /** 400 invalid options: systemPrompt must be a string */
    DEBUG_OPTION_SYSTEM_PROMPT_TYPE(1001006027, 400, 1000),
    /** 400 invalid options: temperature must be a number */
    DEBUG_OPTION_TEMPERATURE_TYPE(1001006028, 400, 1000),
    /** 400 invalid options: topP must be a number */
    DEBUG_OPTION_TOP_P_TYPE(1001006029, 400, 1000),
    /** 400 invalid options: maxTokens must be an integer */
    DEBUG_OPTION_MAX_TOKENS_TYPE(1001006030, 400, 1000),
    /** 400 invalid options: thinking must be a boolean */
    DEBUG_OPTION_THINKING_TYPE(1001006031, 400, 1000),
    /** 400 maxTokens must be between 1 and 8192 */
    DEBUG_MAX_TOKENS_RANGE(1001006032, 400, 1000),
    /** 400 temperature must be between 0 and 2 */
    DEBUG_TEMPERATURE_RANGE(1001006033, 400, 1000),
    /** 400 topP must be greater than 0 and at most 1 */
    DEBUG_TOP_P_RANGE(1001006034, 400, 1000),
    /** 400 documents must be a JSON string array */
    DEBUG_DOCUMENTS_FORMAT(1001006035, 400, 1000),
    /** 400 field ''{0}'' is required */
    FIELD_REQUIRED(1001006036, 400, 1000),

    // ── Ollama 管理 ──
    /** 500 failed to list Ollama models */
    OLLAMA_LIST_FAILED(1001006037, 500, 1007),
    /** 500 failed to check Ollama model status */
    OLLAMA_STATUS_FAILED(1001006038, 500, 1007),
    /** 400 task ID cannot be empty */
    OLLAMA_TASK_ID_REQUIRED(1001006039, 400, 1000),
    /** 404 download task not found */
    OLLAMA_TASK_NOT_FOUND(1001006040, 404, 1003),
    /** 500 Ollama service is unavailable */
    OLLAMA_UNAVAILABLE(1001006041, 500, 1007);

    private final int code;
    private final int httpStatus;
    private final int legacyResponseCode;

    ModelCode(int code, int httpStatus, int legacyResponseCode) {
        this.code = code;
        this.httpStatus = httpStatus;
        this.legacyResponseCode = legacyResponseCode;
    }

    @Override
    public int code() {
        return code;
    }

    /** 该场景的 HTTP 语义（BizException.of 调用方的标准状态）。 */
    public int httpStatus() {
        return httpStatus;
    }

    /** 映射后的对外响应码。 */
    public int legacyResponseCode() {
        return legacyResponseCode;
    }
}
