package com.ragagent.session.api;

import com.ragagent.framework.error.DomainCode;

/**
 * session 域业务码（模块号 018）：会话与消息、产物下载、续传流、停止与 steer、
 * 临时附件、QA 请求解析、标题生成与消息建议。
 *
 * <p>同一句英文在不同端点对应不同 HTTP/对外码时按端点拆码（如 {@code Session not found}
 * 的 404 与 {@code session not found} 的小写面）；停止与 steer 的冲突/不可用语义
 * 沿用原有状态码。上游解析诊断（Jackson / data URL / 存储）只进日志，对外用稳定文案。</p>
 */
public enum SessionCode implements DomainCode {

    // ── 会话与消息 ──
    /** 400 invalid session id */
    SESSION_ID_INVALID(1001018001, 400, 1000),
    /** 401 Unauthorized */
    UNAUTHORIZED(1001018002, 401, 1001),
    /** 404 session not found */
    SESSION_NOT_FOUND(1001018003, 404, 1003),
    /** 404 Session not found */
    SESSION_NOT_FOUND_UPPER(1001018004, 404, 1003),
    /** 500 internal error */
    INTERNAL_ERROR(1001018005, 500, 1007),
    /** 404 message not found */
    MESSAGE_NOT_FOUND(1001018006, 404, 1003),
    /** 404 record not found */
    RECORD_NOT_FOUND(1001018007, 404, 1003),
    /** 400 Session ID is required */
    SESSION_ID_REQUIRED(1001018008, 400, 1000),
    /** 400 message_id is required */
    MESSAGE_ID_REQUIRED(1001018009, 400, 1000),
    /** 404 Message not found */
    MESSAGE_NOT_FOUND_UPPER(1001018010, 404, 1003),
    /** 403 Message does not belong to this session */
    MESSAGE_NOT_IN_SESSION(1001018011, 403, 1002),
    /** 403 Access denied */
    ACCESS_DENIED(1001018012, 403, 1002),
    /** 500 Failed to write stop event */
    STOP_EVENT_WRITE_FAILED(1001018013, 500, 1007),
    /** 400 ids are required when deleteAll is false */
    DELETE_IDS_REQUIRED(1001018014, 400, 1000),
    /** 400 no valid session IDs provided */
    NO_VALID_SESSION_IDS(1001018015, 400, 1000),

    // ── 产物 ──
    /** 400 session_id and message_id are required */
    SESSION_AND_MESSAGE_REQUIRED(1001018016, 400, 1000),
    /** 400 session_id, message_id and index are required */
    SESSION_MESSAGE_INDEX_REQUIRED(1001018017, 400, 1000),
    /** 400 invalid artifact index */
    ARTIFACT_INDEX_INVALID(1001018018, 400, 1000),
    /** 404 artifact index out of range */
    ARTIFACT_INDEX_OUT_OF_RANGE(1001018019, 404, 1003),
    /** 404 artifact storage path missing */
    ARTIFACT_PATH_MISSING(1001018020, 404, 1003),
    /** 404 artifact not accessible */
    ARTIFACT_NOT_ACCESSIBLE(1001018021, 404, 1003),

    // ── 续传流 ──
    /** 400 Missing message ID */
    STREAM_MESSAGE_ID_REQUIRED(1001018022, 400, 1000),
    /** 500 Failed to get stream data */
    STREAM_LOAD_FAILED(1001018023, 500, 1007),

    // ── 会话服务 ──
    /** 500 tenant ID is required */
    TENANT_ID_REQUIRED(1001018024, 500, 1007),
    /** 500 listing channel sessions requires tenant admin or owner role */
    CHANNEL_LIST_ADMIN_REQUIRED(1001018025, 500, 1007),
    /** 500 session id is required */
    SESSION_ID_REQUIRED_INTERNAL(1001018026, 500, 1007),
    /** 500 session ids are required */
    SESSION_IDS_REQUIRED_INTERNAL(1001018027, 500, 1007),
    /** 500 session cannot be empty */
    SESSION_EMPTY(1001018028, 500, 1007),
    /** 500 no user message found */
    TITLE_USER_MESSAGE_MISSING(1001018029, 500, 1007),
    /** 500 no KnowledgeQA model available for title generation */
    TITLE_MODEL_MISSING(1001018030, 500, 1007),
    /** 500 failed to get title model */
    TITLE_MODEL_CALL_FAILED(1001018031, 500, 1007),
    /** 500 failed to generate title */
    TITLE_GENERATION_FAILED(1001018032, 500, 1007),
    /** 500 record not found（标题生成缺 user 消息） */
    RECORD_NOT_FOUND_INTERNAL(1001018095, 500, 1007),

