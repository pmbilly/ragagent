package com.ragagent.mcp.approval;

import java.time.Duration;
import java.util.UUID;

/**
 * Gate 的装配参数。
 *
 * <p>超时来源：{@code toolApprovalTimeoutSeconds}（&gt; 0 生效，否则 10 分钟）。
 * 策略查询失败一律 <b>fail-close</b>（仍要求人工批准）；fail-open 环境开关已删除。</p>
 *
 * <p>{@code ackTimeout} 与 {@code instanceId} 均带默认值、不影响默认行为：
 * <ul>
 *   <li>{@code ackTimeout}：跨实例 ack 等待窗口，提为可配置以便测试不必真等 3 秒；</li>
 *   <li>{@code instanceId}：本实例标识，用于忽略自己发布的 pubsub 报文；
 *       同一 JVM 内模拟多实例（测试）时必须区分。</li>
 * </ul>
 */
public record GateOptions(
        Duration timeout,
        Duration ackTimeout,
        String instanceId) {

    /** 默认审批等待时长：10 分钟。 */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofMinutes(10);
    /** 默认跨实例 ack 等待窗口：3 秒。 */
    public static final Duration DEFAULT_ACK_TIMEOUT = Duration.ofSeconds(3);
    /** 默认实例标识：随机 UUID。 */
    public static final String DEFAULT_INSTANCE_ID = UUID.randomUUID().toString();

    public GateOptions {
        timeout = timeout == null || timeout.isZero() || timeout.isNegative() ? DEFAULT_TIMEOUT : timeout;
        ackTimeout = ackTimeout == null || ackTimeout.isZero() || ackTimeout.isNegative() ? DEFAULT_ACK_TIMEOUT : ackTimeout;
        instanceId = (instanceId == null || instanceId.isEmpty()) ? DEFAULT_INSTANCE_ID : instanceId;
    }

    /** 全默认：10 分钟超时 + fail-close */
    public static GateOptions defaults() {
        return new GateOptions(DEFAULT_TIMEOUT, DEFAULT_ACK_TIMEOUT, DEFAULT_INSTANCE_ID);
    }

    /**
     * 按配置装配：{@code toolApprovalTimeoutSeconds > 0 ? 该值 : 10min}；策略失败一律 fail-close。
     *
     * @param toolApprovalTimeoutSeconds 审批等待秒数；null 表示未配置（用默认 10 分钟）
     */
    public static GateOptions fromConfig(Integer toolApprovalTimeoutSeconds) {
        Duration timeout = DEFAULT_TIMEOUT;
        if (toolApprovalTimeoutSeconds != null && toolApprovalTimeoutSeconds > 0) {
            timeout = Duration.ofSeconds(toolApprovalTimeoutSeconds);
        }
        return new GateOptions(timeout, DEFAULT_ACK_TIMEOUT, DEFAULT_INSTANCE_ID);
    }

    public GateOptions withTimeout(Duration v) {
        return new GateOptions(v, ackTimeout, instanceId);
    }

    public GateOptions withAckTimeout(Duration v) {
        return new GateOptions(timeout, v, instanceId);
    }

    public GateOptions withInstanceId(String v) {
        return new GateOptions(timeout, ackTimeout, v);
    }
}
