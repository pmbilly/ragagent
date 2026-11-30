package com.ragagent.retrieval.engine;


import com.ragagent.retrieval.api.RetrieveEngineException;
import com.ragagent.retrieval.api.VectorStoreLookup;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 检索引擎注册表——两张表 + 按需重建。
 *
 * <h2>两张表 + 按需重建</h2>
 * <ul>
 *   <li>{@code byEngineType}：{@code RETRIEVE_DRIVER} 注册的 env-store；</li>
 *   <li>{@code byStoreID}：{@code vector_stores} 表注册的 DB-store。注册表<b>是进程内的</b>：
 *       在别的实例上注册的引擎在本实例上就是缺的，启动期建失败的引擎重启后仍缺——
 *       按需重建让这两种情况不必靠运维重新发布就能自愈。</li>
 * </ul>
 *
 * <h2>重建路径的四道闸</h2>
 * <ol>
 *   <li><b>冷却</b>（{@code rebuildCooldown=30s}）：刚建失败的 store 不再花一次超时——
 *       否则后端持续宕机时每个请求都赔一次完整构建超时（singleflight 只帮并发调用者，
 *       串行调用者各自开新航班）。</li>
 *   <li><b>代数</b>（{@code storeGen}）：构建前采样，发布前复核；构建期间落地的注册/注销
 *       不会被这次构建"撤销"（否则已交给调用方的引擎被换掉、旧连接无人持有）。</li>
 *   <li><b>singleflight</b>：同一 store 的并发 miss 折叠成一次构建（构建要拨号，
 *       每请求一次就是把冷 store 变成连接风暴）；航班按 {@code tenantID:storeID} 分键，
 *       没有归属校验的调用者也无法蹭到别的租户的航班。</li>
 *   <li><b>panic 兜底</b>：构建里调第三方客户端构造函数，未兜住的异常/错误会带走整个进程
 *       而不是失败一个请求——折成可重试哨兵（且<b>不设冷却</b>）。</li>
 * </ol>
 *
 * <h2>实现说明</h2>
 * <ul>
 *   <li><b>无请求级取消</b>：构建恒为"共享航班"，等待者只等结果——即使发起方先离开，
 *       其余等待者也不受牵连；cancel/超时语义只保留在 {@code ENGINE_BUILD_TIMEOUT} 一处
 *       （用虚拟线程 + {@code CompletableFuture.get(timeout)} 实现，超时即取消构建线程）。</li>
 *   <li><b>两表用 {@code LinkedHashMap}</b>：{@code getAllRetrieveEngineServices}
 *       的返回顺序是确定的（注册序）。</li>
 *   <li>日志走 slf4j，带结构化字段。</li>
 * </ul>
 */
public class EngineRegistry implements RetrieveEngineRegistry, StoreEngineLoader.Publisher {

    private static final Logger log = LoggerFactory.getLogger(EngineRegistry.class);

    /** 单次按需构建的上界。 */
    public static final Duration ENGINE_BUILD_TIMEOUT = Duration.ofSeconds(10);

    /** 重建冷却时长。 */
    public static final Duration REBUILD_COOLDOWN = Duration.ofSeconds(30);

    private final Map<String, RetrieveEngineService> byEngineType = new LinkedHashMap<>();
    private final Map<String, RetrieveEngineService> byStoreId = new LinkedHashMap<>();
    private final Map<String, Long> storeGen = new HashMap<>();
    private final ReadWriteLock lock = new ReentrantReadWriteLock();

    /** 按 store 的生命周期（singleflight / 冷却 / 超时）委托给它。 */
    private final StoreEngineLoader loader;

    /**
     * 测试口：调用方挂上航班后触发一次。测试需要它把
     * 「第二个调用方」排到正在跑的构建之后——没挂上之前外部无从观察，过早放行会让那个
     * 调用方错过航班、直接读到已完成的引擎（结果断言分辨不出来）。生产恒 {@code null}。
     */
    volatile Runnable onFlightJoin;

    /**
     * 测试口：报告本次调用是否与他人共享了构建。
     * 折叠是这条路径的全部意义，却不在结果里留痕：错过航班后读到已完成引擎的调用方，
     * 与真的等了航班的调用方，从结果上看一模一样。生产恒 {@code null}。
     */
    volatile Consumer<Boolean> flightObserver;

    public EngineRegistry(VectorStoreLookup storeLookup, StoreEngineFactory factory) {
        this(storeLookup, factory, ENGINE_BUILD_TIMEOUT, REBUILD_COOLDOWN);
    }

