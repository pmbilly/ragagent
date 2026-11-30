package com.ragagent.knowledge.api;

import com.ragagent.framework.error.DomainCode;

/**
 * knowledge 域业务码（模块号 010）：知识库管理、文档与文件夹、标签、访问守卫、FAQ 条目与导入。
 *
 * <p>同场景多抛出点复用一码；不同端点的历史对外码不同时按端点拆码
 * （如标签越权既有 403 也有批量面的 400）。业务码即对外响应码。</p>
 */
public enum KnowledgeCode implements DomainCode {

    // ── 知识库 ──
    /** 400 Knowledge base ID cannot be empty */
    KB_ID_REQUIRED(1001010001, 400),
    /** 404 knowledge base not found */
    KB_NOT_FOUND(1001010002, 404),
    /** 404 Source knowledge base not found */
    SOURCE_KB_NOT_FOUND(1001010003, 404),
    /** 404 Target knowledge base not found */
    TARGET_KB_NOT_FOUND(1001010004, 404),
    /** 403 Permission denied to access this knowledge base */
    KB_ACCESS_DENIED(1001010005, 403),
    /** 403 No permission to operate on this knowledge base */
    KB_OPERATE_DENIED(1001010006, 403),
    /** 403 must own the resource or have the required role */
    KB_OWNERSHIP_REQUIRED(1001010007, 403),
    /** 403 Only knowledge base owner can delete */
    KB_DELETE_FORBIDDEN(1001010008, 403),
    /** 403 Only knowledge base owner can clear contents */
    KB_CLEAR_FORBIDDEN(1001010009, 403),
    /** 403 No permission to copy this knowledge base */
    KB_COPY_SOURCE_FORBIDDEN(1001010010, 403),
    /** 403 No permission to copy to this knowledge base */
    KB_COPY_TARGET_FORBIDDEN(1001010011, 403),
    /** 403 No permission to replace this knowledge base's contents */
    KB_REPLACE_FORBIDDEN(1001010012, 403),
    /** 403 No permission to rebuild this knowledge base */
    KB_REBUILD_FORBIDDEN(1001010013, 403),
    /** 403 No permission to duplicate this knowledge base */
    KB_DUPLICATE_FORBIDDEN(1001010014, 403),
    /** 403 No permission to modify this knowledge base */
    KB_WRITE_FORBIDDEN(1001010015, 403),
    /** 400 workspace context missing */
    WORKSPACE_CONTEXT_MISSING(1001010016, 400),
    /** 400 storage backend is unavailable */
    STORAGE_BACKEND_UNAVAILABLE(1001010017, 400),
    /** 400 vector store not found */
    VECTOR_STORE_BINDING_INVALID(1001010018, 400),
    /** 400 vector store is currently unavailable; check its connection configuration */
    VECTOR_STORE_UNAVAILABLE(1001010019, 400),
    /** 500 failed to verify vector store binding */
    VECTOR_STORE_VERIFY_FAILED(1001010020, 500),
    /** 400 at least one indexing strategy must be enabled */
    INDEXING_STRATEGY_REQUIRED(1001010021, 400),
    /** 404 KB clone task not found */
    CLONE_TASK_NOT_FOUND(1001010022, 404),
    /** 404 Knowledge move task not found */
    MOVE_TASK_NOT_FOUND(1001010023, 404),
    /** 500 failed to clone knowledge base configuration */
    CLONE_CONFIG_FAILED(1001010024, 500),
    /** 400 source and target knowledge bases must have the same type */
    KB_INCOMPATIBLE_TYPE(1001010025, 400),
    /** 400 source and target knowledge bases use different embedding models */
    KB_INCOMPATIBLE_EMBEDDING(1001010026, 400),
    /** 400 source and target knowledge bases use different vector stores; use reparse mode for moves */
    KB_INCOMPATIBLE_STORE(1001010027, 400),
    /** 400 unknown move mode: {0} */
    MOVE_MODE_INVALID(1001010028, 400),

