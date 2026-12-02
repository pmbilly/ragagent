package com.ragagent.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.ragagent.agentmanagement.api.BuiltinAgentIds;
import com.ragagent.agentmanagement.domain.CustomAgentEntity;
import com.ragagent.agentmanagement.dto.AgentResponses;
import com.ragagent.agentmanagement.dto.AgentView;
import com.ragagent.agentmanagement.mapper.CustomAgentMapper;
import com.ragagent.agentmanagement.skill.SkillEntity;
import com.ragagent.agentmanagement.skill.mapper.SkillMapper;
import com.ragagent.channel.domain.ChannelSessionEntity;
import com.ragagent.channel.domain.EmbedChannelEntity;
import com.ragagent.channel.domain.ImChannelEntity;
import com.ragagent.channel.dto.ImChannelRows;
import com.ragagent.channel.mapper.ChannelSessionMapper;
import com.ragagent.channel.mapper.EmbedChannelMapper;
import com.ragagent.channel.mapper.ImChannelMapper;
import com.ragagent.config.MybatisPlusConfig;
import com.ragagent.config.TenantDataSourceWiring;
import com.ragagent.datasource.domain.DataSource;
import com.ragagent.datasource.domain.sync.SyncLog;
import com.ragagent.datasource.dto.DataSourceResponse;
import com.ragagent.datasource.dto.SyncLogResponse;
import com.ragagent.datasource.mapper.DataSourceMapper;
import com.ragagent.datasource.mapper.SyncLogMapper;
import com.ragagent.framework.jsonbind.JsonMappers;
import com.ragagent.framework.persistence.IdCodec;
import com.ragagent.framework.tenant.TenantContext;
import com.ragagent.mcp.domain.McpOAuthClient;
import com.ragagent.mcp.domain.McpOAuthToken;
import com.ragagent.mcp.domain.McpService;
import com.ragagent.mcp.domain.McpToolApproval;
import com.ragagent.mcp.dto.McpToolApprovalResponse;
import com.ragagent.mcp.mapper.McpOAuthClientMapper;
import com.ragagent.mcp.mapper.McpOAuthTokenMapper;
import com.ragagent.mcp.mapper.McpServiceMapper;
import com.ragagent.mcp.mapper.McpToolApprovalMapper;
import com.ragagent.session.domain.conversation.Session;
import com.ragagent.session.mapper.SessionMapper;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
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
 * Agent / MCP / 渠道 / 数据源 / 存储引用 bigint 主键的真实 PostgreSQL 读写验证（新 V1）。
 *
 * <p>H2 的隐式类型转换会掩盖 varchar/bigint 绑定错误；本 IT 走应用角色 + 真实 bigint 列，
 * 连续写入自定义 Agent → 技能 → MCP 服务/审批/OAuth → embed/IM 渠道 → 渠道会话 →
 * 数据源/同步日志，断言 {@code ASSIGN_ID} / 显式 {@code IdWorker} 回填、bigint 引用可写，
 * 并且 HTTP/JSON 边界的对象 ID 仍是十进制字符串、内建 Agent 键仍是 {@code builtin-*} 字符串。</p>
 *
 * <p>跳过语义：{@code RAGAGENT_PG_IT=true} 才执行（同既有 PG IT）。</p>
 */