    /** 供测试注入超时/冷却（默认值同生产常量）。 */
    EngineRegistry(VectorStoreLookup storeLookup, StoreEngineFactory factory, Duration buildTimeout,
                   Duration rebuildCooldown) {
        this.loader = new StoreEngineLoader(storeLookup, factory, buildTimeout, rebuildCooldown);
    }

    // ── byEngineType（env-store，向后兼容路径） ──────────────────────────────

    @Override
    public void register(RetrieveEngineService service) {
        lock.writeLock().lock();
        try {
            if (byEngineType.containsKey(service.engineType())) {
                throw new RetrieveEngineException(
                        RetrieveEngineException.Kind.ENGINE_TYPE_ALREADY_REGISTERED,
                        "repository type " + service.engineType() + " already registered");
            }
            byEngineType.put(service.engineType(), service);
        } finally {
            lock.writeLock().unlock();
        }
    }

    @Override
    public RetrieveEngineService getRetrieveEngineService(String engineType) {
        lock.readLock().lock();
        try {
            RetrieveEngineService svc = byEngineType.get(engineType);
            if (svc == null) {
                throw new RetrieveEngineException(
                        RetrieveEngineException.Kind.ENGINE_TYPE_NOT_REGISTERED,
                        "repository of type " + engineType + " not found");
            }
            return svc;
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    public List<RetrieveEngineService> getAllRetrieveEngineServices() {
        lock.readLock().lock();
        try {
            return new ArrayList<>(byEngineType.values());
        } finally {
            lock.readLock().unlock();
        }
    }

    // ── byStoreID（DB-store，实例化路径） ───────────────────────────────────

    @Override
    public void registerWithStoreId(String storeId, RetrieveEngineService service) {
        lock.writeLock().lock();
        try {
            byStoreId.put(storeId, service);
            // 与注销一样计数：先前启动的按需构建不得覆盖此处发布的条目——否则这里装上的
            // 引擎会被"孤儿化"（连接开着、无人持有）。
            bumpGenerationLocked(storeId);
        } finally {
            lock.writeLock().unlock();
        }
    }

    @Override
    public RetrieveEngineService getByStoreId(String storeId) {
        RetrieveEngineService svc = lookupByStoreIdOrNull(storeId);
        if (svc == null) {
            throw new RetrieveEngineException(
                    RetrieveEngineException.Kind.STORE_NOT_REGISTERED,
                    "store " + storeId + " not found in registry");
        }
        return svc;
    }

    private RetrieveEngineService lookupByStoreIdOrNull(String storeId) {
        lock.readLock().lock();
        try {
            return byStoreId.get(storeId);
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    public void unregisterByStoreId(String storeId) {
        lock.writeLock().lock();
        try {
            byStoreId.remove(storeId);
            bumpGenerationLocked(storeId);
            // 让运维删掉 store 后立刻能重试，而不是干等上一份配置留下的冷却。
            loader.clearCooldown(storeId);
        } finally {
            lock.writeLock().unlock();
        }
    }

    @Override
    public boolean canRebuildStores() {
        return loader.canRebuild();
    }

    // ── 按需重建 ────────────────────────────────────────────────────────────

    @Override
    public RetrieveEngineService getOrLoadByStoreId(long tenantId, String storeId) {
        return loader.load(tenantId, storeId, onFlightJoin, flightObserver, this);
    }

    // ── 代数（storeGen）与发布（Publisher） ──────────────────────────────────

    @Override
    public long generation(String storeId) {
        lock.readLock().lock();
        try {
            Long gen = storeGen.get(storeId);
            return gen == null ? 0L : gen;
        } finally {
            lock.readLock().unlock();
        }
    }

    @Override
    public boolean publishIfGenerationUnchanged(String storeId, long generation,
                                                RetrieveEngineService service) {
        lock.writeLock().lock();
        try {
            long current = storeGen.get(storeId) == null ? 0L : storeGen.get(storeId);
            if (current != generation) {
                return false;
            }
            byStoreId.put(storeId, service);
            return true;
        } finally {
            lock.writeLock().unlock();
        }
    }

    @Override
    public RetrieveEngineService findPublished(String storeId) {
        return lookupByStoreIdOrNull(storeId);
    }

    /** 代数自增（调用方须持写锁）。 */
    private void bumpGenerationLocked(String storeId) {
        storeGen.merge(storeId, 1L, Long::sum);
    }

}
