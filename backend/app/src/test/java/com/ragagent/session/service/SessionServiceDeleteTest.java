package com.ragagent.session.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ragagent.framework.config.ConversationProperties;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.knowledge.api.catalog.KnowledgeDeletePort;
import com.ragagent.modelruntime.api.ModelRuntime;
import com.ragagent.modelruntime.spi.ModelCatalogReader;
import com.ragagent.session.conversation.SessionLookupScope;
import com.ragagent.session.conversation.SessionService;
import com.ragagent.session.domain.conversation.Session;
import com.ragagent.session.repository.MessageRepository;
import com.ragagent.session.repository.MessageSuggestionRepository;
import com.ragagent.session.repository.SessionRepository;
import com.ragagent.session.support.SessionNotFoundException;
import com.ragagent.websearch.api.WebSearchTempStatePort;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 会话删除的可见性：删除必须与列表 / 详情看到的东西对齐。
 *
 * <p>回归背景：控制台列表允许管理员看到渠道托管会话（embed / IM / API-Key），
 * 但删除只按 {@code user_id = 当前用户} 过滤，导致在侧栏勾选这些会话批量删除必然
 * 404（后端日志 {@code No visible sessions found for batch delete}）。</p>
 */
class SessionServiceDeleteTest {

    private static final long TENANT = 10002L;
    private static final String OWN_ID = "5001";
    private static final long OWN_PK = 5001L;
    private static final String EMBED_ID = "5002";
    private static final long EMBED_PK = 5002L;
    private static final String USER_ID = "u-1";

    private SessionRepository repo;
    private MessageSuggestionRepository suggestionRepository;
    private SessionService service;

    @BeforeEach
    void setUp() {
        repo = mock(SessionRepository.class);
        suggestionRepository = mock(MessageSuggestionRepository.class);
        service = new SessionService(repo,
                mock(MessageRepository.class),
                suggestionRepository,
                mock(KnowledgeDeletePort.class),
                mock(ModelCatalogReader.class),
                mock(ModelRuntime.class),
                mock(ConversationProperties.class),
                mock(WebSearchTempStatePort.class));
        TenantContext.set(TENANT, null, null, false, USER_ID, false);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        SessionLookupScope.clear();
    }

    private static Session session(long id, String owner) {
        Session s = new Session();
        s.setId(id);
        s.setTenantId(TENANT);
        s.setUserId(owner);
        return s;
    }

    private void stubOwnerScopedLookup() {
        when(repo.get(anyString(), eq(OWN_PK)))
                .thenReturn(session(OWN_PK, USER_ID));
        when(repo.getImPlatform(anyLong(), anyLong())).thenReturn("");
    }

    private void stubAdminConsoleEmbedLookup() {
        when(repo.get(anyString(), eq(EMBED_PK)))
                .thenThrow(new SessionNotFoundException());
        when(repo.getById(EMBED_PK))
                .thenReturn(session(EMBED_PK, "embed_session:10002:chan-1:visitor-1"));
        when(repo.getImPlatform(anyLong(), anyLong())).thenReturn("");
    }

    @Test
    void ownSessionIsDeletedInsideOwnerScope() {
        stubOwnerScopedLookup();
        when(repo.delete(nullable(String.class), eq(OWN_PK))).thenReturn(1L);

        assertThatCode(() -> service.deleteSession(OWN_ID)).doesNotThrowAnyException();
        verify(repo).delete(USER_ID, OWN_PK);
    }

    @Test
    void adminDeletesChannelManagedSessionListedInConsole() {
        TenantContext.set(TENANT, null, "admin", false, USER_ID, false);
        stubAdminConsoleEmbedLookup();
        when(repo.delete(isNull(), eq(EMBED_PK))).thenReturn(1L);

        assertThatCode(() -> service.deleteSession(EMBED_ID)).doesNotThrowAnyException();
        verify(repo).delete(null, EMBED_PK);
    }

    @Test
    void nonAdminStillCannotDeleteChannelManagedSession() {
        stubAdminConsoleEmbedLookup();

        assertThatThrownBy(() -> service.deleteSession(EMBED_ID))
                .isInstanceOf(SessionNotFoundException.class);
        verify(repo, never()).delete(any(), anyLong());
    }

    @Test
    void batchDeleteAcceptsOwnAndConsoleVisibleRows() {
        TenantContext.set(TENANT, null, "admin", false, USER_ID, false);
        when(repo.getByIds(anyString(), anyList()))
                .thenReturn(List.of(session(OWN_PK, USER_ID)));
        stubAdminConsoleEmbedLookup();
        when(repo.batchDelete(nullable(String.class), anyList())).thenReturn(2L);

        assertThatCode(() -> service.batchDeleteSessions(List.of(OWN_ID, EMBED_ID)))
                .doesNotThrowAnyException();

        verify(repo).batchDelete(eq(USER_ID), eq(List.of(OWN_PK)));
        verify(repo).batchDelete(isNull(), eq(List.of(EMBED_PK)));
        verify(suggestionRepository).deleteBySessionIds(eq(TENANT), eq(List.of(OWN_PK, EMBED_PK)));
    }

    @Test
    void batchDeleteOfOnlyInvisibleIdsStillReportsNotFound() {
        when(repo.getByIds(anyString(), anyList())).thenReturn(List.of());
        when(repo.get(anyString(), anyLong()))
                .thenThrow(new SessionNotFoundException());

        assertThatThrownBy(() -> service.batchDeleteSessions(List.of("missing-1", "missing-2")))
                .isInstanceOf(SessionNotFoundException.class);
    }
}