    // ── 消息建议 ──
    /** 400 invalid request body */
    REQUEST_BODY_INVALID(1001018033, 400, 1000),
    /** 404 suggestions not found */
    SUGGESTIONS_NOT_FOUND(1001018034, 404, 1003),
    /** 500 message suggestion operation failed */
    SUGGESTION_OPERATION_FAILED(1001018035, 500, 1007),
    /** 400 follow-up suggestions require a completed assistant message */
    SUGGESTION_COMPLETED_ASSISTANT_REQUIRED(1001018036, 400, 1000),
    /** 400 suggestion regeneration is not allowed */
    SUGGESTION_REGENERATE_NOT_ALLOWED(1001018037, 400, 1000),
    /** 400 invalid suggestion event type */
    SUGGESTION_EVENT_TYPE_INVALID(1001018038, 400, 1000),
    /** 400 question does not belong to suggestion set */
    SUGGESTION_QUESTION_MISMATCH(1001018039, 400, 1000),
    /** 400 click event requires question_id */
    SUGGESTION_QUESTION_REQUIRED(1001018040, 400, 1000),
    /** 500 suggestion model is not configured */
    SUGGESTION_MODEL_MISSING(1001018091, 500, 1007),

    // ── 历史 ──
    /** 400 beforeTime must be an RFC3339 time */
    BEFORE_TIME_INVALID(1001018041, 400, 1000),

    // ── QA 请求 ──
    /** 400 Query content cannot be empty */
    QA_QUERY_REQUIRED(1001018042, 400, 1000),
    /** 400 At least one knowledge_base_id, knowledge_base_ids, knowledge_ids, or scoped tag must be provided */
    QA_KNOWLEDGE_TARGET_REQUIRED(1001018043, 400, 1000),
    /** 404 Shared agent not found */
    QA_SHARED_AGENT_NOT_FOUND(1001018044, 404, 1003),
    /** 400 Image upload is not enabled for this agent */
    QA_IMAGE_UPLOAD_DISABLED(1001018045, 400, 1000),
    /** 400 image decode failed */
    QA_IMAGE_DECODE_FAILED(1001018046, 400, 1000),
    /** 400 image decode failed: empty payload */
    QA_IMAGE_EMPTY(1001018047, 400, 1000),
    /** 400 image exceeds size limit of {0} bytes */
    QA_IMAGE_TOO_LARGE(1001018048, 400, 1000),
    /** 500 failed to save image */
    QA_IMAGE_SAVE_FAILED(1001018049, 500, 1007),
    /** 400 attachment {0} decode failed */
    QA_ATTACHMENT_DECODE_FAILED(1001018050, 400, 1000),
    /** 400 attachment {0} is invalid */
    QA_ATTACHMENT_INVALID(1001018051, 400, 1000),
    /** 400 attachment {0} was not found in this session */
    QA_ATTACHMENT_NOT_FOUND(1001018052, 400, 1000),
    /** 400 file type {0} is not supported by this agent */
    QA_FILE_TYPE_UNSUPPORTED(1001018053, 400, 1000),
    /** 400 invalid suggestion attribution */
    QA_SUGGESTION_ATTRIBUTION_INVALID(1001018054, 400, 1000),
    /** 400 agent_id is required when agent mode is enabled */
    QA_AGENT_ID_REQUIRED(1001018055, 400, 1000),
    /** 400 tags without a knowledge base scope must be mentioned with a knowledge base */
    QA_TAG_SCOPE_REQUIRED(1001018056, 400, 1000),
    /** 400 field '{0}' is required */
    QA_FIELD_REQUIRED(1001018094, 400, 1000),

    // ── 轮次 ──
    /** 500 failed to persist turn */
    TURN_PERSIST_FAILED(1001018057, 500, 1007),
    /** 409 another turn is already running in this session */
    TURN_ALREADY_RUNNING(1001018058, 409, 1005),
    /** 503 Failed to publish running turn */
    TURN_PUBLISH_FAILED(1001018059, 503, 1008),
    /** 500 knowledge search pipeline failed */
    QA_PIPELINE_FAILED(1001018060, 500, 1007),

