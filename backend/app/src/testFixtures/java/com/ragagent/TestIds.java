package com.ragagent;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;

/**
 * 测试用确定性 ID 源：对象主键统一 bigint 后，测试种子用雪花 ID 代替 UUID 字符串。
 *
 * <p>{@link #next()} 给实体/数值列；{@link #nextString()} 给仍以字符串表达的外部协议面
 * （HTTP/SSE/JSON/task payload）。测试内禁止再新增 UUID 对象 ID。</p>
 */
public final class TestIds {

    private TestIds() {
    }

    public static long next() {
        return IdWorker.getId();
    }

    public static String nextString() {
        return Long.toString(next());
    }
}
