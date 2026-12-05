package com.ragagent.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ragagent.audit.api.AuditActorLookupPort;
import com.ragagent.audit.domain.AuditLog;
import com.ragagent.audit.dto.AuditLogListResponse;
import com.ragagent.audit.service.AuditActorNameResolver;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * {@link AuditActorNameResolver} 的批量契约：一页一次 IN，重复 actor 只取一次。
 */
class AuditActorNameResolverTest {

    @Test
    void resolvesAllActorIdsInOneBatch() {
        AuditActorLookupPort port = mock(AuditActorLookupPort.class);
        when(port.displayNames(any())).thenReturn(Map.of("1", "alice", "2", "bob"));
        AuditActorNameResolver resolver = new AuditActorNameResolver(port);

        AuditLog first = entry(1L, 1L);
        AuditLog second = entry(2L, 2L);
        AuditLog duplicate = entry(3L, 1L);
        Map<String, String> names = resolver.resolve(
                AuditLogListResponse.of(List.of(first, second, duplicate)));

        assertThat(names).containsEntry("1", "alice").containsEntry("2", "bob");
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<String>> ids = ArgumentCaptor.forClass(Collection.class);
        verify(port, times(1)).displayNames(ids.capture());
        assertThat(ids.getValue()).containsExactly("1", "2");
    }

    private static AuditLog entry(long id, long actorUserId) {
        AuditLog row = new AuditLog();
        row.setId(id);
        row.setActorUserId(actorUserId);
        return row;
    }
}
