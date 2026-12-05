package com.ragagent.session.qa;

/**
 * 一轮问答内 assistant 行的唯一写入监视器。
 *
 * <p>事件桥、最终答复回调与快答时间线共用本轮 {@link #monitor()}；
 * 同一行消息的所有写入进入同一临界区，避免并发交错。</p>
 */
public final class TurnMessageGate {

    private final Object monitor = new Object();

    /** 监视器对象；调用方以 {@code synchronized (gate.monitor())} 进入临界区。 */
    public Object monitor() {
        return monitor;
    }
}
