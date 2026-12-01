package com.ragagent.retrieval.engine;

import com.ragagent.retrieval.api.RetrieveEngineException;
import com.ragagent.retrieval.api.VectorStoreView;
import com.ragagent.retrieval.spi.VectorStoreCatalog;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 按 store 构建引擎的**生命周期**：singleflight、失败冷却、构建超时与 panic 兜底。
 *
 * <p>注册表（{@link EngineRegistry}）只管缓存与查找；本类不持有注册表类型，经
 * {@link Publisher} 窄口读取已发布实例、采样代数并请求「代数未变才发布」。</p>
 *
 * <h2>四道闸</h2>
 * <ol>
 *   <li><b>冷却</b>：刚建失败的 store 不再花一次完整构建超时；</li>
 *   <li><b>singleflight</b>：同一 {@code tenantId:storeId} 的并发 miss 折叠成一次构建；</li>
 *   <li><b>10 秒构建超时</b>：超时即中断构建线程并记一次失败；</li>
 *   <li><b>panic 兜底</b>：第三方客户端构造异常/Error 折成可重试哨兵，不带走进程（不设冷却）。</li>
 * </ol>
 */
final class StoreEngineLoader {

    private static final Logger log = LoggerFactory.getLogger(StoreEngineLoader.class);

    /** 注册表侧的窄口。 */
    interface Publisher {
        /** 已发布的 store 实例（无则 null）。 */
        RetrieveEngineService findPublished(String storeId);

        /** 当前代数（构建前采样）。 */
        long generation(String storeId);

        /** 仅当代数未变时发布；返回是否发布。 */
        boolean publishIfGenerationUnchanged(String storeId, long generation,
                                             RetrieveEngineService service);
    }

    private final VectorStoreCatalog storeLookup;
    private final StoreEngineFactory factory;
    private final Duration buildTimeout;
    private final Duration rebuildCooldown;

    private final Map<String, Instant> failedUntil = new HashMap<>();
    private final Object cooldownLock = new Object();
    private final SingleFlight sf = new SingleFlight();

    StoreEngineLoader(VectorStoreCatalog storeLookup, StoreEngineFactory factory,
                      Duration buildTimeout, Duration rebuildCooldown) {
        this.storeLookup = storeLookup;
        this.factory = factory;
        this.buildTimeout = buildTimeout;
        this.rebuildCooldown = rebuildCooldown;
    }

    boolean canRebuild() {
        return storeLookup != null && factory != null;
    }

    RetrieveEngineService load(long tenantId, String storeId, Runnable onFlightJoin,
                               Consumer<Boolean> flightObserver, Publisher publisher) {
        RetrieveEngineService cached = publisher.findPublished(storeId);
        if (cached != null) {
            return cached;
        }
        if (!canRebuild()) {
            throw RetrieveEngineException.VECTOR_STORE_NOT_FOUND;
        }
        if (inFailureCooldown(storeId)) {
            // 刚建失败；先别再花一次超时。
            throw RetrieveEngineException.VECTOR_STORE_UNAVAILABLE;
        }
        // 构建开始前采样：此后落地的注销必须阻止这次构建的成果被发布。
        long generation = publisher.generation(storeId);
        // 与 tenant 一起做键：没做归属校验的调用者也蹭不到别的租户的航班。
        String key = tenantId + ":" + storeId;

        SingleFlight.Join<RetrieveEngineService> join =
                sf.doChan(key, () -> buildEngine(tenantId, storeId, generation, publisher),
                        onFlightJoin);
        if (flightObserver != null) {
            flightObserver.accept(join.shared());
        }
        if (join.error() != null) {
            // 已是哨兵：构建自己记了原因，原始错误刻意不带回调用方。
            throw RetrieveEngineException.rethrow(join.error());
        }
        return join.value();
    }

    /** 注销后立刻可重试，不干等上一份配置留下的冷却。 */
    void clearCooldown(String storeId) {
        synchronized (cooldownLock) {
            failedUntil.remove(storeId);
        }
    }

