package com.ragagent.knowledge.wiki.controller;

import com.ragagent.framework.error.BizException;
import com.ragagent.knowledge.wiki.api.WikiCode;
import com.ragagent.knowledge.wiki.api.WikiPageNotFoundException;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolderConflictException;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolderNotEmptyException;
import com.ragagent.knowledge.wiki.domain.folder.WikiFolderNotFoundException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;

/**
 * Wiki HTTP 层的错误映射与直写信封：异常文案（日志用）、单键 {@code {"error":...}} /
 * {@code {"message":...}} map、sentinel 异常 → 业务码与状态码。
 */
final class WikiErrorMapper {

    private static final Logger log = LoggerFactory.getLogger(WikiErrorMapper.class);

    private WikiErrorMapper() {}

    /** 异常文案（仅日志与审计使用，不再作为对外错误正文）。 */
    static String errText(RuntimeException e) {
        return e.getMessage() == null ? "" : e.getMessage();
    }

    /** handler 直写错误信封：单键 {@code {"error":...}} map。 */
    static ResponseEntity<Map<String, Object>> rawError(int status, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", message);
        return ResponseEntity.status(status).body(body);
    }

    /** 未归类的服务失败：原始诊断进日志，对外只回稳定业务文案。 */
    static BizException internal(RuntimeException e) {
        log.warn("Wiki request failed", e);
        return BizException.of(WikiCode.INTERNAL_ERROR, 500);
    }

    /** 单键 {@code {"message":...}} 响应。 */
    static Map<String, Object> message(String text) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("message", text);
        return body;
    }

    /**
     * 文件夹/页面的 sentinel 异常 → 业务码：按<b>异常类型</b>映射，不比较英文正文。
     * 已带业务码的异常原样上抛；其余未归类错误统一 500。
     */
    static BizException mapFolderError(RuntimeException e) {
        if (e instanceof BizException biz) {
            return biz;
        }
        if (e instanceof WikiFolderNotFoundException) {
            return BizException.of(WikiCode.FOLDER_NOT_FOUND, 404);
        }
        if (e instanceof WikiPageNotFoundException) {
            return BizException.of(WikiCode.PAGE_NOT_FOUND_LOWER, 404);
        }
        if (e instanceof WikiFolderConflictException) {
            return BizException.of(WikiCode.FOLDER_CONFLICT, 409);
        }
        if (e instanceof WikiFolderNotEmptyException) {
            return BizException.of(WikiCode.FOLDER_NOT_EMPTY, 409);
        }
        return internal(e);
    }
}
