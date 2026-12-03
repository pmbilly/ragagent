package com.ragagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ragagent.TestSchema;
import com.ragagent.channel.api.SessionLastRequestState;
import com.ragagent.session.domain.conversation.Session;
import com.ragagent.session.repository.SessionRepository;
import com.ragagent.session.support.SessionNotFoundException;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 会话仓储语义（H2）。
 *
 * <p>覆盖的是 SQL 层的真实行为，mock 测不出来的那部分：可见性范围条件、软删除、
 * 影响行数（用于区分"不存在/不可见"与真出错）、以及 {@code is_pinned} 这个
 * **字段名与列名不一致**的字段。</p>
 *
 * <p>⚠️ {@code @AutoConfigureMockMvc} 看似多余，但它让本类与其余契约测试共用同一个
 * Spring 上下文缓存键——多一个独立上下文键会波及 MCP 的静态 SsrfGuard 装配（详见
 * {@code TenantAPIKeyRepositoryTest} 的类注释）。沿用该惯例即可。</p>
 */
@SpringBootTest(properties = "ragagent.persistence.tenant-line=auto")
@AutoConfigureMockMvc
class SessionRepositoryTest {

    private static final long TENANT = 10002L;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private SessionRepository repo;

    @BeforeEach
    void tenantContext() {
        com.ragagent.framework.tenant.TenantContext.set(TENANT, null, null, false, null, false);
    }

    @org.junit.jupiter.api.AfterEach
    void clearTenantContext() {
        com.ragagent.framework.tenant.TenantContext.clear();
    }

    @BeforeEach
    void seed() {
        TestSchema.createTables(jdbc);
        TestSchema.resetData(jdbc);
    }

    private Session newSession(String title, String owner) {
        Session s = new Session();
        s.setTenantId(TENANT);
        s.setTitle(title);
        s.setDescription("");
        if (owner != null) {
            s.setUserId(owner);
        }
        return s;
    }

    // ── 创建 ────────────────────────────────────────────────────────────────

    @Test
    void createAssignsIdWhenCallerDoesNotSupplyOne() {
        // 主键由 ASSIGN_ID 生成（调用方未提供时）
        Session s = newSession("t", "u1");

        Session created = repo.create(s);

        assertThat(created.getId()).isNotNull().isPositive();
        assertThat(created.getCreatedAt()).isNotNull();
        assertThat(created.getUpdatedAt()).isNotNull();
    }

    @Test
    void createPersistsEmptyStringsNotNull() {
        // 落库语义：缺省（null）的字符串列写空串 '' 而非 NULL
        Session created = repo.create(newSession("t", null));
        String userId = jdbc.queryForObject(
                "SELECT user_id FROM sessions WHERE id = ?", String.class, created.getId());
        assertThat(userId).isNotNull().isEmpty();
    }

    // ── 可见性范围 ──────────────────────────────────────────────────────────

    @Test
    void userScopeAcceptsOwnRowsAndLegacyEmptyOwnerRows() {
        // 可见性范围只拦非空 user_id：user_id 为空的历史行对所有 owner 都可见
        Session mine = repo.create(newSession("mine", "u1"));
        Session legacy = repo.create(newSession("legacy", ""));  // user_id = ''
        Session other = repo.create(newSession("other", "u2"));

        assertThat(repo.get("u1", mine.getId()).getTitle()).isEqualTo("mine");
        assertThat(repo.get("u1", legacy.getId()).getTitle()).isEqualTo("legacy");
        assertThatThrownBy(() -> repo.get("u1", other.getId()))
                .isInstanceOf(SessionNotFoundException.class);
    }

    @Test
    void emptyOwnerScopeSeesEverythingInTheTenant() {
        // ownerID 为空 = 不做范围裁剪（API-Key / 租户级调用方走这条）
        Session a = repo.create(newSession("a", "u1"));
        Session b = repo.create(newSession("b", "u2"));

        assertThat(repo.getByTenantId("")).extracting(Session::getId)
                .containsExactlyInAnyOrder(a.getId(), b.getId());
    }

