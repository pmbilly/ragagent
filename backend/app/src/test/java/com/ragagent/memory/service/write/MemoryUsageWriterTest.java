package com.ragagent.memory.service.write;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.memory.domain.item.MemoryItem;
import com.ragagent.memory.domain.scope.MemoryScope;
import com.ragagent.memory.repository.MemoryRepository;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** 异步用量回写必须在后台线程恢复提交时的请求身份（TenantLine 依赖它）。 */
class MemoryUsageWriterTest {

    private static final long TENANT = 7L;

    @AfterEach
    void clearContext() {
        TenantContext.clear();
    }

    @Test
    void asyncTouchRestoresCapturedTenant() throws Exception {
        MemoryRepository repo = mock(MemoryRepository.class);
        CountDownLatch called = new CountDownLatch(1);
        AtomicReference<Long> threadTenant = new AtomicReference<>();
        doAnswer(invocation -> {
            threadTenant.set(TenantContext.currentTenantId());
            called.countDown();
            return null;
        }).when(repo).touchUsed(any(MemoryScope.class), anyList());

        TenantContext.set(TENANT, new TenantContext.Principal("web_user", "u1"),
                "viewer", false, "", false);

        MemoryItem item = new MemoryItem();
        item.setId("m1");
        new MemoryUsageWriter(repo).touchAsync(new MemoryScope(TENANT, "web:u1"), List.of(item));

        assertThat(called.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(threadTenant.get()).isEqualTo(TENANT);
    }
}
