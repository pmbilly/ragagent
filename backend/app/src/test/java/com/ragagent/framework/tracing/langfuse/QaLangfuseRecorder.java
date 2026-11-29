package com.ragagent.framework.tracing.langfuse;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * QA 表征测试用的录制型 Langfuse 安装门面（同包才能触达 installForTest/DefaultLangfuseManager）。
 *
 * <p>暴露最小公开面：install / spans / uninstall。span 经 DefaultLangfuseManager 的
 * 导出消费者落 List（batch=1 的 config 下 finish 即导出，与 {@code LangfuseTracingTest}
 * 的用法同款）。</p>
 */
public final class QaLangfuseRecorder {

    private final List<RecordedSpan> spans = new CopyOnWriteArrayList<>();
    private DefaultLangfuseManager manager;

    /** 安装录制型管理器（幂等：先卸再装）。 */
    public synchronized void install() {
        uninstall();
        manager = new DefaultLangfuseManager(new LangfuseConfig(true, "http://localhost:1",
                "pk", "sk", 1, 100, 2048, 1000, "", "", 1.0, false), spans::addAll);
        LangfuseRegistry.installForTest(manager);
    }

    /** 已导出的 span（finish 即出现）。 */
    public synchronized List<RecordedSpan> spans() {
        return List.copyOf(spans);
    }

    /** 清空已录 span（同一安装继续用）。 */
    public synchronized void clear() {
        spans.clear();
    }

    /** 卸载并复位为 Noop（测试必须复位，防污染同 JVM 其他测试）。 */
    public synchronized void uninstall() {
        if (manager != null) {
            manager.shutdown();
            manager = null;
        }
        LangfuseRegistry.installForTest(NoopLangfuseManager.INSTANCE);
        LangfuseContext.clear();
        spans.clear();
    }
}