    // ── 文档与任务 ──
    /** 400 Knowledge ID cannot be empty */
    KNOWLEDGE_ID_REQUIRED(1001010029, 400),
    /** 404 Knowledge not found */
    KNOWLEDGE_NOT_FOUND(1001010030, 404),
    /** 404 knowledge not found（批量写面按调用者空间取行） */
    KNOWLEDGE_ROW_NOT_FOUND(1001010140, 404),
    /** 400 invalid task ID */
    TASK_ID_INVALID(1001010031, 400),
    /** 400 Task ID cannot be empty */
    TASK_ID_REQUIRED(1001010032, 400),
    /** 404 task not found */
    TASK_NOT_FOUND(1001010033, 404),
    /** 400 queryText is required */
    SEARCH_QUERY_REQUIRED(1001010034, 400),
    /** 403 resource_urls=public is not available for a knowledge-base-restricted API key */
    RESOURCE_URL_MODE_FORBIDDEN(1001010035, 403),
    /** 400 invalid resource_urls value "{0}": expected "handle" or "public" */
    RESOURCE_URL_MODE_INVALID(1001010036, 400),
    /** 400 {0} failed the security check. If the address is trusted, add its host to SSRF_WHITELIST_EXTRA on the server. */
    URL_SSRF_BLOCKED(1001010037, 400),
    /** 400 page must be at least 1 */
    PAGE_POSITIVE(1001010038, 400),
    /** 400 pageSize must be between 1 and 1000 */
    PAGE_SIZE_RANGE(1001010039, 400),
    /** 400 status must be draft or publish */
    KNOWLEDGE_STATUS_INVALID(1001010040, 400),
    /** 400 file size must not exceed {0}MB */
    FILE_TOO_LARGE(1001010041, 400),
    /** 400 request content must not be empty */
    MANUAL_REQUEST_EMPTY(1001010042, 400),
    /** 400 content must not be empty */
    MANUAL_CONTENT_EMPTY(1001010043, 400),
    /** 400 content is too long (max 200000 characters) */
    MANUAL_CONTENT_TOO_LONG(1001010044, 400),
    /** 400 title contains invalid characters or is too long */
    MANUAL_TITLE_INVALID(1001010045, 400),
    /** 400 only manual knowledge can be edited online */
    MANUAL_ONLY_EDITABLE(1001010046, 400),
    /** 404 record not found */
    RECORD_NOT_FOUND(1001010047, 404),
    /** 500 invalid image info payload: {0} */
    IMAGE_INFO_INVALID(1001010048, 500),
    /** 400 Chunk ID cannot be empty */
    CHUNK_ID_REQUIRED(1001010136, 400),
    /** 500 chunk not found */
    CHUNK_NOT_FOUND(1001010049, 500),
    /** 403 chunk does not belong to its knowledge document */
    CHUNK_DOC_MISMATCH(1001010050, 403),
    /** 400 passage {0} contains invalid content */
    PASSAGE_INVALID(1001010051, 400),
    /** 400 parse already finished and cannot be cancelled */
    CANCEL_PARSE_FINISHED(1001010134, 400),
    /** 400 knowledge is being deleted and cannot be cancelled */
    CANCEL_PARSE_DELETING(1001010135, 400),

    // ── 文件夹 ──
    /** 400 knowledge_ids cannot be empty */
    FOLDER_IDS_EMPTY(1001010052, 400),
    /** 403 knowledge outside target KB */
    FOLDER_TARGET_OUTSIDE_KB(1001010053, 403),
    /** 400 source folder path must not be empty */
    FOLDER_SOURCE_REQUIRED(1001010054, 400),
    /** 400 target folder path must not be empty */
    FOLDER_TARGET_REQUIRED(1001010055, 400),
    /** 400 cannot move a folder into its own subdirectory */
    FOLDER_MOVE_INTO_SELF(1001010056, 400),
    /** 400 folder path contains invalid characters */
    FOLDER_PATH_INVALID(1001010057, 400),
    /** 400 resource ID cannot be empty */
    RESOURCE_ID_REQUIRED(1001010058, 400),
    /** 403 knowledge does not belong to its knowledge base */
    KNOWLEDGE_KB_MISMATCH(1001010059, 403),

