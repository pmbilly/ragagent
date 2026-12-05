package com.ragagent.framework.tracing;

import com.ragagent.framework.tracing.langfuse.LangfuseTracing;
import com.ragagent.framework.tracing.langfuse.TracingContext;

/**
 * 观测载体注入的技术门面：把当前 trace 上下文带进任务载荷。
 *
 * <p>各业务域共用此单一门面；未启用时返回空载体。</p>
 */
public final class TraceInjector {

    private TraceInjector() {
    }

    public static TracingContext inject() {
        return LangfuseTracing.inject();
    }
}