    // ── steer ──
    /** 400 query must not be empty */
    STEER_QUERY_REQUIRED(1001018061, 400, 1000),
    /** 400 query too long */
    STEER_QUERY_TOO_LONG(1001018062, 400, 1000),
    /** 400 invalid steerId */
    STEER_ID_INVALID(1001018063, 400, 1000),
    /** 400 too many queued messages for the running turn */
    STEER_QUEUE_FULL(1001018064, 400, 1000),
    /** 400 invalid delivery "{0}" (want inject or after) */
    STEER_DELIVERY_INVALID(1001018065, 400, 1000),
    /** 409 steerId already belongs to another message */
    STEER_ID_CONFLICT(1001018066, 409, 1005),
    /** 409 The active turn changed; retry the message */
    STEER_TURN_CHANGED(1001018067, 409, 1005),
    /** 500 Failed to queue message */
    STEER_QUEUE_FAILED(1001018068, 500, 1007),
    /** 500 Failed to update queued message */
    STEER_UPDATE_FAILED(1001018069, 500, 1007),
    /** 500 Failed to delete queued message */
    STEER_DELETE_FAILED(1001018070, 500, 1007),
    /** 404 Queued message not found */
    STEER_QUEUED_NOT_FOUND(1001018071, 404, 1003),
    /** 503 Failed to look up running turn */
    STEER_LIVE_RUN_LOOKUP_FAILED(1001018072, 503, 1008),
    /** 503 Failed to look up previous delivery */
    STEER_PREVIOUS_LOOKUP_FAILED(1001018073, 503, 1008),
    /** 500 Failed to check steer queue */
    STEER_QUEUE_CHECK_FAILED(1001018074, 500, 1007),
    /** 500 Failed to load queued messages */
    STEER_QUEUE_LOAD_FAILED(1001018075, 500, 1007),

    // ── 临时附件 ──
    /** 400 invalid attachment upload: request Content-Type isn't multipart/form-data */
    TEMP_MULTIPART_REQUIRED(1001018076, 400, 1000),
    /** 400 invalid attachment upload: http: no such file */
    TEMP_FILE_FIELD_MISSING(1001018077, 400, 1000),
    /** 400 file type is not supported by this agent */
    TEMP_FILE_TYPE_UNSUPPORTED(1001018078, 400, 1000),
    /** 400 audio upload is not enabled or no ASR model is configured */
    TEMP_AUDIO_DISABLED(1001018079, 400, 1000),
    /** 400 failed to open attachment */
    TEMP_ATTACHMENT_OPEN_FAILED(1001018080, 400, 1000),
    /** 400 invalid attachment upload: http: request body too large */
    TEMP_BODY_TOO_LARGE(1001018081, 400, 1000),
    /** 404 Attachment not found */
    TEMP_ATTACHMENT_NOT_FOUND(1001018082, 404, 1003),
    /** 400 Attachment ID cannot be empty */
    TEMP_ATTACHMENT_ID_REQUIRED(1001018083, 400, 1000),
    /** 500 Failed to retrieve attachment */
    TEMP_ATTACHMENT_RETRIEVE_FAILED(1001018084, 500, 1007),
    /** 400 invalid attachment scope */
    TEMP_SCOPE_INVALID(1001018085, 400, 1000),
    /** 400 invalid characters in file name */
    TEMP_FILE_NAME_INVALID(1001018086, 400, 1000),
    /** 400 unsupported file type: {0} */
    TEMP_FILE_TYPE_UNKNOWN(1001018087, 400, 1000),
    /** 400 file size must be between 1 byte and {0}MB */
    TEMP_FILE_SIZE_INVALID(1001018089, 400, 1000),
    /** 400 file exceeds size limit of {0}MB */
    TEMP_FILE_TOO_LARGE(1001018088, 400, 1000),
    /** 500 failed to create attachment record */
    TEMP_RECORD_CREATE_FAILED(1001018090, 500, 1007),

    // ── 资源 URL 模式 ──
    /** 403 resource_urls=public is not available for a knowledge-base-restricted API key */
    RESOURCE_MODE_FORBIDDEN(1001018092, 403, 1002),
    /** 400 invalid resource_urls value "{0}": expected "handle" or "public" */
    RESOURCE_MODE_INVALID(1001018093, 400, 1000),

    // ── 分页详情 ──
    /** 400 {0}: must be an integer */
    DETAIL_FIELD_TYPE(1001018096, 400, 1000),
    /** 400 {0}: must be a positive integer */
    DETAIL_FIELD_POSITIVE(1001018097, 400, 1000),
    /** 400 {0}: must not exceed {1} */
    DETAIL_FIELD_MAX(1001018098, 400, 1000),

    // ── 附件上传批量校验 ──
    /** 400 at most {0} attachments are allowed per request */
    QA_ATTACHMENT_COUNT_EXCEEDED(1001018099, 400, 1000),
    /** 400 attachment {0} exceeds size limit of {1} bytes */
    QA_ATTACHMENT_TOO_LARGE(1001018100, 400, 1000),
    /** 400 attachments exceed total request limit of {0} bytes */
    QA_ATTACHMENT_TOTAL_TOO_LARGE(1001018101, 400, 1000),
    /** 404 Incomplete message not found */
    INCOMPLETE_MESSAGE_NOT_FOUND(1001018102, 404, 1003),
    /** 404 No stream events found */
    NO_STREAM_EVENTS(1001018103, 404, 1003);

    private final int code;
    private final int httpStatus;
    private final int legacyResponseCode;

    SessionCode(int code, int httpStatus, int legacyResponseCode) {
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
