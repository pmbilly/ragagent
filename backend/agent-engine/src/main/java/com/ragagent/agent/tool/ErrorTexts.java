package com.ragagent.agent.tool;

import com.ragagent.framework.error.BizException;
import com.ragagent.framework.error.ErrorMessageRenderer;
import java.util.Locale;

/**
 * Agent 内部诊断的确定性错误文案：带 renderer 时按 {@code code_<业务码>} 渲染为英文，
 * 不读取请求线程的 Locale；未注入 renderer 时退回静态 {@code wireText} 口径。
 */
public final class ErrorTexts {

    private ErrorTexts() {
    }

    public static String wireText(Throwable err, ErrorMessageRenderer renderer) {
        if (renderer == null) {
            return BizException.wireText(err);
        }
        return renderer.wireText(err, Locale.ENGLISH);
    }
}