@SpringBootTest(classes = AgentMcpChannelIdIT.ItConfig.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
@EnabledIfEnvironmentVariable(named = "RAGAGENT_PG_IT", matches = "true")
class AgentMcpChannelIdIT {

    @Configuration
    @ImportAutoConfiguration({DataSourceAutoConfiguration.class,
            DataSourceTransactionManagerAutoConfiguration.class,
            TransactionAutoConfiguration.class,
            MybatisPlusAutoConfiguration.class})
    @Import({TenantDataSourceWiring.class, MybatisPlusConfig.class})
    @MapperScan({"com.ragagent.agentmanagement.mapper", "com.ragagent.agentmanagement.skill.mapper",
            "com.ragagent.mcp.mapper", "com.ragagent.channel.mapper",
            "com.ragagent.datasource.mapper", "com.ragagent.session.mapper"})
    static class ItConfig {
    }

    private static final AtomicLong TENANT_SEQ = new AtomicLong(9600);

    @Autowired
    private CustomAgentMapper customAgentMapper;
    @Autowired
    private SkillMapper skillMapper;
    @Autowired
    private McpServiceMapper mcpServiceMapper;
    @Autowired
    private McpOAuthClientMapper oauthClientMapper;
    @Autowired
    private McpOAuthTokenMapper oauthTokenMapper;
    @Autowired
    private McpToolApprovalMapper toolApprovalMapper;
    @Autowired
    private EmbedChannelMapper embedChannelMapper;
    @Autowired
    private ImChannelMapper imChannelMapper;
    @Autowired
    private ChannelSessionMapper channelSessionMapper;
    @Autowired
    private DataSourceMapper dataSourceMapper;
    @Autowired
    private SyncLogMapper syncLogMapper;
    @Autowired
    private SessionMapper sessionMapper;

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
                tenantId, "agent-mcp-channel-id-" + tenantId);
        TenantContext.set(tenantId, null, null, false, null, false);
    }

    @AfterEach
    void clearContext() {
        TenantContext.clear();
    }

    @Test
    @DisplayName("自定义 Agent/技能/MCP/渠道/数据源 bigint 写入，JSON 边界仍为字符串")
    void writesAgentMcpChannelDatasourceRowsWithBigintIds() throws Exception {
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        // 自定义 Agent：自定义 @Insert 不套 ASSIGN_ID，调用方显式给雪花 ID
        CustomAgentEntity agent = new CustomAgentEntity();
        agent.setId(IdWorker.getId());
        agent.setName("it-agent");
        agent.setDescription("");
        agent.setAvatar("");
        agent.setTenantId(tenantId);
        agent.setConfig("{}");
        agent.setCreatedAt(now);
        agent.setUpdatedAt(now);
        customAgentMapper.insertAgent(agent);
        assertThat(agent.getId()).isPositive();

        CustomAgentEntity readAgent = customAgentMapper.getByIdAndTenant(agent.getId(), tenantId);
        assertThat(readAgent).isNotNull();
        AgentView agentView = AgentResponses.agent(readAgent, readAgent.getConfig());
        assertThat(agentView.id()).isEqualTo(IdCodec.format(agent.getId()));

        // 内建 Agent 键仍是字符串（虚拟行不落库，JSON 边界保持 builtin-*）
        CustomAgentEntity builtin = new CustomAgentEntity();
        builtin.setId(BuiltinAgentIds.numericId("builtin-quick-answer"));
        builtin.setBuiltin(true);
        builtin.setName("快速问答");
        builtin.setTenantId(tenantId);
        builtin.setConfig("{}");
        assertThat(AgentResponses.agent(builtin, "{}").id()).isEqualTo("builtin-quick-answer");

        // 技能：雪花主键 + slug 自然键；created_by 为 bigint 引用
        SkillEntity skill = new SkillEntity();
        skill.setTenantId(tenantId);
        skill.setSlug("it-skill");
        skill.setName("it-skill");
        skill.setDescription("it");
        skill.setContent("---\nname: 'it-skill'\nslug: 'it-skill'\n---\n\nbody\n");
        skill.setVersion(1);
        skill.setCreatedBy(IdWorker.getId());
        skill.setCreatedAt(now);
        skill.setUpdatedAt(now);
        skillMapper.insert(skill);
        assertThat(skill.getId()).isPositive();
        assertThat(skillMapper.selectOne(new LambdaQueryWrapper<SkillEntity>()
                .eq(SkillEntity::getId, skill.getId())
                .isNull(SkillEntity::getDeletedAt)).getSlug()).isEqualTo("it-skill");

        // MCP 服务 + 审批策略 + OAuth client/token
        McpService service = new McpService();
        service.setTenantId(tenantId);
        service.setName("it-mcp");
        service.setDescription("");
        service.setEnabled(true);
        service.setTransportType("sse");
        service.setUrl("https://mcp.example.test/sse");
        service.setIsBuiltin(false);
        service.setCreatedAt(now);
        service.setUpdatedAt(now);
        mcpServiceMapper.insert(service);
        assertThat(service.getId()).isPositive();

        assertThat(toolApprovalMapper.insertPolicy(IdWorker.getId(), tenantId, service.getId(),
                "search", false, true, now, now)).isEqualTo(1);
        List<McpToolApproval> approvals = toolApprovalMapper.listByService(tenantId, service.getId());
        assertThat(approvals).hasSize(1);
        assertThat(approvals.get(0).getServiceId()).isEqualTo(service.getId());
        assertThat(McpToolApprovalResponse.from(approvals.get(0)).serviceId())
                .isEqualTo(IdCodec.format(service.getId()));

        McpOAuthClient client = new McpOAuthClient();
        client.setTenantId(tenantId);
        client.setServiceId(service.getId());
        client.setClientId("it-client");
        client.setCreatedAt(now);
        client.setUpdatedAt(now);
        oauthClientMapper.insert(client);
        assertThat(client.getId()).isPositive();
        assertThat(oauthClientMapper.find(tenantId, service.getId()).getClientId())
                .isEqualTo("it-client");

        McpOAuthToken token = new McpOAuthToken();
        token.setTenantId(tenantId);
        token.setUserId("it-user");
        token.setPrincipalType("web_user");
        token.setPrincipalId("it-user");
        token.setServiceId(service.getId());
        token.setAccessToken("access");
        token.setRefreshToken("refresh");
        token.setTokenType("Bearer");
        token.setCreatedAt(now);
        token.setUpdatedAt(now);
        oauthTokenMapper.insert(token);
        assertThat(token.getId()).isPositive();
        assertThat(oauthTokenMapper.findForPrincipal(tenantId, "web_user", "it-user",
                service.getId()).getServiceId()).isEqualTo(service.getId());

        // embed / IM 渠道：自定义 @Insert 显式 IdWorker；agent_id 保持字符串
        EmbedChannelEntity embed = new EmbedChannelEntity();
        embed.setId(IdWorker.getId());
        embed.setTenantId(tenantId);
        embed.setAgentId("builtin-quick-answer");
        embed.setName("it-embed");
        embed.setEnabled(true);
        embed.setAuthMode("anonymous");
        embed.setPublishToken("pub-it");
        embed.setAllowedOrigins("[]");
        embed.setWelcomeMessage("");
        embed.setRateLimitPerMinute(30);
        embed.setRateLimitPerDay(10000);
        embed.setPrimaryColor("");
        embed.setPageTitle("");
        embed.setHeaderTitleMode("channel");
        embed.setShowSuggestedQuestions(true);
        embed.setShowThinking(false);
        embed.setWidgetPosition("bottom-right");
        embed.setAllowWebSearch(false);
        embed.setAllowFileUpload(false);
        embed.setDefaultLocale("");
        embed.setWebhookUrl("");
        embed.setWebhookSecret("");
        embed.setLauncherIcon("");
        embed.setCreatedAt(now);
        embed.setUpdatedAt(now);
        embedChannelMapper.insertChannel(embed);
        assertThat(embed.getId()).isPositive();
        assertThat(JsonMappers.lenient().writeValueAsString(embed))
                .contains("\"id\":\"" + embed.getId() + "\"");

        ImChannelEntity im = new ImChannelEntity();
        im.setId(IdWorker.getId());
        im.setTenantId(tenantId);
        im.setAgentId("builtin-quick-answer");
        im.setPlatform("feishu");
        im.setName("it-im");
        im.setEnabled(true);
        im.setMode("websocket");
        im.setOutputMode("stream");
        im.setSessionMode("user");
        im.setKnowledgeBaseId(IdWorker.getId());
        im.setBotIdentity("feishu:it-bot");
        im.setCredentials("{}");
        im.setCreatedAt(now);
        im.setUpdatedAt(now);
        imChannelMapper.insertChannel(im);
        assertThat(im.getId()).isPositive();
        assertThat(ImChannelRows.channelRow(im).id()).isEqualTo(IdCodec.format(im.getId()));
        assertThat(ImChannelRows.channelRow(im).knowledgeBaseId())
                .isEqualTo(IdCodec.format(im.getKnowledgeBaseId()));

        // 渠道会话需要真实 session 行（V1 有 FK）；sessionId/imChannelId 均为 bigint
        Session session = new Session();
        session.setTenantId(tenantId);
        session.setTitle("it-channel-session");
        session.setDescription("");
        session.setUserId("it-user");
        session.setCreatedAt(now);
        session.setUpdatedAt(now);
        sessionMapper.insert(session);
        assertThat(session.getId()).isPositive();

        ChannelSessionEntity mapping = new ChannelSessionEntity();
        mapping.setId(IdWorker.getId());
        mapping.setPlatform("feishu");
        mapping.setUserId("it-user");
        mapping.setChatId("it-chat");
        mapping.setThreadId("");
        mapping.setSessionId(session.getId());
        mapping.setTenantId(tenantId);
        mapping.setAgentId("builtin-quick-answer");
        mapping.setImChannelId(im.getId());
        mapping.setStatus("active");
        mapping.setMetadata("{}");
        channelSessionMapper.insert(mapping, now);
        assertThat(mapping.getId()).isPositive();
        ChannelSessionEntity readMapping = channelSessionMapper.findBySessionId(session.getId());
        assertThat(readMapping).isNotNull();
        assertThat(readMapping.getSessionId()).isEqualTo(session.getId());
        assertThat(readMapping.getImChannelId()).isEqualTo(im.getId());

        // 数据源 + 同步日志：id / data_source_id / knowledge_base_id 均为 bigint
        DataSource ds = new DataSource();
        ds.setTenantId(tenantId);
        ds.setKnowledgeBaseId(IdWorker.getId());
        ds.setName("it-ds");
        ds.setType("rss");
        ds.setCreatedAt(now);
        ds.setUpdatedAt(now);
        dataSourceMapper.insert(ds);
        assertThat(ds.getId()).isPositive();

        SyncLog log = new SyncLog();
        log.setDataSourceId(ds.getId());
        log.setTenantId(tenantId);
        log.setStatus("running");
        log.setStartedAt(now);
        log.setCreatedAt(now);
        log.setUpdatedAt(now);
        syncLogMapper.insert(log);
        assertThat(log.getId()).isPositive();

        SyncLog readLog = syncLogMapper.selectByIdOrNull(log.getId());
        assertThat(readLog).isNotNull();
        assertThat(readLog.getDataSourceId()).isEqualTo(ds.getId());
        assertThat(SyncLogResponse.from(readLog).id()).isEqualTo(IdCodec.format(log.getId()));
        assertThat(SyncLogResponse.from(readLog).dataSourceId())
                .isEqualTo(IdCodec.format(ds.getId()));

        DataSource readDs = dataSourceMapper.selectByIdOrNull(ds.getId());
        assertThat(readDs).isNotNull();
        assertThat(DataSourceResponse.from(readDs).getId()).isEqualTo(IdCodec.format(ds.getId()));
        assertThat(DataSourceResponse.from(readDs).getKnowledgeBaseId())
                .isEqualTo(IdCodec.format(ds.getKnowledgeBaseId()));
    }
}
