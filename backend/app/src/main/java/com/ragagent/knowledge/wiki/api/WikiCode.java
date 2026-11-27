package com.ragagent.knowledge.wiki.api;

import com.ragagent.framework.error.DomainCode;

/**
 * wiki 域业务码（模块号 011）：页面与修订、文件夹、目录树、维护与图谱统计。
 *
 * <p>同一业务场景在多端点复用一码；同一句英文在不同端点的历史对外码或大小写不同时
 * 按端点拆码（如页面读取面的 {@code Wiki page not found} 与文件夹映射面的
 * {@code wiki page not found}）。知识库访问守卫沿用 knowledge 域的
 * {@code KB_NOT_FOUND} / {@code KB_ACCESS_DENIED} / {@code KB_OWNERSHIP_REQUIRED}
 * ——场景相同，不另造一套。对外响应码经集中映射，客户端按数值分支的行为保持不变。</p>
 */
public enum WikiCode implements DomainCode {

    // ── 页面 ──
    /** 400 Invalid page_type: {0} */
    PAGE_TYPE_INVALID(1001011001, 400, 1000),
    /** 400 Invalid status: {0} */
    STATUS_INVALID(1001011002, 400, 1000),
    /** 400 Page slug is required */
    SLUG_REQUIRED(1001011003, 400, 1000),
    /** 404 Wiki page not found */
    PAGE_NOT_FOUND(1001011004, 404, 1003),
    /** 409 Wiki page was modified by someone else */
    PAGE_CONFLICT(1001011005, 409, 1005),
    /** 400 Invalid version */
    VERSION_INVALID(1001011006, 400, 1000),
    /** 404 Wiki page revision not found */
    REVISION_NOT_FOUND(1001011007, 404, 1003),
    /** 404 Wiki page or revision not found */
    PAGE_OR_REVISION_NOT_FOUND(1001011008, 404, 1003),
    /** 400 cannot revert to the current version */
    REVERT_CURRENT_VERSION(1001011009, 400, 1000),

    // ── 文件夹与目录树 ──
    /** 400 Folder ID is required */
    FOLDER_ID_REQUIRED(1001011011, 400, 1000),
    /** 404 wiki folder not found */
    FOLDER_NOT_FOUND(1001011012, 404, 1003),
    /** 404 wiki page not found（文件夹/搬移映射面） */
    PAGE_NOT_FOUND_LOWER(1001011013, 404, 1003),
    /** 409 wiki folder name conflict */
    FOLDER_CONFLICT(1001011014, 409, 1005),
    /** 409 wiki folder is not empty */
    FOLDER_NOT_EMPTY(1001011015, 409, 1005),

    // ── 请求体绑定 ──
    /** 400 Invalid request body: {0} */
    REQUEST_BODY_INVALID(1001011016, 400, 1000),
    /** 400 Invalid request body（上游解析诊断只进日志） */
    REQUEST_BODY_MALFORMED(1001011017, 400, 1000),

    // ── 维护 ──
    /** 400 Issue ID is required */
    ISSUE_ID_REQUIRED(1001011018, 400, 1000),
    /** 400 Invalid status. Must be pending, ignored, or resolved */
    ISSUE_STATUS_INVALID(1001011019, 400, 1000),

    // ── 图谱与检索 ──
    /** 400 mode must be 'overview' or 'ego' */
    GRAPH_MODE_INVALID(1001011020, 400, 1000),
    /** 400 center is required when mode=ego */
    GRAPH_CENTER_REQUIRED(1001011021, 400, 1000),
    /** 400 depth must be a positive integer */
    GRAPH_DEPTH_INVALID(1001011022, 400, 1000),
    /** 400 limit must be a positive integer */
    GRAPH_LIMIT_INVALID(1001011023, 400, 1000),
    /** 400 Search query 'q' is required */
    SEARCH_QUERY_REQUIRED(1001011024, 400, 1000),

    // ── KB 访问与内部错误 ──
    /** 400 Knowledge base ID is required */
    KB_ID_REQUIRED(1001011025, 400, 1000),
    /** 401 Unauthorized */
    UNAUTHORIZED(1001011026, 401, 1001),
    /** 400 Wiki feature is not enabled for this knowledge base */
    NOT_ENABLED(1001011027, 400, 1000),
    /** 500 wiki service error */
    INTERNAL_ERROR(1001011028, 500, 1007),
    /** 409 Wiki page was modified by someone else */
    EDIT_CONFLICT(1001011029, 409, 1005);

    private final int code;
    private final int httpStatus;
    private final int legacyResponseCode;

    WikiCode(int code, int httpStatus, int legacyResponseCode) {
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