    // ── 标签 ──
    /** 400 Knowledge base ID and tag name are required */
    TAG_KB_AND_NAME_REQUIRED(1001010060, 400),
    /** 409 tag name already exists */
    TAG_NAME_EXISTS(1001010061, 409),
    /** 400 Tag ID cannot be empty */
    TAG_ID_REQUIRED(1001010062, 400),
    /** 400 Tag name cannot be empty */
    TAG_NAME_REQUIRED(1001010063, 400),
    /** 400 tag is still referenced by knowledge or FAQ entries and cannot be deleted */
    TAG_IN_USE(1001010064, 400),
    /** 403 No permission to modify this tag */
    TAG_WRITE_FORBIDDEN(1001010065, 403),
    /** 404 tag not found */
    TAG_NOT_FOUND(1001010066, 404),
    /** 403 tag does not belong to the current knowledge base */
    TAG_NOT_IN_KB(1001010067, 403),
    /** 500 failed to delete data under the tag */
    TAG_DELETE_FAILED(1001010068, 500),
    /** 400 excluded entry ID must be a positive integer */
    EXCLUDE_ID_INVALID(1001010069, 400),
    /** 403 excluded entry does not belong to the current knowledge base */
    EXCLUDE_ENTRY_OUTSIDE_KB(1001010070, 403),
    /** 404 excluded entry not found */
    EXCLUDE_ENTRY_NOT_FOUND(1001010071, 404),
    /** 404 tag {0} not found */
    TAG_NOT_FOUND_BY_ID(1001010072, 404),
    /** 400 tag {0} does not belong to knowledge base {1} */
    TAG_OUTSIDE_KB_BY_ID(1001010073, 400),
    /** 400 tag {0} not found（批量标签面旧对外码 1000） */
    TAG_NOT_FOUND_BATCH(1001010133, 400),

    // ── 批量与路由守卫 ──
    /** 400 One or more knowledge entries not found */
    ENTRIES_NOT_FOUND(1001010074, 400),
    /** 400 Knowledge {0} does not belong to knowledge base {1} */
    ENTRY_OUTSIDE_KB(1001010075, 400),
    /** 400 {0} cannot be empty */
    BATCH_FIELD_REQUIRED(1001010076, 400),
    /** 400 too many ids (max 200 per batch) */
    BATCH_TOO_MANY_IDS(1001010077, 400),
    /** 409 knowledge has an unfinished move; retry the move first */
    MOVE_IN_PROGRESS(1001010078, 409),
    /** 400 {0} must be a valid JSON */
    JSON_PARAM_INVALID(1001010079, 400),
    /** 400 invalid batch reparse knowledge request parameters */
    REPARSE_PARAMS_INVALID(1001010080, 400),
    /** 400 no knowledge IDs provided for batch reparse */
    REPARSE_IDS_EMPTY(1001010081, 400),
    /** 400 some knowledge entries were not found（批量重解析面） */
    REPARSE_ENTRIES_NOT_FOUND(1001010137, 400),
    /** 400 Source and target knowledge base cannot be the same */
    MOVE_SAME_KB(1001010082, 400),
    /** 403 No permission to access source knowledge base */
    SOURCE_KB_ACCESS_DENIED(1001010083, 403),
    /** 403 No permission to access target knowledge base */
    TARGET_KB_ACCESS_DENIED(1001010084, 403),
    /** 400 Knowledge item {0} not found */
    MOVE_ITEM_NOT_FOUND(1001010085, 400),
    /** 400 Knowledge item {0} does not belong to the source knowledge base */
    MOVE_ITEM_OUTSIDE_SOURCE(1001010086, 400),
    /** 400 Knowledge item {0} is not in completed status (current: {1}) */
    MOVE_ITEM_NOT_COMPLETED(1001010087, 400),
    /** 400 missing search keyword: pass ?keyword=... or ?query=... */
    SEARCH_KEYWORD_REQUIRED(1001010088, 400),
    /** 400 offset must be a non-negative integer */
    OFFSET_INVALID(1001010089, 400),
    /** 400 limit must be between 1 and 100 */
    LIMIT_RANGE(1001010090, 400),
    /** 403 Permission denied to access this knowledge */
    KNOWLEDGE_ACCESS_DENIED(1001010091, 403),
    /** 403 some knowledge IDs are not accessible in the authorized scope */
    TAG_BATCH_SCOPE_DENIED(1001010092, 403),
    /** 403 knowledge {0} does not belong to authorized knowledge base */
    TAG_BATCH_KB_DENIED(1001010093, 403),

