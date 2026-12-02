package com.ragagent.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.ragagent.config.MybatisPlusConfig;
import com.ragagent.config.TenantDataSourceWiring;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.session.domain.conversation.Session;
import com.ragagent.session.domain.message.Message;
import com.ragagent.session.domain.message.MessageSuggestionEvent;
import com.ragagent.session.domain.message.MessageSuggestionSet;
import com.ragagent.session.mapper.MessageMapper;
import com.ragagent.session.mapper.MessageSuggestionMapper;
import com.ragagent.session.mapper.SessionMapper;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * 会话域 bigint 主键的真实 PostgreSQL 读写验证（新 V1）。
 *
 * <p>H2 的隐式类型转换会掩盖 varchar/bigint 绑定错误；本 IT 走应用角色 + 真实
 * {@code bigint} 列连续写入 Session → Message → MessageSuggestionSet（自定义
 * {@code insertIfAbsent*}）→ MessageSuggestionEvent，断言 {@code ASSIGN_ID} /
 * 显式 {@code IdWorker} 回填、引用列可写、读回类型为数字，且原始 JSON 输出的 ID
 * 仍是十进制字符串。</p>
 *
 * <p>跳过语义：{@code RAGAGENT_PG_IT=true} 才执行（同既有 PG IT）。</p>
 */
