package com.ragagent.mcp.oauth;

import java.util.concurrent.locks.ReentrantLock;

/**
 * OAuth 授权的 CSRF 协议状态：期望 state 与它的锁。
 *
 * <p>handler 与协议客户端共享<b>同一个实例</b>——锁和期望值不得复制，
 * 否则「setExpectedState 后回调」的原子性会断开。</p>
 */
final class OAuthProtocolState {

    private final ReentrantLock lock = new ReentrantLock();
    private String expectedState = "";

    /** 记录本次授权流程的期望 state（跨请求重建 handler 后校验用）。 */
    void setExpectedState(String value) {
        lock.lock();
        try {
            this.expectedState = value == null ? "" : value;
        } finally {
            lock.unlock();
        }
    }

    /** 读取期望 state（持同一把锁）。 */
    String expectedState() {
        lock.lock();
        try {
            return expectedState;
        } finally {
            lock.unlock();
        }
    }

    /** 供协议客户端做「校验 + 立即清空」的原生临界区；与 setter/getter 同一把锁。 */
    ReentrantLock lock() {
        return lock;
    }

    void clearExpectedState() {
        expectedState = "";
    }
}
