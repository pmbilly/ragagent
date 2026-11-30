package com.ragagent.modelruntime.limiter;

import com.ragagent.modelruntime.api.MaxConcurrencySettingPort;
import java.util.List;

/**
 * 进程级并发闸门 + 默认 per-model 上限。
 *
 * <p>闸门是进程级的，被每个面向 provider 的模型客户端层（chat、vlm、embedding）共享；
 * 放在这里而不是某个客户端包内，是为了让它们共用同一限流器与同一 per-model 上限而不互相 import。
 *
 * <p><b>节流只作用于后台任务</b>：先读进程级 (limiter, 默认上限) 快照，
 * 再判断 {@link BackgroundTaskContext#isBackgroundTask()}，
 * 交互式 HTTP 路径直接 passthrough（返回 noop release）。
 *
 * <p>生命周期：启动时由 {@code config.ModelConcurrencyGovernorWiring} 装配。
 * 装配前 governor=null、limit=0 → 全部放行。缺省后端是进程内
 * {@link LocalLimiter}；多实例部署时装 {@link RedisLimiter}（跨实例信号量，
 * 见装配类的 llm.limiter.redis-enabled 开关）。
 * 该类是无状态 Spring 组件，按构造器注入方式使用（不用 Lombok）。
 */
public class ConcurrencyGovernor implements MaxConcurrencySettingPort {

    /**
     * 用不可变状态对象 + volatile 引用保护 (limiter, limit) 这一对值，
     * 使"换后端 + 换默认上限"整体原子可见（避免两个 volatile 字段读串）。
     */
    private record State(ModelConcurrencyLimiter limiter, int limit) {
    }

    private volatile State state = new State(null, 0);

    public ConcurrencyGovernor() {
    }

    /**
     * 装配进程级后台并发闸门与默认 per-model 上限。
     * limiter 为 null 或 {@code limit <= 0} 即关闭治理（所有调用放行）。
     */
    public void setGovernor(ModelConcurrencyLimiter limiter, int limit) {
        state = new State(limiter, limit);
    }

    /**
     * 只更新进程级默认 per-model 上限，保留已装配的后端。
     * 供系统设置运行时桥使用（无需重启即可调 model.max_concurrency）；
     * 非正值关闭默认值（自带 MaxConcurrency 的模型仍按自己的上限生效）。
     */
    @Override
    public void setGlobalLimit(int limit) {
        State current = state;
        state = new State(current.limiter(), limit);
    }

    /** 用进程级默认上限取槽。 */
    public Release gate(String modelId) {
        return gateN(modelId, 0);
    }

    /** {@code modelLimit <= 0} 时回退到进程级默认上限 */
    public Release gateN(String modelId, int modelLimit) {
        return gateNamedN(modelId, "", modelLimit);
    }

    /**
     * 后台任务且已装配 governor 时按 (modelId, limit) 取并发槽；
     * 否则返回 {@link Release#NOOP}（交互式调用永不被节流）。
     *
     * 永不阻塞到永久：限流器故障或等待被中断都会 fail open（见 ModelConcurrencyLimiter）。
     */
    public Release gateNamedN(String modelId, String modelName, int modelLimit) {
        // 原子读取 (limiter, defaultLimit) 快照
        State current = state;

        int limit = modelLimit;
        if (limit <= 0) {
            limit = current.limit();
        }
        ModelConcurrencyLimiter l = current.limiter();
        if (l == null || limit <= 0 || !BackgroundTaskContext.isBackgroundTask()) {
            return Release.NOOP;
        }
        // 实现支持时记录展示名
        l.setModelName(modelId, modelName);
        Release release = l.acquire(modelId, limit);
        return release == null ? Release.NOOP : release;
    }

    /**
     * 返回本进程观测到的信号量（等待者始终是本实例内的）。
     * 后端实现 {@link RuntimeInspectable} 时 enabled=true；不支持观测的后端为 false。
     */
    public GovernorStats runtimeStats() {
        ModelConcurrencyLimiter l = state.limiter();
        if (!(l instanceof RuntimeInspectable inspectable)) {
            return new GovernorStats(List.of(), false);
        }
        return new GovernorStats(inspectable.runtimeStats(), true);
    }

    /** 观测结果：stats + 是否可观测（enabled） */
    public record GovernorStats(List<RuntimeStat> stats, boolean enabled) {
        public GovernorStats {
            stats = stats == null ? List.of() : List.copyOf(stats);
        }
    }
}
