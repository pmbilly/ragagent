package com.ragagent.session.attachment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.session.repository.TemporaryDocumentRepository;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * 解析 worker 的租户作用域：enqueueProcess 提交的线程没有请求上下文，
 * 必须在提交方快照里带 tenant 进来，否则 TenantLine 直接拒绝注入。
 */
class TemporaryDocumentProcessorTenantScopeTest {

    @Test
    void workerRunsWithSubmittingTenantContext() throws Exception {
        TemporaryDocumentRepository repo = mock(TemporaryDocumentRepository.class);
        CountDownLatch seen = new CountDownLatch(1);
        AtomicReference<Long> workerTenant = new AtomicReference<>();
        when(repo.getById(anyLong(), anyLong())).thenAnswer(invocation -> {
            workerTenant.set(TenantContext.currentTenantId());
            seen.countDown();
            return null;
        });
        TemporaryDocumentProcessor processor =
                new TemporaryDocumentProcessor(repo, null, null, null, null, null, null);

        TenantContext.set(7L, null, null, false, null, false);
        try {
            processor.enqueueProcess(7L, "123");
            assertThat(seen.await(5, TimeUnit.SECONDS)).as("worker 未执行").isTrue();
        } finally {
            TenantContext.clear();
        }

        assertThat(workerTenant.get()).isEqualTo(7L);
    }
}