    /** 在虚拟线程上跑构建并施加 {@code buildTimeout}。 */
    private RetrieveEngineService buildEngine(long tenantId, String storeId, long generation,
                                              Publisher publisher) {
        CompletableFuture<RetrieveEngineService> future = new CompletableFuture<>();
        Thread worker = Thread.ofVirtual().name("engine-build-" + storeId).start(() -> {
            try {
                future.complete(buildEngineInner(tenantId, storeId, generation, publisher));
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });
        try {
            return future.get(buildTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            worker.interrupt();
            markBuildFailed(storeId);
            throw RetrieveEngineException.VECTOR_STORE_UNAVAILABLE;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CancellationException("interrupted waiting for engine build");
        } catch (ExecutionException e) {
            throw RetrieveEngineException.rethrow(e.getCause());
        }
    }

    private RetrieveEngineService buildEngineInner(long tenantId, String storeId, long generation,
                                                   Publisher publisher) {
        try {
            // 同键的更早一班航班可能在我们 miss 之后完成了。
            RetrieveEngineService published = publisher.findPublished(storeId);
            if (published != null) {
                return published;
            }
            VectorStoreView store;
            try {
                store = storeLookup.byId(tenantId, storeId);
            } catch (RuntimeException e) {
                // store 很可能存在，只是元数据库答不上来。这里说"not found"会让异步 worker
                // 因为一次短暂故障丢掉任务。
                log.error("[retriever.loader] loading store {} for rebuild failed", storeId, e);
                throw RetrieveEngineException.VECTOR_STORE_UNAVAILABLE;
            }
            if (store == null) {
                throw RetrieveEngineException.VECTOR_STORE_NOT_FOUND;
            }
            RetrieveEngineService svc;
            try {
                svc = factory.build(store);
            } catch (EngineFactory.EngineNotSupportedException e) {
                // 停用/未知类型是配置错误，不是暂时不可用：明确分类，不静默改走别的引擎。
                log.warn("[retriever.loader] store {} uses unsupported engine type", storeId, e);
                markBuildFailed(storeId);
                throw new RetrieveEngineException(
                        RetrieveEngineException.Kind.ENGINE_TYPE_UNSUPPORTED, e.getMessage());
            } catch (RuntimeException e) {
                // 原因止于这条日志：它带着后端端点，不能回流给调用方。
                log.error("[retriever.loader] rebuilding engine for store {} failed, retrying no sooner than {}",
                        storeId, rebuildCooldown, e);
                markBuildFailed(storeId);
                throw RetrieveEngineException.VECTOR_STORE_UNAVAILABLE;
            }
            if (svc == null) {
                // 发布 null 会让此后每个读这张表的调用方都 NPE。
                log.error("[retriever.loader] engine factory returned no engine for store {}",
                        storeId);
                throw RetrieveEngineException.VECTOR_STORE_UNAVAILABLE;
            }
            if (!publisher.publishIfGenerationUnchanged(storeId, generation, svc)) {
                // 构建期间条目变了：这一条在发布前就过期了，落地的那个才是权威；调用方重试即取到。
                throw RetrieveEngineException.VECTOR_STORE_UNAVAILABLE;
            }
            clearCooldown(storeId);
            return svc;
        } catch (Throwable surprise) {
            // 兜底：第三方客户端构造函数抛出的异常/错误不能带走整个进程
            // （常规构建失败路径已在上面各自兜住，这里接的是 Error 一类意外）；此路径**不设冷却**。
            if (surprise instanceof RetrieveEngineException sentinel) {
                throw sentinel;
            }
            log.error("[retriever.loader] engine build failed unexpectedly for store {}",
                    storeId, surprise);
            throw RetrieveEngineException.VECTOR_STORE_UNAVAILABLE;
        }
    }

    private boolean inFailureCooldown(String storeId) {
        synchronized (cooldownLock) {
            Instant until = failedUntil.get(storeId);
            return until != null && Instant.now().isBefore(until);
        }
    }

    private void markBuildFailed(String storeId) {
        synchronized (cooldownLock) {
            failedUntil.put(storeId, Instant.now().plus(rebuildCooldown));
        }
    }

    /**
     * 同一 key 的并发调用折叠成一次执行，等待者共享结果并标记 {@code shared=true}。
     */
    static final class SingleFlight {

        /** 一次航班的结果（值/错误/是否共享）。 */
        static final class Join<T> {
            private final T value;
            private final Throwable error;
            private final boolean shared;

            Join(T value, Throwable error, boolean shared) {
                this.value = value;
                this.error = error;
                this.shared = shared;
            }

            T value() {
                return value;
            }

            Throwable error() {
                return error;
            }

            boolean shared() {
                return shared;
            }
        }

        private final ConcurrentHashMap<String, Flight<?>> flights = new ConcurrentHashMap<>();

        @SuppressWarnings("unchecked")
        <T> Join<T> doChan(String key, Supplier<T> build, Runnable onFlightJoin) {
            Flight<T> mine = new Flight<>();
            Flight<T> running = (Flight<T>) flights.putIfAbsent(key, mine);
            if (running != null) {
                return running.join(onFlightJoin);
            }
            // 挂上航班后立刻回调（leader 与等待者都在"已挂上"时触发）。
            if (onFlightJoin != null) {
                onFlightJoin.run();
            }
            T value = null;
            Throwable failure = null;
            try {
                value = build.get();
            } catch (Throwable t) {
                failure = t;
            } finally {
                // 先摘掉航班再交付结果——此后到达的调用者开新航班。
                flights.remove(key, mine);
            }
            boolean shared = mine.waiters.get() > 0;
            mine.publish(value, failure);
            return new Join<>(value, failure, shared);
        }

        private static final class Flight<T> {
            private final CountDownLatch done = new CountDownLatch(1);
            private final AtomicInteger waiters = new AtomicInteger();
            private volatile T value;
            private volatile Throwable failure;

            Join<T> join(Runnable onFlightJoin) {
                waiters.incrementAndGet();
                if (onFlightJoin != null) {
                    onFlightJoin.run();
                }
                try {
                    done.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new CancellationException("interrupted waiting for engine build");
                }
                return new Join<>(value, failure, true);
            }

            void publish(T value, Throwable failure) {
                this.value = value;
                this.failure = failure;
                done.countDown();
            }
        }
    }
}
