package com.ragagent.framework.web.error;

import com.ragagent.framework.error.AppError;
import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.CodeCache;
import com.ragagent.framework.error.ErrorMessageRenderer;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSource;
import org.springframework.context.NoSuchMessageException;

/**
 * {@link ErrorMessageRenderer} 的 MessageSource 实现：按 {@code code_<业务码>} 取文案。
 *
 * <p>文案资源分两组 basename（framework 通用 + app 业务域），随 jar 发布；
 * 缺 key 防御分两层：业务码未注册 → 直接失败（编程错误，测试与启动校验捕获）；
 * 已注册但资源缺失 → 记录带业务码的错误日志，尝试默认英文同 key，
 * 仍缺失则按 HTTP 语义回通用英文文案，绝不把 key / 堆栈 / 系统语言文本返回给用户。</p>
 *
 * <p>格式化只做一次：MessageSource 对非空参数按 MessageFormat 语义渲染
 * （含单引号转义）；无参数时传 null 取原文，避免二次格式化吃掉引号。</p>
 */
public class MessageSourceErrorRenderer implements ErrorMessageRenderer {

    private static final Logger log = LoggerFactory.getLogger(MessageSourceErrorRenderer.class);

    private final MessageSource messages;

    public MessageSourceErrorRenderer(MessageSource messages) {
        this.messages = messages;
    }

    @Override
    public String render(AppError error, Locale locale) {
        if (error == null || !error.hasBusinessCode()) {
            // 纯文案错误不经渲染（渲染边界只处理带业务码的错误）
            return error == null ? "" : error.message();
        }
        return render(error.businessCode(), locale,
                error.messageArgs() == null ? null : error.messageArgs().toArray());
    }

    @Override
    public String render(int businessCode, Locale locale, Object... args) {
        CodeCache.requireRegistered(businessCode);
        String key = "code_" + businessCode;
        Object[] formatArgs = args == null || args.length == 0 ? null : args;
        try {
            return messages.getMessage(key, formatArgs, locale);
        } catch (NoSuchMessageException e) {
            log.error("错误文案缺失: code={} locale={}（资源完整性测试应拦截；此处为生产防御分支）",
                    businessCode, locale.toLanguageTag());
            try {
                // 生产防御分支：尝试默认英文同 key（默认文件即 en-US 唯一手写来源）
                return messages.getMessage(key, formatArgs, Locale.ROOT);
            } catch (NoSuchMessageException e2) {
                log.error("错误文案完全缺失（默认英文也不在）: code={}", businessCode);
                return "The request could not be processed. Please try again later.";
            }
        }
    }

    @Override
    public String wireText(Throwable err, Locale locale) {
        for (Throwable t = err; t != null; t = t.getCause()) {
            if (t instanceof BizException biz && biz.hasBusinessCode()) {
                return "error code: " + biz.appError().code()
                        + ", error message: " + render(biz.appError(), locale);
            }
            if (t.getCause() == t) {
                break;
            }
        }
        // 非 BizException 或纯文案异常：保持静态 wireText 的口径
        return BizException.wireText(err);
    }
}
