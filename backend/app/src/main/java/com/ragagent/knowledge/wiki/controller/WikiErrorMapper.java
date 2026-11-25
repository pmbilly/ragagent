package com.ragagent.knowledge.wiki.controller;

import com.ragagent.framework.error.BizException;
import com.ragagent.knowledge.wiki.api.WikiPageNotFoundException;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolderConflictException;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolderNotEmptyException;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolderNotFoundException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.ResponseEntity;

/**
 * Wiki HTTP 层的错误映射与直写信封：异常文案透传、统一文案格式、
 * 单键 {@code {"error":...}} / {@code {"message":...}} map、sentinel 错误 → 状态码。
 */
final class WikiErrorMapper {

    private WikiErrorMapper() {}

    /** 异常文案（BizException 的 message 即对外错误文案，逐字透传）。 */
    static String errText(RuntimeException e) {
        return e.getMessage() == null ? "" : e.getMessage();
    }

    /**
     * 统一错误文案格式：
     * {@code "error code: %d, error message: %s"}。
     */
    static String appErrorText(int code, String message) {
        return "error code: " + code + ", error message: " + message;
    }

    /** handler 直写错误信封：单键 {@code {"error":...}} map。 */
    static ResponseEntity<Map<String, Object>> rawError(int status, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", message);
        return ResponseEntity.status(status).body(body);
    }

    /** 500 错误。 */
    static BizException internal(String message) {
        return BizException.internal(message);
    }

    /** 单键 {@code {"message":...}} 响应。 */
    static Map<String, Object> message(String text) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("message", text);
        return body;
    }

    /**
     * 文件夹/页面的 sentinel error → 状态码。
     * 其余错误一律 500，文案取异常消息。
     */
    static BizException mapFolderError(RuntimeException e) {
        if (e instanceof WikiFolderNotFoundException || e instanceof WikiPageNotFoundException) {
            return BizException.notFound(errText(e));
        }
        if (e instanceof WikiFolderConflictException || e instanceof WikiFolderNotEmptyException) {
            return BizException.conflict(errText(e));
        }
        return internal(errText(e));
    }
}