@SpringBootTest(classes = SessionIdIT.ItConfig.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
@EnabledIfEnvironmentVariable(named = "RAGAGENT_PG_IT", matches = "true")
class SessionIdIT {

    @Configuration
    @ImportAutoConfiguration({DataSourceAutoConfiguration.class,
            DataSourceTransactionManagerAutoConfiguration.class,
            TransactionAutoConfiguration.class,
            MybatisPlusAutoConfiguration.class})
    @Import({TenantDataSourceWiring.class, MybatisPlusConfig.class})
    @MapperScan("com.ragagent.session.mapper")
    static class ItConfig {
    }

    private static final AtomicLong TENANT_SEQ = new AtomicLong(9500);

    @Autowired
    private DataSource dataSource;
    @Autowired
    private SessionMapper sessionMapper;
    @Autowired
    private MessageMapper messageMapper;
    @Autowired
    private MessageSuggestionMapper suggestionMapper;

    private JdbcTemplate adminJdbc;
    private long tenantId;

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        var pg = PostgresTenantIsolationInfra.start();
        registry.add("spring.datasource.url", () -> PostgresTenantIsolationInfra.appJdbcUrl(pg));
        registry.add("spring.datasource.username", () -> PostgresTenantIsolationInfra.APP_USER);
        registry.add("spring.datasource.password", () -> PostgresTenantIsolationInfra.APP_PASSWORD);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.flyway.enabled", () -> "false");
        registry.add("ragagent.persistence.tenant-line", () -> "off");
    }

    @BeforeAll
    static void startInfra() {
        PostgresTenantIsolationInfra.start();
    }

    @BeforeEach
    void seedTenant() {
        var pg = PostgresTenantIsolationInfra.start();
        adminJdbc = new JdbcTemplate(new DriverManagerDataSource(
                pg.getJdbcUrl(), PostgresTenantIsolationInfra.ADMIN_USER,
                PostgresTenantIsolationInfra.ADMIN_PASSWORD));
        tenantId = TENANT_SEQ.incrementAndGet();
        adminJdbc.update("INSERT INTO tenants (id, name, business) VALUES (?, ?, 'it')",
                tenantId, "session-id-" + tenantId);
        TenantContext.set(tenantId, null, null, false, null, false);
    }

    @AfterEach
    void clearContext() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("bigint 主键：会话/消息/建议集/事件写入与读回，JSON ID 仍为十进制字符串")
    void writesSessionRowsWithBigintIdsAndStringJson() throws Exception {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        Session session = new Session();
        session.setTenantId(tenantId);
        session.setTitle("it-session");
        session.setDescription("");
        session.setUserId("it-user");
        session.setCreatedAt(now);
        session.setUpdatedAt(now);
        sessionMapper.insert(session);
        assertThat(session.getId()).isNotNull().isPositive();

        String sessionJson = JsonMappers.lenient().writeValueAsString(session);
        assertThat(sessionJson).contains("\"id\":\"" + session.getId() + "\"");

        Message message = new Message();
        message.setTenantId(tenantId);
        message.setSessionId(session.getId());
        message.setRequestId("it-req");
        message.setRole(Message.ROLE_ASSISTANT);
        message.setContent("hello bigint");
        message.setCompleted(true);
        message.setCreatedAt(now);
        message.setUpdatedAt(now);
        messageMapper.insert(message);
        assertThat(message.getId()).isNotNull().isPositive();

        String messageJson = JsonMappers.lenient().writeValueAsString(message);
        assertThat(messageJson).contains("\"id\":\"" + message.getId() + "\"");
        assertThat(messageJson).contains("\"sessionId\":\"" + session.getId() + "\"");

        Message readBack = messageMapper.selectOne(new LambdaQueryWrapper<Message>()
                .eq(Message::getId, message.getId())
                .isNull(Message::getDeletedAt));
        assertThat(readBack).isNotNull();
        assertThat(readBack.getSessionId()).isEqualTo(session.getId());

        // 自定义 insertIfAbsent* 不套 ASSIGN_ID：调用方必须显式给雪花 ID
        MessageSuggestionSet suggestion = new MessageSuggestionSet();
        suggestion.setId(IdWorker.getId());
        suggestion.setTenantId(tenantId);
        suggestion.setSessionId(session.getId());
        suggestion.setAssistantMessageId(message.getId());
        suggestion.setAgentId("");
        suggestion.setAgentTenantId(0);
        suggestion.setPlacement(MessageSuggestionSet.PLACEMENT_AFTER_ANSWER);
        suggestion.setConfigHash("it-hash");
        suggestion.setLocale("zh-CN");
        suggestion.setStatus(MessageSuggestionSet.STATUS_READY);
        suggestion.setAllowRegenerate(false);
        suggestion.setSuppressionReason("");
        suggestion.setQuestions(List.of());
        suggestion.setPromptTokens(1);
        suggestion.setCompletionTokens(2);
        suggestion.setLatencyMs(3);
        suggestion.setErrorCode("");
        suggestion.setCreatedAt(now);
        suggestion.setUpdatedAt(now);
        assertThat(suggestionMapper.insertIfAbsentPostgres(suggestion)).isEqualTo(1);
        assertThat(suggestion.getId()).isNotNull().isPositive();

        MessageSuggestionSet suggestionRead = suggestionMapper.selectById(suggestion.getId());
        assertThat(suggestionRead).isNotNull();
        assertThat(suggestionRead.getSessionId()).isEqualTo(session.getId());
        assertThat(suggestionRead.getAssistantMessageId()).isEqualTo(message.getId());
        assertThat(suggestionRead.getModelId()).isNull();

        MessageSuggestionEvent event = new MessageSuggestionEvent();
        event.setId(IdWorker.getId());
        event.setTenantId(tenantId);
        event.setSessionId(session.getId());
        event.setSuggestionSetId(suggestion.getId());
        event.setQuestionId("q-1");
        event.setEventType(MessageSuggestionEvent.EVENT_CLICK);
        event.setActorId("it-user");
        event.setCreatedAt(now);
        suggestionMapper.insertEvent(event);
        assertThat(event.getId()).isNotNull().isPositive();
        Long eventCount = adminJdbc.queryForObject(
                "SELECT COUNT(*) FROM message_suggestion_events "
                        + "WHERE id = ? AND session_id = ? AND suggestion_set_id = ?",
                Long.class, event.getId(), session.getId(), suggestion.getId());
        assertThat(eventCount).isEqualTo(1L);
    }
}