    // ── FAQ 条目 ──
    /** 400 this operation is only supported for FAQ knowledge bases */
    FAQ_KB_TYPE_REQUIRED(1001010094, 400),
    /** 400 answer_strategy must be 'all' or 'random' */
    FAQ_ANSWER_STRATEGY_INVALID(1001010095, 400),
    /** 400 standard question must not be empty */
    FAQ_STANDARD_QUESTION_REQUIRED(1001010096, 400),
    /** 400 at least one answer is required */
    FAQ_ANSWER_REQUIRED(1001010097, 400),
    /** 400 tagId must be an integer */
    FAQ_TAG_ID_INVALID(1001010098, 400),
    /** 400 is_enabled must be true or false */
    FAQ_ENABLED_INVALID(1001010099, 400),
    /** 400 entry_id must be an integer */
    FAQ_ENTRY_ID_INVALID(1001010100, 400),
    /** 400 entry ID must not be empty */
    FAQ_ENTRY_ID_REQUIRED(1001010101, 400),
    /** 400 FAQ entry ID must be a positive integer */
    FAQ_ENTRY_ID_POSITIVE(1001010102, 400),
    /** 404 FAQ entry not found */
    FAQ_ENTRY_NOT_FOUND(1001010103, 404),
    /** 403 No permission to operate on this FAQ entry */
    FAQ_ENTRY_FORBIDDEN(1001010104, 403),
    /** 400 only FAQ entries can be updated */
    FAQ_ONLY_UPDATABLE(1001010105, 400),
    /** 400 tag ID must be a positive integer */
    FAQ_TAG_ID_POSITIVE(1001010106, 400),
    /** 400 similar questions must not be empty */
    FAQ_SIMILAR_EMPTY(1001010107, 400),
    /** 400 failed to read FAQ metadata */
    FAQ_METADATA_MISSING(1001010108, 400),
    /** 400 select at least one FAQ entry to delete */
    FAQ_DELETE_EMPTY(1001010109, 400),
    /** 403 FAQ document does not belong to the current knowledge base */
    FAQ_DOC_OUTSIDE_KB(1001010110, 403),
    /** 403 FAQ entry does not belong to the current knowledge base */
    FAQ_ENTRY_OUTSIDE_KB(1001010132, 403),
    /** 409 a FAQ entry with the same standard question is being created; do not submit again */
    FAQ_CREATE_BUSY(1001010111, 409),

    // ── FAQ 重复校验 ──
    /** 400 similar question "{0}" must not equal the standard question */
    FAQ_SIMILAR_EQUALS_STANDARD(1001010112, 400),
    /** 400 duplicate similar question "{0}" */
    FAQ_SIMILAR_DUPLICATE(1001010113, 400),
    /** 400 negative question "{0}" must not equal the standard question */
    FAQ_NEGATIVE_EQUALS_STANDARD(1001010114, 400),
    /** 400 negative question "{0}" must not equal a similar question */
    FAQ_NEGATIVE_EQUALS_SIMILAR(1001010115, 400),
    /** 400 duplicate negative question "{0}" */
    FAQ_NEGATIVE_DUPLICATE(1001010116, 400),
    /** 400 the standard or similar question duplicates an existing entry */
    FAQ_QUESTION_DUPLICATE(1001010117, 400),
    /** 400 standard question "{0}" already exists */
    FAQ_STANDARD_EXISTS(1001010118, 400),
    /** 400 similar question "{0}" already exists */
    FAQ_SIMILAR_EXISTS(1001010119, 400),

    // ── FAQ 导入 ──
    /** 400 FAQ entries must not be empty */
    FAQ_IMPORT_EMPTY(1001010120, 400),
    /** 400 mode must be append or replace */
    FAQ_IMPORT_MODE_INVALID(1001010121, 400),
    /** 400 invalid task_id format */
    FAQ_IMPORT_TASK_ID_INVALID(1001010122, 400),
    /** 400 an import task is already running for this knowledge base (task ID: {0}); wait until it finishes */
    FAQ_IMPORT_RUNNING(1001010123, 400),
    /** 404 FAQ import task not found */
    FAQ_IMPORT_TASK_NOT_FOUND(1001010124, 404),
    /** 400 invalid display status, must be 'open' or 'close' */
    FAQ_DISPLAY_STATUS_INVALID(1001010125, 400),
    /** 404 FAQ knowledge not found in this knowledge base */
    FAQ_KNOWLEDGE_MISSING(1001010126, 404),
    /** 404 no FAQ import result found */
    FAQ_IMPORT_RESULT_MISSING(1001010127, 404),

    // ── 文件代理 ──
    /** 400 signed url unavailable */
    SIGNED_URL_UNAVAILABLE(1001010138, 400),
    /** 403 file does not belong to this knowledge base */
    FILE_OUTSIDE_KB(1001010139, 403),

    // ── 字段级详情 ──
    /** 400 {0}: type mismatch */
    DETAIL_FIELD_TYPE(1001010128, 400),
    /** 400 {0}: must be a positive integer */
    DETAIL_FIELD_POSITIVE(1001010129, 400),
    /** 400 {0}: must not be greater than {1} */
    DETAIL_FIELD_MAX(1001010130, 400),
    /** 400 {0}: must not be empty */
    DETAIL_FIELD_REQUIRED(1001010131, 400),

