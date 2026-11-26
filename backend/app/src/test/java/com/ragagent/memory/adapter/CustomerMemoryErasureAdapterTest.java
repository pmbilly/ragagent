package com.ragagent.memory.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.memory.domain.scope.MemoryScope;
import com.ragagent.memory.mapper.MemoryItemEmbeddingMapper;
import com.ragagent.memory.mapper.MemorySubjectMapper;
import com.ragagent.memory.repository.MemoryRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * P0-3：客户记忆擦除的租户一致性。
 *
 * <p>显式 {@code tenantId} 不等于上下文——TenantLine 会追加 `tenant_id = 上下文`；
 * 两者不一致时 5 条删除会静默不中，必须在数据库访问前失败。</p>
 */
class CustomerMemoryErasureAdapterTest {

    private static final long TENANT = 910001L;
    private static final long OTHER = 910002L;

    private final MemoryRepository repository = mock(MemoryRepository.class);
    private final MemorySubjectMapper subjectMapper = mock(MemorySubjectMapper.class);
    private final MemoryItemEmbeddingMapper embeddingMapper = mock(MemoryItemEmbeddingMapper.class);
    private final CustomerMemoryErasureAdapter adapter =
            new CustomerMemoryErasureAdapter(repository, subjectMapper, embeddingMapper);

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("上下文与目标一致：五步删除都带同一个 scope")
    void matchingTenantRunsAllSteps() {
        TenantContext.set(TENANT, null, null, false, null, false);
        when(repository.deleteAll(any())).thenReturn(3L);

        long deleted = adapter.eraseAll(TENANT, "c-1");

        ArgumentCaptor<MemoryScope> scope = ArgumentCaptor.forClass(MemoryScope.class);
        verify(repository).deleteAll(scope.capture());
        assertThat(scope.getValue().tenantId()).isEqualTo(TENANT);
        assertThat(scope.getValue().subjectId()).isEqualTo("customer:c-1");
        verify(embeddingMapper).deleteAllInScope(eq(TENANT), eq("customer:c-1"));
        verify(repository).deleteAllTopics(scope.getValue());
        verify(repository).deleteAllDocAffinity(scope.getValue());
        verify(subjectMapper).deleteByScope(eq(TENANT), eq("customer:c-1"));
        assertThat(deleted).isEqualTo(3);
    }

    @Test
    @DisplayName("上下文指向他租户：数据库访问前失败，不静默删空")
    void mismatchedTenantFailsBeforeAnyWrite() {
        TenantContext.set(OTHER, null, null, false, null, false);

        assertThatThrownBy(() -> adapter.eraseAll(TENANT, "c-1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("tenant mismatch");

        verifyNoInteractions(repository, embeddingMapper, subjectMapper);
    }

    @Test
    @DisplayName("无上下文（后台路径）：按显式租户执行")
    void noContextStillRunsWithExplicitTenant() {
        TenantContext.clear();
        when(repository.deleteAll(any())).thenReturn(0L);

        assertThat(adapter.eraseAll(TENANT, "c-1")).isZero();
        verify(repository).deleteAll(any(MemoryScope.class));
    }
}
