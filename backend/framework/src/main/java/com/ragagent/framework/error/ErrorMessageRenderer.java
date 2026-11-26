package com.ragagent.framework.error;

import java.util.Locale;

/**
 * 错误文案渲染的单一接口（实现唯一：MessageSource 渲染器）。
 *
 * <p>职责边界：业务层只构造业务码和参数，**不注入 MessageSource、不预先翻译、禁止双重渲染**；
 * 渲染集中在错误离开系统的边界（REST：GlobalExceptionHandler；用户侧 SSE：wireText）。</p>
 *
 * <p>内部 Agent 工具／非请求诊断使用 {@link #render(int, Locale, Object...) render(businessCode, locale, args)} 并显式传 en-US，
 * 不读取系统 Locale、不读取请求线程状态。</p>
 */
public interface ErrorMessageRenderer {

    /**
     * 按 {@code code_<业务码>} 取文案并格式化参数。
     * 业务码未注册直接失败（编程错误）；缺 key 走生产防御分支（日志 + 默认英文同 key +
     * HTTP 语义通用英文兜底），不把 key、堆栈或系统语言文本交给用户。
     */
    String render(AppError error, Locale locale);

    /** 同上，裸业务码重载（内部诊断显式传 Locale.ENGLISH 等确定值）。 */
    String render(int businessCode, Locale locale, Object... args);

    /**
     * 用户侧 SSE 出口：沿 cause 链寻找最近的 BizException，保留
     * {@code error code: N, error message: M} 前缀，只本地化 M。
     * 非 BizException 的链上最深非空 message 原样返回（与旧静态 wireText 同口径）。
     */
    String wireText(Throwable err, Locale locale);
}
