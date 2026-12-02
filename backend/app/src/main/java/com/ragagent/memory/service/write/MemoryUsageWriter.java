package com.ragagent.memory.service.write;

import com.ragagent.framework.tenant.TenantContextSnapshot;
import com.ragagent.framework.tenant.TenantScope;
import com.ragagent.memory.domain.item.MemoryItem;
import com.ragagent.memory.domain.scope.MemoryScope;
import com.ragagent.memory.repository.MemoryRepository;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 记忆用量回写：把「确实被模型读过」的条目异步记一次使用。
 *
 * <p>召回与搜索共用同一个实例——回写本身无状态，共享只省一个虚拟线程池的
 * 重复样板；两个入口走的是同一条 {@code repo.touchUsed} 写法。</p>
 */
public final class MemoryUsageWriter {

    static final Logger log = LoggerFactory.getLogger(MemoryUsageWriter.class);

    private final MemoryRepository repo;

    public MemoryUsageWriter(MemoryRepository repo) {
        this.repo = repo;
    }

    /**
     * 记下使用情况，但不给请求的关键路径增加一次写。
     *
     * <p>它跑在异步线程上，HTTP handler 返回之后仍然活着。
     * 注意它<b>只</b>用显式传进去的 scope；身份在提交线程捕获快照，
     * 后台线程按快照重建 {@code TenantContext}/{@code TenantScope}（不直接读 ThreadLocal）。</p>
     */
    public void touchAsync(MemoryScope scope, List<MemoryItem> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        List<String> ids = new ArrayList<>(items.size());
        for (MemoryItem item : items) {
            if (item != null) {
                ids.add(item.getId());
            }
        }
        if (ids.isEmpty()) {
            return;
        }
        TenantContextSnapshot identity = TenantContextSnapshot.capture();
        Thread.ofVirtual().name("memory-touch").start(() -> TenantScope.run(identity, () -> {
            try {
                repo.touchUsed(scope, ids);
            } catch (RuntimeException e) {
                log.warn("memory: touch used failed", e);
            }
        }));
    }
}