    @Test
    void tenantIsolationIsEnforced() {
        Session other = newSession("other-tenant", "u1");
        other.setTenantId(99999L);
        repo.create(other);
        assertThatThrownBy(() -> repo.get("u1", other.getId()))
                .isInstanceOf(SessionNotFoundException.class);
    }

    @Test
    void getByIdSkipsTheOwnerScope() {
        // GetByID 是"管理员越权读"的第二跳，**不带** user 范围
        Session other = repo.create(newSession("other", "u2"));
        assertThat(repo.getById(other.getId()).getTitle()).isEqualTo("other");
    }

    // ── 软删除 ──────────────────────────────────────────────────────────────

    @Test
    void deleteIsSoftAndHidesTheRowFromReads() {
        Session s = repo.create(newSession("t", "u1"));

        assertThat(repo.delete("u1", s.getId())).isEqualTo(1);
        // 行还在，只是被标记
        assertThat(jdbc.queryForObject(
                "SELECT deleted_at FROM sessions WHERE id = ?", Object.class, s.getId())).isNotNull();
        assertThatThrownBy(() -> repo.get("u1", s.getId()))
                .isInstanceOf(SessionNotFoundException.class);
    }

    @Test
    void deleteByAnotherUserAffectsNothing() {
        Session s = repo.create(newSession("t", "u1"));
        assertThat(repo.delete("u2", s.getId())).isZero();
        assertThat(repo.get("u1", s.getId())).isNotNull();
    }

    @Test
    void batchDeleteWithEmptyIdsIsANoOp() {
        // 空 ids 直接返回 0，**不做**全租户删除
        repo.create(newSession("t", "u1"));
        assertThat(repo.batchDelete("u1", List.of())).isZero();
        assertThat(repo.getByTenantId("u1")).hasSize(1);
    }

    @Test
    void deleteAllByTenantIdRemovesEveryVisibleRow() {
        repo.create(newSession("a", "u1"));
        repo.create(newSession("b", "u1"));
        repo.create(newSession("c", "u2"));

        assertThat(repo.deleteAllByTenantId("u1")).isEqualTo(2);
        assertThat(repo.getByTenantId("u1")).isEmpty();
        assertThat(repo.getByTenantId("u2")).hasSize(1);
    }

    // ── 更新 ────────────────────────────────────────────────────────────────

    @Test
    void updateOverwritesTitleAndDescriptionUnconditionally() {
        Session s = repo.create(newSession("old", "u1"));
        s.setTitle("");
        s.setDescription("");

        assertThat(repo.update(s, "u1")).isEqualTo(1);

        Session after = repo.get("u1", s.getId());
        assertThat(after.getTitle()).isEmpty();
        assertThat(after.getDescription()).isEmpty();
    }

    @Test
    void updateByAnotherUserAffectsNothing() {
        Session s = repo.create(newSession("old", "u1"));
        s.setTitle("hacked");
        assertThat(repo.update(s, "u2")).isZero();
        assertThat(repo.get("u1", s.getId()).getTitle()).isEqualTo("old");
    }

    @Test
    void setOwnerIdIgnoresTheUserScope() {
        // setOwnerId 刻意不做 user 范围
        Session s = repo.create(newSession("t", ""));
        assertThat(repo.setOwnerId(s.getId(), "u9")).isEqualTo(1);
        assertThat(repo.getById(s.getId()).getUserId()).isEqualTo("u9");
    }

    @Test
    void setPinnedTogglesBothColumns() {
        Session s = repo.create(newSession("t", "u1"));

        assertThat(repo.setPinned("u1", s.getId(), true)).isEqualTo(1);
        Session pinned = repo.get("u1", s.getId());
        assertThat(pinned.isPinned()).isTrue();
        assertThat(pinned.getPinnedAt()).isNotNull();

        // 取消置顶要把 pinned_at 显式清成 NULL，不是"省略该列"
        assertThat(repo.setPinned("u1", s.getId(), false)).isEqualTo(1);
        Session unpinned = repo.get("u1", s.getId());
        assertThat(unpinned.isPinned()).isFalse();
        assertThat(unpinned.getPinnedAt()).isNull();
    }

    // ── last_request_state（走遗留的 agent_config jsonb 列） ─────────────────

