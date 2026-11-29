package com.ragagent.session.qa;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ragagent.agentengine.api.AttachmentUpload;
import com.ragagent.agentengine.api.CreateKnowledgeQARequest;
import com.ragagent.agentengine.api.SearchKnowledgeRequest;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.FrameworkCode;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.session.api.SessionCode;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@code KnowledgeQaController} 的**静态解析助手簇**：请求体绑定
 * （绑定错误文案逐字对齐）、绑定错误文案、附件上传的
 * 解码与校验、以及仅解析簇使用的列表助手。全部静态、参数化、零字段依赖。
 *
 * <p>共享项留控制器：{@code stringListOf}（附件解析也在用）、
 * {@code tenantServiceField}/{@code currentTenant}（{@code executeQA} 720 在用）。</p>
 */
public final class QaRequestBinder {

    private static final Logger log = LoggerFactory.getLogger(QaRequestBinder.class);

    private QaRequestBinder() {}

    static final ObjectMapper BIND_JSON =
            JsonMappers.lenient();
    public static CreateKnowledgeQARequest bindQaRequest(String rawBody) {
        CreateKnowledgeQARequest r = parseOrBindError(rawBody, CreateKnowledgeQARequest.class);
        requireQuery(r);
        return r;
    }
    public static SearchKnowledgeRequest bindSearchRequest(String rawBody) {
        SearchKnowledgeRequest r = parseOrBindError(rawBody, SearchKnowledgeRequest.class);
        requireQuery(r);
        return r;
    }

    /** 已绑定的请求仍需 query 非空（与 bind 版同一错误码/文案）。 */
    public static void requireQuery(CreateKnowledgeQARequest r) {
        if (r == null || r.query == null || r.query.isEmpty()) {
            throw BizException.of(SessionCode.QA_FIELD_REQUIRED, 400, "query");
        }
    }

    public static void requireQuery(SearchKnowledgeRequest r) {
        if (r == null || r.query == null || r.query.isEmpty()) {
            throw BizException.of(SessionCode.QA_FIELD_REQUIRED, 400, "query");
        }
    }
    static <T> T parseOrBindError(String rawBody, Class<T> type) {
        // 空 body 用 Jackson 标准消息；其余错误留给下面的解析
        // try/catch（Jackson 原生消息）。
        if (rawBody == null || rawBody.isEmpty()) {
            throw BizException.of(FrameworkCode.JSON_EMPTY_BODY, 400);
        }
        try {
            return BIND_JSON.readValue(rawBody, type);
        } catch (Exception e) {
            log.warn("Failed to parse QA request body", e);
            throw BizException.of(FrameworkCode.REQUEST_BODY_MALFORMED, 400);
        }
    }
    public static List<String> appendAll(List<String> base, List<String> extra) {
        List<String> out = new ArrayList<>(base == null ? List.of() : base);
        out.addAll(extra == null ? List.of() : extra);
        return out;
    }
    /** 附件上传的解码与单文件/总量大小校验。 */
    public static void decodeAndValidateAttachmentUploads(List<AttachmentUpload> uploads,
            int maxCount, long maxFileBytes, long maxTotalBytes) {
        if (uploads.size() > maxCount) {
            throw BizException.of(SessionCode.QA_ATTACHMENT_COUNT_EXCEEDED, 400,
                    String.valueOf(maxCount));
        }
        long total = 0;
        int i = 1;
        for (AttachmentUpload upload : uploads) {
            byte[] data;
            try {
                data = DataUrlDecoder.decode(upload.data);
            } catch (RuntimeException e) {
                log.warn("Failed to decode attachment {}", i, e);
                throw BizException.of(SessionCode.QA_ATTACHMENT_DECODE_FAILED, 400,
                        String.valueOf(i));
            }
            if (data.length > maxFileBytes) {
                throw BizException.of(SessionCode.QA_ATTACHMENT_TOO_LARGE, 400,
                        String.valueOf(i), String.valueOf(maxFileBytes));
            }
            total += data.length;
            if (total > maxTotalBytes) {
                throw BizException.of(SessionCode.QA_ATTACHMENT_TOTAL_TOO_LARGE, 400,
                        String.valueOf(maxTotalBytes));
            }
            i++;
        }
    }
}
