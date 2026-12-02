package com.ragagent.framework.persistence;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.FrameworkCode;

/**
 * HTTP / 外部协议字符串 ID 与领域 Long ID 的唯一转换点。
 *
 * <p><b>为什么需要它</b>：新 V1 的代理键统一为 {@code bigint}，Java 领域层用 {@link Long}；
 * 但 HTTP path/query/JSON、SSE、MCP、ES/Milvus 等外部协议仍用字符串。若让 Jackson
 * 全局把 {@code Long} 序列化成字符串，计数、大小、配额等字段也会被误伤；若在每处手写
 * {@code Long.parseLong}，非法 ID 会变成 500。本类只做边界解析/格式化。</p>
 *
 * <p><b>语义</b>：字符串必须是正的十进制整数；{@code null}/空串/空白/非数字/溢出/
 * {@code <= 0} 都归为 {@link FrameworkCode#INVALID_ID}（400）。{@code optional} 把空串
 * 视为“没有 ID”，保持现有 JSON 可选字段的空串语义。</p>
 */
public final class IdCodec {

    private IdCodec() {
    }

    /**
     * 解析必填 ID。
     *
     * @param raw   外部字符串（可为 null）
     * @param field 字段名，进入错误 details
     * @throws BizException 非法 ID（400 / 1001001031）
     */
    public static long required(String raw, String field) {
        Long id = optional(raw, field);
        if (id == null) {
            throw invalid(field);
        }
        return id;
    }

    /**
     * 解析可选 ID：{@code null}/空串/空白返回 {@code null}；其余同 {@link #required}。
     */
    public static Long optional(String raw, String field) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            return null;
        }
        try {
            long id = Long.parseLong(value);
            if (id <= 0) {
                throw invalid(field);
            }
            return id;
        } catch (NumberFormatException e) {
            throw invalid(field);
        }
    }

    /** 格式化为字符串；{@code null} -> 空串（保持 JSON 可选 ID 的空串语义）。 */
    public static String format(Long id) {
        return id == null ? "" : Long.toString(id);
    }

    /** 格式化为字符串。 */
    public static String format(long id) {
        return Long.toString(id);
    }

    private static BizException invalid(String field) {
        return BizException.of(FrameworkCode.INVALID_ID, 400, field);
    }
}