    @Test
    void updateLastRequestStateWritesOnlyThatColumn() {
        Session s = repo.create(newSession("keep-me", "u1"));

        SessionLastRequestState state = new SessionLastRequestState();
        state.setAgentId("agent-1");
        state.setAgentEnabled(true);
        state.setModelId("model-1");
        state.setWebSearchEnabled(true);

        assertThat(repo.updateLastRequestState(TENANT, "u1", s.getId(), state)).isEqualTo(1);

        Session after = repo.get("u1", s.getId());
        // 这条路径**不碰** title/description
        assertThat(after.getTitle()).isEqualTo("keep-me");
        assertThat(after.getLastRequestState()).isNotNull();
        assertThat(after.getLastRequestState().getAgentId()).isEqualTo("agent-1");
        assertThat(after.getLastRequestState().isAgentEnabled()).isTrue();
        assertThat(after.getLastRequestState().isWebSearchEnabled()).isTrue();
    }

    @Test
    void updateLastRequestStateRespectsTheOwnerScope() {
        Session s = repo.create(newSession("t", "u1"));
        assertThat(repo.updateLastRequestState(TENANT, "u2", s.getId(),
                new SessionLastRequestState())).isZero();
    }

    // ── IM 来源 ─────────────────────────────────────────────────────────────

    @Test
    void getImPlatformReturnsEmptyWhenNoMappingExists() {
        Session s = repo.create(newSession("t", "u1"));
        assertThat(repo.getImPlatform(TENANT, s.getId())).isEmpty();
    }

    @Test
    void getImPlatformFindsTheMappingAndIgnoresItsSoftDelete() {
        // 任何映射（活的或被清掉的）都表明这个会话来自 IM——
        // 所以这条查询**不筛** im_channel_sessions.deleted_at
        Session s = repo.create(newSession("t", "u1"));
        jdbc.update("INSERT INTO im_channel_sessions "
                        + "(id, platform, user_id, chat_id, session_id, tenant_id, status, deleted_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, CURRENT_TIMESTAMP)",
                1L, "feishu", "im-user", "chat-1", s.getId(), TENANT, "active");

        assertThat(repo.getImPlatform(TENANT, s.getId())).isEqualTo("feishu");
    }

    @Test
    void getImPlatformIsScopedToTheTenant() {
        Session s = repo.create(newSession("t", "u1"));
        jdbc.update("INSERT INTO im_channel_sessions "
                        + "(id, platform, user_id, chat_id, session_id, tenant_id, status) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                1L, "feishu", "im-user", "chat-1", s.getId(), TENANT, "active");

        com.ragagent.framework.tenant.TenantContext.set(99999L, null, null, false, null, false);
        try {
            assertThat(repo.getImPlatform(99999L, s.getId())).isEmpty();
        } finally {
            com.ragagent.framework.tenant.TenantContext.set(TENANT, null, null, false, null, false);
        }
    }

    // ── 分页 ────────────────────────────────────────────────────────────────

    @Test
    void pagedReadClampsPageAndSizeLikeGoPagination() throws Exception {
        for (int i = 0; i < 3; i++) {
            Session s = repo.create(newSession("s" + i, "u1"));
            // 让 updated_at 严格递增，否则同毫秒内的排序不稳定
            Thread.sleep(5);
            s.setTitle("s" + i);
            repo.update(s, "u1");
        }

        // page<1 → 1；pageSize<1 → 20
        SessionRepository.PagedSessions all = repo.getPagedByTenantId("u1", 0, 0);
        assertThat(all.total()).isEqualTo(3);
        assertThat(all.sessions()).hasSize(3);

        SessionRepository.PagedSessions firstPage = repo.getPagedByTenantId("u1", 1, 2);
        assertThat(firstPage.total()).isEqualTo(3);
        assertThat(firstPage.sessions()).hasSize(2);
        // updated_at DESC：最后改的 s2 在最前
        assertThat(firstPage.sessions().get(0).getTitle()).isEqualTo("s2");

        SessionRepository.PagedSessions secondPage = repo.getPagedByTenantId("u1", 2, 2);
        assertThat(secondPage.sessions()).hasSize(1);
    }
}