    // ── 分块读写与访问 ──
    /** 404 Chunk not found（读面与 URL 归属校验） */
    CHUNK_NOT_FOUND_READ(1001010141, 404),
    /** 404 chunk not found（写路径守卫） */
    CHUNK_NOT_FOUND_WRITE(1001010142, 404),
    /** 400 chunk not found（生成问题重生面按 400 抛出） */
    CHUNK_NOT_FOUND_REGENERATE(1001010143, 400),
    /** 409 Chunk was modified by another user; refresh and retry */
    CHUNK_REVISION_CONFLICT(1001010144, 409),
    /** 500 failed to update chunk */
    CHUNK_UPDATE_FAILED(1001010145, 500),
    /** 400 revision must be a non-negative integer */
    CHUNK_REVISION_INVALID(1001010146, 400),
    /** 400 failed to revert chunk */
    CHUNK_REVERT_FAILED(1001010147, 400),
    /** 400 Chunk ID is required */
    CHUNK_ID_MISSING(1001010148, 400),
    /** 400 Question ID is required */
    QUESTION_ID_REQUIRED(1001010149, 400),
    /** 500 failed to delete chunk */
    CHUNK_DELETE_FAILED(1001010150, 500),
    /** 403 No permission to access this chunk */
    CHUNK_ACCESS_DENIED(1001010151, 403),
    /** 403 chunk does not belong to its knowledge base */
    CHUNK_KB_MISMATCH(1001010152, 403),
    /** 403 parent chunk does not belong to its document */
    CHUNK_PARENT_DOC_MISMATCH(1001010153, 403),
    /** 403 child chunk does not belong to its document */
    CHUNK_CHILD_DOC_MISMATCH(1001010154, 403),
    /** 401 workspace context unavailable */
    WORKSPACE_CONTEXT_UNAVAILABLE(1001010155, 401),
    /** 400 record not found（回滚修订按 400 抛出） */
    RECORD_NOT_FOUND_BAD_REQUEST(1001010156, 400),

    // ── 生成问题 ──
    /** 400 question cannot be empty */
    QUESTION_REQUIRED(1001010157, 400),
    /** 500 failed to read chunk metadata */
    CHUNK_METADATA_READ_FAILED(1001010158, 500),
    /** 400 question not found */
    QUESTION_NOT_FOUND(1001010159, 400),
    /** 500 failed to write chunk metadata */
    CHUNK_METADATA_WRITE_FAILED(1001010160, 500),
    /** 500 failed to persist chunk */
    CHUNK_PERSIST_FAILED(1001010161, 500),
    /** 500 failed to sync chunk index */
    CHUNK_INDEX_SYNC_FAILED(1001010162, 500),
    /** 400 failed to get chunk */
    QUESTION_CHUNK_LOAD_FAILED(1001010163, 400),
    /** 400 failed to parse chunk metadata */
    QUESTION_METADATA_PARSE_FAILED(1001010164, 400),
    /** 400 no generated questions found for chunk {0} */
    QUESTION_LIST_EMPTY(1001010165, 400),
    /** 400 question with ID {0} not found in chunk {1} */
    QUESTION_NOT_IN_CHUNK(1001010166, 400),
    /** 400 failed to get knowledge base */
    QUESTION_KB_LOAD_FAILED(1001010167, 400),
    /** 400 failed to create retrieve engine */
    QUESTION_ENGINE_CREATE_FAILED(1001010168, 400),
    /** 400 failed to get embedding model */
    QUESTION_EMBEDDING_FAILED(1001010169, 400),
    /** 400 failed to set chunk metadata */
    QUESTION_METADATA_UPDATE_FAILED(1001010170, 400),
    /** 400 failed to update chunk（删除生成问题面） */
    QUESTION_UPDATE_FAILED(1001010171, 400),
    /** 400 questions can only be generated for text chunks */
    QUESTIONS_TEXT_CHUNK_ONLY(1001010172, 400),
    /** 400 chunk does not belong to its knowledge document（生成问题重生面） */
    CHUNK_DOC_MISMATCH_BAD_REQUEST(1001010173, 400),
    /** 400 summary model is required for question generation */
    SUMMARY_MODEL_REQUIRED_FOR_QUESTIONS(1001010174, 400),
    /** 400 model not found（生成问题模型解析失败） */
    QUESTION_MODEL_UNAVAILABLE(1001010175, 400),
    /** 500 failed to persist generated questions */
    QUESTIONS_PERSIST_FAILED(1001010176, 500),
    /** 400 generate questions prompt not configured */
    QUESTIONS_PROMPT_MISSING(1001010177, 400),
    /** 500 failed to generate questions */
    QUESTIONS_GENERATE_FAILED(1001010178, 500),

