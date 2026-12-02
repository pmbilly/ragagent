package com.ragagent.framework.persistence;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;

/**
 * 框架级雪花 ID 生成门面。
 *
 * <p>为什么需要：service 层不得直接依赖具体技术框架，但自定义 {@code @Insert} 的实体
 * 主键没有 {@code ASSIGN_ID} 自动填充，必须在 service 显式生成。这里把底层 ID 生成器
 * 收进 framework，service 只依赖框架端口；仓储/适配器仍可直接使用实现。</p>
 *
 * <p>生成结果是十进制 long（雪花 ID），与 V1 的 {@code bigint} 主键一致；需要在外部
 * 字符串协议面表达时用 {@link IdCodec#format(Long)}。</p>
 */
public final class Ids {

    private Ids() {
    }

    /** 下一个对象主键（雪花 ID）。 */
    public static long next() {
        return IdWorker.getId();
    }
}
