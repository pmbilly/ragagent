package com.ragagent.channel.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * embed 问答请求体的绑定标记：由 {@code EmbedChatBodyResolver} 读取原始 JSON，
 * JSON 标量/数组 → 400 {@code invalid json}（旧 patch 语义），对象 → 会话请求 VO。
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface EmbedChatBody {
}
