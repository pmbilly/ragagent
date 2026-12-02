package com.ragagent.memory.api;

import java.util.List;

/**
 * 记忆召回结果：{@code prompt}（注入用的记忆文本）+ 命中的条目视图。
 *
 * <p>定义在 {@code memory/api}，供跨域端口签名使用
 * （消费域 → 端口 ← 记忆域）；条目改为 {@link MemoryItemView}，实体不再越层。</p>
 */
public record MemoryRecall(String prompt, List<MemoryItemView> items) {

    /** 零值（无记忆命中）。 */
    public static final MemoryRecall EMPTY = new MemoryRecall("", null);
}
