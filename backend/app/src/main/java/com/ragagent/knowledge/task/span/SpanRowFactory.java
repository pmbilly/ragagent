package com.ragagent.knowledge.task.span;

import com.ragagent.framework.security.Hashes;
import com.ragagent.knowledge.domain.KnowledgeProcessingSpan;
import com.ragagent.knowledge.domain.span.SpanRef;
import com.ragagent.knowledge.repository.KnowledgeSpanRepository;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * span 行构造与转换（纯 helper）：名称码点截断（255 + hash 后缀）、spanId 生成、
 * {@link KnowledgeProcessingSpan} ↔ {@link SpanRef}、错误文本截断（message 1024 /
 * detail 8192）与 best-effort upsert 出口。
 *
 * <p>不持有状态；四个生命周期协作者共用本类，保证行口径单点。</p>
 */
final class SpanRowFactory {

    static final int MAX_SPAN_NAME_LEN = 255;

    private static final Logger log = LoggerFactory.getLogger(SpanRowFactory.class);

    private SpanRowFactory() {
    }

    /**
     * 超 255 码点时截断并追加
     * {@code ~<sha256 前 4 字节 hex>} 后缀（码点感知，对齐 PG VARCHAR 字符语义）。
     */
    static String fitSpanName(String name) {
        int count = name.codePointCount(0, name.length());
        if (count <= MAX_SPAN_NAME_LEN) {
            return name;
        }
        String suffix = "~" + Hashes.sha256HexPrefix(name, 8);
        int suffixCount = suffix.codePointCount(0, suffix.length());
        int keep = MAX_SPAN_NAME_LEN - suffixCount;
        if (keep < 1) {
            if (suffixCount > MAX_SPAN_NAME_LEN) {
                return suffix.substring(0, suffix.offsetByCodePoints(0, MAX_SPAN_NAME_LEN));
            }
            return suffix;
        }
        return name.substring(0, name.offsetByCodePoints(0, keep)) + suffix;
    }

    static String newSpanId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    static String truncateMessage(String message) {
        String m = message == null ? "" : message;
        if (m.length() > 1024) {
            m = m.substring(0, 1024);
        }
        return m;
    }

    static String truncateDetail(Throwable errorDetail) {
        if (errorDetail == null) {
            return "";
        }
        String detail = errorDetail.getMessage() == null
                ? errorDetail.toString() : errorDetail.getMessage();
        if (detail.length() > 8192) {
            detail = detail.substring(0, 8192);
        }
        return detail;
    }

    /** 失败级联原因：{@code upstream <name> failed (code)}。 */
    static String failReason(SpanRef span, String errorCode) {
        String reason = "upstream " + span.name + " failed";
        if (errorCode != null && !errorCode.isEmpty()) {
            reason = reason + " (" + errorCode + ")";
        }
        return reason;
    }

    static SpanRef toHandle(KnowledgeProcessingSpan r) {
        SpanRef handle = new SpanRef();
        handle.knowledgeId = r.getKnowledgeId();
        handle.tenantId = r.getTenantId();
        handle.attempt = r.getAttempt();
        handle.spanId = r.getSpanId();
        handle.parentSpanId = r.getParentSpanId();
        handle.name = r.getName();
        handle.kind = r.getKind();
        handle.status = r.getStatus();
        handle.startedAt = r.getStartedAt();
        return handle;
    }

    /** best-effort upsert：失败只记日志（追踪器抖动不得破坏管道）。 */
    static boolean upsertQuiet(KnowledgeSpanRepository repo, KnowledgeProcessingSpan row,
                               String op, String a, String b) {
        try {
            repo.upsert(row);
            return true;
        } catch (RuntimeException e) {
            log.warn("[SpanRecorder] {} failed a={} b={}", op, a, b, e);
            return false;
        }
    }
}
