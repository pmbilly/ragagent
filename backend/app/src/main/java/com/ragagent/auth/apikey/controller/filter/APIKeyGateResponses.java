package com.ragagent.auth.apikey.controller.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.auth.api.AuthCode;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.web.error.StaticErrorRenderer;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.MediaType;

/**
 * API-Key 门禁的拒绝响应。
 *
 * <p>形态是**纯字符串 error 信封** {@code {"error":"..."}}（不是 AppError 信封）——
 * 与 {@code GuardForbiddenException} 属于同一类"守卫式 403"。
 * 这里只有一个键，无键序歧义。</p>
 */
public final class APIKeyGateResponses {

    private static final ObjectMapper MAPPER = JsonMappers.lenient();

    private APIKeyGateResponses() {
    }

    /** 写 403 + 纯字符串 error 信封，返回 false 便于 {@code return writeForbidden(...);}。 */
    public static boolean writeForbidden(HttpServletRequest request, HttpServletResponse response,
                                         int status, AuthCode code) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", StaticErrorRenderer.render(code, request));
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(MAPPER.writeValueAsString(body));
        return false;
    }
}