    // ── 索引 ──
    /** 500 model ID cannot be empty */
    EMBEDDING_MODEL_ID_REQUIRED(1001010179, 500),
    /** 404 Model not found */
    MODEL_NOT_FOUND(1001010180, 404),
    /** 400 failed to generate embeddings */
    EMBEDDING_GENERATION_FAILED(1001010181, 400),

    // ── 摘要 ──
    /** 400 insufficient text content for summary generation */
    SUMMARY_INSUFFICIENT_CONTENT(1001010182, 400),
    /** 400 summary model returned empty output */
    SUMMARY_EMPTY_OUTPUT(1001010183, 400),
    /** 400 summary refresh superseded */
    SUMMARY_REFRESH_STALE(1001010184, 400),
    /** 400 summary model is not configured */
    SUMMARY_MODEL_NOT_CONFIGURED(1001010185, 400),
    /** 400 failed to get chat model */
    SUMMARY_CHAT_MODEL_FAILED(1001010186, 400),
    /** 400 failed to verify summary freshness */
    SUMMARY_FRESHNESS_FAILED(1001010187, 400),
    /** 400 failed to verify summary fallback freshness */
    SUMMARY_FALLBACK_FRESHNESS_FAILED(1001010188, 400),
    /** 400 no chunks provided for summary generation */
    SUMMARY_CHUNKS_EMPTY(1001010189, 400),
    /** 400 failed to generate summary */
    SUMMARY_GENERATION_FAILED(1001010190, 400),

    // ── 分块编辑（500 面） ──
    /** 500 chunk content cannot be empty */
    CHUNK_CONTENT_EMPTY(1001010191, 500),
    /** 500 only text chunks can be edited */
    CHUNK_NOT_EDITABLE(1001010192, 500),
    /** 500 chunk content exceeds {0} bytes */
    CHUNK_CONTENT_TOO_LONG(1001010193, 500),
    /** 500 adding images to an existing chunk is not supported: {0} */
    CHUNK_IMAGE_ADD_FORBIDDEN(1001010194, 500),

    // ── 存储与配置解析 ──
    /** 500 Failed to retrieve file */
    FILE_RETRIEVE_FAILED(1001010195, 500),
    /** 400 invalid chunkingConfig */
    CHUNKER_CONFIG_INVALID(1001010196, 400),

    // ── 分块预览 ──
    /** 400 text is empty — paste a sample to preview chunking */
    CHUNKER_PREVIEW_TEXT_EMPTY(1001010197, 400),
    /** 413 text exceeds preview limit */
    CHUNKER_PREVIEW_TOO_LARGE(1001010198, 413),
    /** 504 chunker preview timed out */
    CHUNKER_PREVIEW_TIMEOUT(1001010199, 504),
    /** 500 chunker preview interrupted */
    CHUNKER_PREVIEW_INTERRUPTED(1001010200, 500),
    /** 500 chunker preview failed */
    CHUNKER_PREVIEW_FAILED(1001010201, 500),
    /** 400 invalid pagination parameters */
    PAGINATION_INVALID(1001010202, 400),
    /** 500 summary model call failed */
    SUMMARY_MODEL_CALL_FAILED(1001010203, 500),
    /** 409 file already exists (same content)；details 带 existingKnowledgeId */
    KNOWLEDGE_DUPLICATE_FILE(1001010204, 409),
    /** 409 URL already exists；details 带 existingKnowledgeId */
    KNOWLEDGE_DUPLICATE_URL(1001010205, 409),
    /** 400 unsupported engine type for the bound vector store */
    ENGINE_TYPE_UNSUPPORTED(1001010206, 400);

    private final int code;
    private final int httpStatus;

    KnowledgeCode(int code, int httpStatus) {
        this.code = code;
        this.httpStatus = httpStatus;
    }

    @Override
    public int code() {
        return code;
    }

    /** 该场景的 HTTP 语义（BizException.of 调用方的标准状态）。 */
    public int httpStatus() {
        return httpStatus;
    }

}
