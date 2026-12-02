<!-- 由 scripts/gen-arch-index.py 生成；不要手改。 -->
# 包索引

422 份 `package-info.java` 的首句摘要，按模块分组。找代码时先按模块，再按包名。

| 模块 | 包 | 职责 |
|---|---|---|
| `:backend` | `com.ragagent` | com · ragagent：RagAgentApplication。 |
| `:backend` | `com.ragagent.agentengine` | Agent 引擎模块入口（根包）只保留 AgentEngineFactoryImpl 装配入口。 |
| `:backend` | `com.ragagent.agentengine.api` | Agent 引擎的对外契约：执行请求/句柄/工厂、工具能力、技能目录、预算与流式信号。 |
| `:backend` | `com.ragagent.agentengine.budget` | token 预算与上下文占用：TokenEstimator（估算）、AgentBudgetPolicy （迭代/补全/预留/usage 基线）、ContextBudget（工具结果裁剪兜底）、 Con |
| `:backend` | `com.ragagent.agentengine.compaction` | 上下文压缩：Compactor、溢出判定、截断点选择与压缩结果/原因类型。 |
| `:backend` | `com.ragagent.agentengine.consts` | Agent 运行常量与无状态判定（迭代/重试上限、超时、瞬态错误识别、窗口预留）。 |
| `:backend` | `com.ragagent.agentengine.context` | 会话上下文纯装配：runtime_context / must_use 块、历史检索结果脱敏与时间渲染。 |
| `:backend` | `com.ragagent.agentengine.json` | Agent 面契约载荷的 Jackson 装配（mixin 与注册表）。 |
| `:backend` | `com.ragagent.agentengine.prompt` | agent 提示词模板、段表与接地指引（AgentPrompts/AgentPromptSections/ AgentPromptTemplates/GroundingPrompt）。 |
| `:backend` | `com.ragagent.agentengine.react` | ReAct 运行面：主循环、Think/Act/Observe/Finalize 阶段、流泵、工具分发与运行状态/事件发布。 |
| `:backend` | `com.ragagent.agentengine.skill` | 指令型技能：Skill/SkillFrontmatter 解析、DbSkillSource 装配与三级披露管理器。 |
| `:backend` | `com.ragagent.agentengine.spi` | Agent 引擎反向端口：由 app／外部实现的只读技能目录与 MCP 工具会话。 |
| `:backend` | `com.ragagent.agentengine.tool` | Agent 工具框架：契约/基类、schema、注册表、校验、执行上下文与预算、输出持久化、 通用单件工具；runtime/ 放 JSON 修复/消息净化/think 切分/ID 归一化等运行时修正。 |
| `:backend` | `com.ragagent.agentengine.tool.runtime` | 工具运行时横切件（不放具体工具）：ToolResultPersist（工具结果的客户端 / 存储投影）、 MessageSanitizer 与 ThinkBlocks / ThinkStreamSpl |
| `:backend` | `com.ragagent.agentmanagement` | 智能体管理面：内建智能体注册表与类型预设、自定义智能体 CRUD（custom_agents）、 技能目录、推荐问题流与 agent config jsonb。 |
| `:backend` | `com.ragagent.agentmanagement.adapter` | Agent 管理 · 端口实现：AgentLookupAdapter。 |
| `:backend` | `com.ragagent.agentmanagement.api` | agentmanagement 域的对外契约：错误业务码（AgentManagementCode）与 agent config jsonb 的形状语义（AgentConfigJson——补默认/校验/ |
| `:backend` | `com.ragagent.agentmanagement.assembler` | 领域对象与 HTTP 出入参之间的装配：只做字段搬运与空值处理，不含业务判断。 |
| `:backend` | `com.ragagent.agentmanagement.controller` | 智能体管理面的 HTTP 薄层：智能体 CRUD（com.ragagent.agentmanagement.controller.AgentController） 与技能目录（com.ragagent |
| `:backend` | `com.ragagent.agentmanagement.controller.vo` | 智能体管理模块的 HTTP 出参：只承载传输形状，不参与业务判断。 |
| `:backend` | `com.ragagent.agentmanagement.domain` | 智能体管理实体（@TableName 跟随表名）。 |
| `:backend` | `com.ragagent.agentmanagement.dto` | 智能体管理面的响应装配类型（com.ragagent.agentmanagement.dto.AgentResponses）。 |
| `:backend` | `com.ragagent.agentmanagement.mapper` | 智能体管理面的 MyBatis-Plus 接口与 jsonb 原串 TypeHandler。 |
| `:backend` | `com.ragagent.agentmanagement.repository` | Agent 定义与推荐问题的仓储门面：自定义 Agent 行与跨表取样的只读查询。 |
| `:backend` | `com.ragagent.agentmanagement.service` | 智能体管理用例实现：自定义智能体 CRUD（com.ragagent.agentmanagement.service.CustomAgentService）。 |
| `:backend` | `com.ragagent.agentmanagement.service.builtin` | 内置智能体面（从 agentmanagement.service 切出，对齐方案）： BuiltinAgentRegistry——内置智能体定义、类型与提示词的注册表。 |
| `:backend` | `com.ragagent.agentmanagement.service.config` | 智能体配置面（从 agentmanagement.service 切出）： 占位符（AgentPlaceholders）、类型预设（AgentTypePresets）。 |
| `:backend` | `com.ragagent.agentmanagement.skill` | 技能管理面（app 侧）：skills 表 CRUD、frontmatter 组装与 SkillCatalog 持久化实现。 |
| `:backend` | `com.ragagent.agentmanagement.skill.mapper` | 技能 · 映射：SkillMapper。 |
| `:backend` | `com.ragagent.agenttools` | Agent 工具实现面：把工具调用翻译为业务域公开用例，并把结果格式化为模型可读输出。 |
| `:backend` | `com.ragagent.agenttools.api` | Agent 工具域对外契约。 |
| `:backend` | `com.ragagent.agenttools.datasource` | agent 数据分析工具族：data_analysis / data_schema 两工具 + DuckDB 生产实现 （AnalysisDuckDbJdbc）与数据分析会话桥（DataAnalysisSessionBridge）。 |
| `:backend` | `com.ragagent.agenttools.knowledge` | agent 知识检索工具族：knowledge_search / grep_chunks / list_knowledge_chunks / query_knowledge_graph / get_d |
| `:backend` | `com.ragagent.agenttools.sql` | agent SQL 工具族：database_query 工具与手写 SQL 安全守卫（SqlGuard + tokenizer / 深检查 / 注入分析协作者）。 |
| `:backend` | `com.ragagent.agenttools.web` | agent 网页工具族：web_search / web_fetch 两件。 |
| `:backend` | `com.ragagent.agenttools.wiki` | agent wiki 工具族：页面工具十件（读/写/改名/替换/删除/搜索/索引概览/读源文档/标记与更新 issue）+ 内容重写与路由解析（WikiContentRewrite / WikiRou |
| `:backend` | `com.ragagent.audit` | 审计日志域：审计条目的写入、查询与保留期清理。 |
| `:backend` | `com.ragagent.audit.adapter` | 审计 · 端口实现：AuditWriteAdapter。 |
| `:backend` | `com.ragagent.audit.api` | audit 域对外契约。 |
| `:backend` | `com.ragagent.audit.assembler` | 领域对象与 HTTP 出入参之间的装配：只做字段搬运与空值处理，不含业务判断。 |
| `:backend` | `com.ragagent.audit.controller` | 审计 · HTTP 层：AuditLogController。 |
| `:backend` | `com.ragagent.audit.controller.vo` | 审计模块的 HTTP 出参：只承载传输形状，不参与业务判断。 |
| `:backend` | `com.ragagent.audit.domain` | 审计 · 领域模型：AuditLog。 |
| `:backend` | `com.ragagent.audit.dto` | 审计 · 数据传输：AuditLogListResponse / AuditLogQuery。 |
| `:backend` | `com.ragagent.audit.mapper` | 审计 · 映射：AuditLogRepository / AuditLogMapper。 |
| `:backend` | `com.ragagent.audit.repository` | 审计日志仓储门面：对 audit.mapper.AuditLogMapper 的查询与写入封装。 |
| `:backend` | `com.ragagent.audit.service` | 审计 · 服务：AuditLogService / RbacDeniedAuditorRegistrar / WikiActivityAuditRecorder…。 |
| `:backend` | `com.ragagent.auth` | 认证与租户控制面：登录/OIDC/令牌、用户与租户目录、RBAC 与会话身份。 |
| `:backend` | `com.ragagent.auth.adapter` | 认证 · 端口实现：UserLookupAdapter（contract.auth.UserLookupPort）、 AdminUserAdapter、TenantStorageQuotaAdapter。 |
| `:backend` | `com.ragagent.auth.api` | 认证 · 域内视图：com.ragagent.auth.api.AuthUserErrors（认证错误码与文案）。 |
| `:backend` | `com.ragagent.auth.apikey` | API 密钥子域（auth 之下，机器调用凭据面）：租户级 API Key 的签发、校验与访问控制。 |
| `:backend` | `com.ragagent.auth.apikey.controller` | apikey · HTTP 层：TenantAPIKeyController。 |
| `:backend` | `com.ragagent.auth.apikey.controller.filter` | API Key 过滤器面（由 auth.apikey.filter 迁入 apikey.controller.filter，对齐方案）： 鉴权通道与网关拦截、路由授权与策略、范围清理与文件服务豁免、主体拒绝（9 类）。 |
| `:backend` | `com.ragagent.auth.apikey.domain` | apikey · 领域模型：APIKeyStringListTypeHandler / APIKeyRawJsonbTypeHandler / TenantAPIKeyProjections…。 |
| `:backend` | `com.ragagent.auth.apikey.dto` | 租户 API Key · 传输形状：请求体与实体到响应的投影。 |
| `:backend` | `com.ragagent.auth.apikey.mapper` | apikey · 映射：TenantAPIKeyMapper。 |
| `:backend` | `com.ragagent.auth.apikey.repository` | API Key 仓储门面：对 auth.apikey.mapper 的读写封装与不存在异常转换。 |
| `:backend` | `com.ragagent.auth.apikey.service` | apikey · 服务：TenantAPIKeyService / ApiKeyAdminAdapter / TenantAPIKeyBootstrap…。 |
| `:backend` | `com.ragagent.auth.assembler` | 领域对象与 HTTP 出入参之间的装配：只做字段搬运与空值处理，不含业务判断。 |
| `:backend` | `com.ragagent.auth.config` | 认证 · 配置：JwtProperties。 |
| `:backend` | `com.ragagent.auth.controller` | auth 域控制器的 HTTP 端点与协作类。 |
| `:backend` | `com.ragagent.auth.controller.account` | 账户/登录/会话控制器：注册、登录、OIDC、会话刷新。 |
| `:backend` | `com.ragagent.auth.controller.filter` | 认证过滤器面（由 auth.filter 迁入 controller.filter，对齐方案）： AuthFilter（请求鉴权入口）与 WsAuthService（WebSocket 握手鉴权）。 |
| `:backend` | `com.ragagent.auth.controller.tenant` | 租户管理控制器：成员、邀请、目录、KV、开放接口与 API 主体。 |
| `:backend` | `com.ragagent.auth.controller.vo` | 认证与租户模块的 HTTP 出参：只承载传输形状，不参与业务判断。 |
| `:backend` | `com.ragagent.auth.domain` | 认证 · 领域模型：TenantConfigRedaction / TenantInvitation / TenantMember…。 |
| `:backend` | `com.ragagent.auth.dto` | 认证 · 数据传输：UpdatePreferencesRequest / TenantInvitationResponse / InvitationLookupResponse…。 |
| `:backend` | `com.ragagent.auth.dto.account` | 账户/认证 DTO。 |
| `:backend` | `com.ragagent.auth.dto.tenant` | 租户管理 DTO。 |
| `:backend` | `com.ragagent.auth.mapper` | 认证 · 映射：TenantInvitationMapper / TenantMemberMapper / AuthTokenMapper…。 |
| `:backend` | `com.ragagent.auth.repository` | 认证域仓储门面：会话令牌的查询、签发落库与吊销。 |
| `:backend` | `com.ragagent.auth.service` | 认证 · 服务：TenantInvitationService / TenantMemberService / TenantService…； |
| `:backend` | `com.ragagent.auth.service.account` | 账户服务：登录认证、JWT/OIDC、用户注册与会话。 |
| `:backend` | `com.ragagent.auth.service.prompt` | 提示词目录服务：模板目录读取。 |
| `:backend` | `com.ragagent.auth.service.tenant` | 租户服务：成员、邀请、配置与租户管理。 |
| `:backend` | `com.ragagent.auth.system` | 系统设置与管理员面：系统设置读写（/api/v1/system）与管理员操作 （/api/v1/system/admin）。 |
| `:backend` | `com.ragagent.auth.system.controller` | 系统 · HTTP 层：SystemAdminController / SystemController。 |
| `:backend` | `com.ragagent.auth.system.domain` | 系统 · 领域模型：SystemSetting。 |
| `:backend` | `com.ragagent.auth.system.dto` | 系统管理 · 传输形状：系统设置响应视图。 |
| `:backend` | `com.ragagent.auth.system.mapper` | 系统 · 映射：SystemSettingMapper。 |
| `:backend` | `com.ragagent.auth.system.repository` | 系统设置仓储门面：全量读取、按键读写与删除。 |
| `:backend` | `com.ragagent.auth.system.service` | 系统 · 服务：SystemAdminUserService / SystemSettingService / SystemInfoService…。 |
| `:backend` | `com.ragagent.auth.task` | 启动期/迁移任务。 |
| `:backend` | `com.ragagent.channel` | 种类：集成适配 入口：渠道回调适配与挂件会话端口（channel. |
| `:backend` | `com.ragagent.channel.api` | embedchannel 域对外契约。 |
| `:backend` | `com.ragagent.channel.assembler` | 领域对象与 HTTP 出入参之间的装配：只做字段搬运与空值处理，不含业务判断。 |
| `:backend` | `com.ragagent.channel.callback` | IM · 平台回调处理：渠道校验、适配器验签/解析与 ACK 直写。 |
| `:backend` | `com.ragagent.channel.config` | 渠道装配：嵌入渠道运行时 wiring。 |
| `:backend` | `com.ragagent.channel.connector` | IM 渠道连接器：钉钉/飞书/企微/微信/Slack/Telegram 等厂商协议客户端与适配器。 |
| `:backend` | `com.ragagent.channel.connector.dingtalk` | 渠道 · dingtalk：DingtalkAdapter / DingtalkAdapterFactory / DingtalkStreamClient。 |
| `:backend` | `com.ragagent.channel.connector.feishu` | 渠道 · feishu：FeishuAdapter / FeishuLongConnClient / FeishuAdapterFactory…。 |
| `:backend` | `com.ragagent.channel.connector.mattermost` | 渠道 · mattermost：MattermostAdapter / MattermostAdapterFactory / MattermostClient。 |
| `:backend` | `com.ragagent.channel.connector.qqbot` | 渠道 · qqbot：QqBotAdapter / QqBotAdapterFactory / QqBotGatewayClient…。 |
| `:backend` | `com.ragagent.channel.connector.slack` | 渠道 · slack：SlackAdapter / SlackSocketModeClient / SlackAdapterFactory。 |
| `:backend` | `com.ragagent.channel.connector.telegram` | 渠道 · telegram：TelegramAdapter / TelegramLongPollingClient / TelegramAdapterFactory。 |
| `:backend` | `com.ragagent.channel.connector.wechat` | 渠道 · wechat：WechatQRCodeService / WechatAdapter / WechatAdapterFactory…。 |
| `:backend` | `com.ragagent.channel.connector.wecom` | 渠道 · wecom：WecomWebhookAdapter / WecomWSAdapter / WecomLongConnClient…。 |
| `:backend` | `com.ragagent.channel.connector.yunzhijia` | 渠道 · yunzhijia：YunzhijiaAdapter / YunzhijiaLongConnClient / YunzhijiaAdapterFactory…。 |
| `:backend` | `com.ragagent.channel.controller` | IM · HTTP 层：ImCallbackController / ImChannelController。 |
| `:backend` | `com.ragagent.channel.controller.filter` | 渠道域过滤器：挂件令牌交换与 API-Key 作用域清理（EmbedAuthFilter）。 |
| `:backend` | `com.ragagent.channel.controller.vo` | 渠道模块的 HTTP 出参：只承载传输形状，不参与业务判断。 |
| `:backend` | `com.ragagent.channel.domain` | IM · 领域模型：ChannelSessionEntity / ImChannelEntity。 |
| `:backend` | `com.ragagent.channel.dto` | IM · 传输形状：渠道响应行。 |
| `:backend` | `com.ragagent.channel.mapper` | IM · 映射：ChannelSessionMapper / ImChannelMapper。 |
| `:backend` | `com.ragagent.channel.repository` | IM 仓储门面：渠道配置行与渠道会话映射的读写。 |
| `:backend` | `com.ragagent.channel.runtime` | IM · 运行时：AdapterInterfaces / FeishuWecomCrypt / SlackAdapterCore…。 |
| `:backend` | `com.ragagent.channel.service` | IM · 服务：ImChannelService / ImAttachmentPreparer / ImKnowledgeBridge…。 |
| `:backend` | `com.ragagent.channel.service.embed` | 嵌入渠道服务：渠道生命周期、密钥编解码与 SSO 密钥管理。 |
| `:backend` | `com.ragagent.channel.service.im` | IM 渠道服务：入站守卫、会话/附件解析、流式管线、QA 执行与轮次编排。 |
| `:backend` | `com.ragagent.channel.support` | Embed · 支撑类型：错误、令牌与限流。 |
| `:backend` | `com.ragagent.config` | Spring 装配层：Web/MyBatis/检索引擎/会话/IM 等的 Bean 定义与 @ConfigurationProperties 属性绑定， 不含业务逻辑。 |
| `:backend` | `com.ragagent.config.api` | config 装配面的对外契约：错误业务码（模块 004，与 system 共用）。 |
| `:backend` | `com.ragagent.config.json` | 业务域面载荷的 Jackson 装配（mixin 与注册表）。 |
| `:backend` | `com.ragagent.config.route` | 统一路由策略面：角色下限矩阵（RbacRoutePolicies）与 API-Key 策略表 （APIKeyRoutePolicies）集中到本包，经 RoutePolicyWiring 灌进 Rou |
| `:backend` | `com.ragagent.customer` | C 端客户域：全局身份（passport）与租户内客户档案（customer）。 |
| `:backend` | `com.ragagent.customer.adapter` | C 端客户域 · 适配器：契约端口的实现装配。 |
| `:backend` | `com.ragagent.customer.api` | C 端客户域 · 对外契约：其他域只依赖本包（跨能力种类只允许 api/dto）。 |
| `:backend` | `com.ragagent.customer.controller` | C 端客户域 · HTTP 管理面：客户列表 / 详情 / 启停 / 配额。 |
| `:backend` | `com.ragagent.customer.domain` | C 端客户域 · 领域模型：Passport、Customer。 |
| `:backend` | `com.ragagent.customer.mapper` | C 端客户域 · 仓储：PassportMapper、CustomerMapper。 |
| `:backend` | `com.ragagent.customer.repository` | customer 域的仓储门面：service 层经这里的薄转发访问 mapper，不直连持久层。 |
| `:backend` | `com.ragagent.customer.service` | C 端客户域 · 服务：宿主身份到 customer 档案的归一与落库。 |
| `:backend` | `com.ragagent.datasource` | 数据源连接器域：外部知识源（Notion/Feishu/Yuque/RSS/IMA/GitLab 等）的抓取、游标推进、 同步编排与数据源配置面。 |
| `:backend` | `com.ragagent.datasource.api` | datasource 域的对外契约：错误业务码。 |
| `:backend` | `com.ragagent.datasource.catalog` | 数据源 · 连接器目录：类型元数据与可用连接器清单（不参与持久化）。 |
| `:backend` | `com.ragagent.datasource.config` | 数据源装配：连接器注册表、调度器、任务队列与生命周期 Bean。 |
| `:backend` | `com.ragagent.datasource.connector.feishu.core` | feishu · core：FeishuCursorCodec / FeishuWikiTreeClient / FeishuTransport…。 |
| `:backend` | `com.ragagent.datasource.connector.feishu.drive` | feishu · drive：DriveConnector。 |
| `:backend` | `com.ragagent.datasource.connector.feishu.wiki` | feishu · Wiki：WikiConnector。 |
| `:backend` | `com.ragagent.datasource.connector.gitlab` | 连接器 · gitlab：GitLabConnector / GitLabClient / GitLabConfig…。 |
| `:backend` | `com.ragagent.datasource.connector.ima` | 连接器 · ima：ImaRetryPolicy / ImaConnector / ImaApiTypes…。 |
| `:backend` | `com.ragagent.datasource.connector.notion` | 连接器 · notion：NotionPaginatedResponse / NotionDatabaseInfo / NotionDateMention…。 |
| `:backend` | `com.ragagent.datasource.connector.rss` | 连接器 · rss：UnavailableArticleExtractor / ArticleExtractor / JdkXmlFeedParser…。 |
| `:backend` | `com.ragagent.datasource.connector.yuque` | 连接器 · yuque：YuqueRetryPolicy / YuqueConnector / YuqueApiTypes…。 |
| `:backend` | `com.ragagent.datasource.controller` | 数据源 · HTTP 层：DataSourceCredentialsController / DataSourceController。 |
| `:backend` | `com.ragagent.datasource.domain` | 数据源 · 领域模型：DataSource / DataSourceConfig / FetchedItem / 调度端口与 JSON 序列化辅助。 |
| `:backend` | `com.ragagent.datasource.domain.connector` | 连接器契约面（方案 的 domain.connector/）：连接器 SPI（Connector / StreamingConnector）、流式回调（StreamHandler）、目录与注册表 （C |
| `:backend` | `com.ragagent.datasource.domain.support` | 数据源 · 领域共享底座：领域异常与 JSON map 序列化器（root 与 sync 之外的叶子包）。 |
| `:backend` | `com.ragagent.datasource.domain.sync` | 数据源 · 同步领域类型：同步载荷、游标、结果、日志、条目错误与任务队列/处理器端口。 |
| `:backend` | `com.ragagent.datasource.dto` | 数据源 · 数据传输：DatasourceCredentialFieldMetadata / DatasourceCredentialsResponse / DataSourceConfigDto…。 |
| `:backend` | `com.ragagent.datasource.mapper` | 数据源 · 映射：DataSourceRepository / SyncLogRepository / DataSourceMapper…。 |
| `:backend` | `com.ragagent.datasource.repository` | 数据源与同步日志仓储门面：对 datasource.mapper 的读写封装。 |
| `:backend` | `com.ragagent.datasource.service` | 数据源 · 服务：DataSourceService / KnowledgeTagAutoTagProvider / 知识桥等非同步协作面。 |
| `:backend` | `com.ragagent.datasource.service.sync` | 数据源同步执行面：任务执行（DataSourceSyncExecutor）、结果落库 （DataSourceSyncResultService）、审计写入（DataSourceSyncAuditWriter）、 发起人解析与条目写入。 |
| `:backend` | `com.ragagent.datasource.task` | 同步任务面：任务队列的 InProcess/Redis 双实现、调度器与入队异常。 |
| `:backend` | `com.ragagent.favorite` | 收藏域：用户对资源的收藏闭环（controller/service/mapper/domain 各一，最小完整域）。 |
| `:backend` | `com.ragagent.favorite.api` | favorite 域的对外契约：错误业务码。 |
| `:backend` | `com.ragagent.favorite.assembler` | 领域对象与 HTTP 出入参之间的装配：只做字段搬运与空值处理，不含业务判断。 |
| `:backend` | `com.ragagent.favorite.controller` | 收藏 · HTTP 层：UserFavoriteController。 |
| `:backend` | `com.ragagent.favorite.controller.vo` | 收藏模块的 HTTP 出参：只承载传输形状，不参与业务判断。 |
| `:backend` | `com.ragagent.favorite.domain` | 收藏 · 领域模型：UserResourceFavorite。 |
| `:backend` | `com.ragagent.favorite.dto` | 收藏 · 传输形状：用户资源收藏的响应视图。 |
| `:backend` | `com.ragagent.favorite.mapper` | 收藏 · 映射：UserResourceFavoriteMapper。 |
| `:backend` | `com.ragagent.favorite.repository` | 收藏仓储门面：四键复合主键的查询、插入与删除。 |
| `:backend` | `com.ragagent.favorite.service` | 收藏 · 服务：UserResourceFavoriteService。 |
| `:backend` | `com.ragagent.framework` | 平台面（platform，阶段 6 起逐步收纳）：框架适配、可靠执行与通用技术能力。 |
| `:backend` | `com.ragagent.framework.concurrent` | 平台并发原语：进程内 in-flight 去重（SingleFlight）等与业务无关的并发工具。 |
| `:backend` | `com.ragagent.framework.config` | 平台配置面：部署属性与环境查找面。 |
| `:backend` | `com.ragagent.framework.error` | 契约 · 错误：ErrorCode / BizException / AppError。 |
| `:backend` | `com.ragagent.framework.event` | 契约 · 事件：EventBusInterface / EventBusFactory / EventHandler…。 |
| `:backend` | `com.ragagent.framework.eventbus` | 进程内事件总线的实现面（每轮 QA/Agent 运行的局部订阅-发射机制）： EventBus（本体）、EventMiddleware（日志/计时/panic 恢复）、 EventIds（帧 id 生 |
| `:backend` | `com.ragagent.framework.http` | 平台 HTTP 面：SSRF 策略下的安全抓取工具，以及全进程共享的裸 HTTP 传输层 （com.ragagent.framework.http.LlmTransport：连接级 SSRF 校验 + |
| `:backend` | `com.ragagent.framework.json` | 契约 · JSON：ByteKeyOrder / JsonValues / ZeroTimes。 |
| `:backend` | `com.ragagent.framework.jsonbind` | JSON 绑定：Jackson 的 mapper 工厂、契约 mixin 注册表与各模块贡献的模块 SPI。 |
| `:backend` | `com.ragagent.framework.pagination` | 分页契约：统一的 com.ragagent.framework.pagination.PageResult。 |
| `:backend` | `com.ragagent.framework.persistence` | 平台持久化面：MyBatis 拦截器（全表写守卫 / 租户过滤）、分页请求、JSONB / 时间类型处理器、方言与 LIKE 转义。 |
| `:backend` | `com.ragagent.framework.redis` | 平台 · Redis：SpringRedisPubSub / RedisPubSub。 |
| `:backend` | `com.ragagent.framework.security` | 平台安全面：加密（AES）、SSRF 守卫/白名单、输入与日志净化、IP 分类、用户名查找。 |
| `:backend` | `com.ragagent.framework.storage.config` | 存储启动期环境快照与上传上限：framework 侧消费（llm 图片解析兜底、URL 抓取限额）与 app 侧装配共用。 |
| `:backend` | `com.ragagent.framework.stream` | 共享流类型（会话/控制器与模型运行时共用）：流管理器、流事件批次、跨进程回放载荷。 |
| `:backend` | `com.ragagent.framework.task` | 平台任务面：Redis 任务队列核心（RedisTaskQueueCore）、 Redis 重试执行循环（RedisRetryingTaskQueue）、进程内执行队列 （InProcessTaskQ |
| `:backend` | `com.ragagent.framework.tenant` | 多租户与访问控制（基础设施）：请求级租户上下文（TenantContext 及其跨线程作用域）、租户角色、租户配置读取面、API Key 作用域。 |
| `:backend` | `com.ragagent.framework.text` | 平台文本与标记卫生面（原 text + html 两包合并）：契约文本原语、繁简转换、 请求语言解析、HTML→Markdown 转换、实体表与转义、路径/文件名/无效字符清洗、 退化检测与码点序比较。 |
| `:backend` | `com.ragagent.framework.tracing` | 观测技术面：Langfuse/OTLP 适配与 trace 载体注入。 |
| `:backend` | `com.ragagent.framework.tracing.langfuse` | 平台追踪面（Langfuse OTel 适配； |
| `:backend` | `com.ragagent.framework.web` | 平台 Web 面：统一响应外壳、JSON 映射、分页/字段参数、请求 ID 过滤器、非空体/RBAC 拦截器、序列化器，与 SSE 出口四件（SseSink/EmitterSseSink/SseEndpoints/SseContract）。 |
| `:backend` | `com.ragagent.framework.web.error` | 平台错误面：`BizException` 家族（含 `GuardForbiddenException`、`PlainErrorException`）、统一响应外壳的错误分派与全局异常处理器。 |
| `:backend` | `com.ragagent.framework.web.health` | 平台健康检查面。 |
| `:backend` | `com.ragagent.initialization` | 初始化与能力自检域：/api/v1/initialization/* 的初始化配置、未保存模型的 连通性预检、文本抽取试验与语音识别（ASR）。 |
| `:backend` | `com.ragagent.initialization.api` | initialization 域的对外契约：错误业务码（模块 004，与 system 共用）。 |
| `:backend` | `com.ragagent.initialization.controller` | initialization 的 @RestController 薄层：端点注解与委托，逻辑在 service 协作者 （com.ragagent.initialization.controller. |
| `:backend` | `com.ragagent.initialization.dto` | initialization 的模型视图投影（com.ragagent.initialization.dto.ModelViews）。 |
| `:backend` | `com.ragagent.initialization.service` | initialization 用例实现：初始化配置（com.ragagent.initialization.service.InitializationConfigService）、 模型连通性测试、 |
| `:backend` | `com.ragagent.knowledge` | 知识库域：知识的存储、处理管线与检索面。 |
| `:backend` | `com.ragagent.knowledge.adapter` | 知识库 · 端口实现（11 个）：ChunkPort / KnowledgeCatalog / KnowledgeBaseCatalog / KnowledgeBaseLookup / Knowled |
| `:backend` | `com.ragagent.knowledge.api` | knowledge 域对外契约。 |
| `:backend` | `com.ragagent.knowledge.api.catalog` | 知识目录复合端口及其能力分面。 |
| `:backend` | `com.ragagent.knowledge.api.chunk` | chunk 视图、载荷与读取端口。 |
| `:backend` | `com.ragagent.knowledge.api.config` | 知识库配置形状（入库 / 解析 / 存储 / VLM 的 jsonb 配置列）。 |
| `:backend` | `com.ragagent.knowledge.api.error` | 知识域错误载荷。 |
| `:backend` | `com.ragagent.knowledge.api.faq` | FAQ 条目在 chunks.metadata（jsonb）中的结构与其 Jackson 读写（映射面）。 |
| `:backend` | `com.ragagent.knowledge.api.image` | 图片处理契约：图片信息匹配/富化、引用重写与 wiki 图片标记。 |
| `:backend` | `com.ragagent.knowledge.api.kb` | 知识库视图、批量取与行投影。 |
| `:backend` | `com.ragagent.knowledge.api.parser` | 解析引擎契约：解析规则与 DocReader 解析端口。 |
| `:backend` | `com.ragagent.knowledge.api.projection` | 实体 → 视图的投影助手。 |
| `:backend` | `com.ragagent.knowledge.api.prompt` | 提示词契约：抽取提示词与提示词指令渲染。 |
| `:backend` | `com.ragagent.knowledge.api.text` | 文本工具契约：Unicode 码点截断与分词器。 |
| `:backend` | `com.ragagent.knowledge.api.wiki` | wiki 词汇（页面、抽取项、语言）。 |
| `:backend` | `com.ragagent.knowledge.assembler` | 领域对象与 HTTP 出入参之间的装配：只做字段搬运与空值处理，不含业务判断。 |
| `:backend` | `com.ragagent.knowledge.chunker` | 知识库 · 分块：HeuristicSplitter / DocumentProfiler / HeadingHierarchy…。 |
| `:backend` | `com.ragagent.knowledge.client` | 知识库出站客户端：DocReaderClient（文档解析服务）。 |
| `:backend` | `com.ragagent.knowledge.config` | 知识库 · 配置与装配：属性绑定（Housekeeping/BatchEmbed/DocReader/Ocr）与 处理链路/Redis 任务队列的 wiring。 |
| `:backend` | `com.ragagent.knowledge.controller` | 知识库 HTTP 面：薄绑定层（@Valid DTO → service → 裸资源视图），线格式 camelCase、无信封； 无手搓解析与信封拼装。 |
| `:backend` | `com.ragagent.knowledge.controller.vo` | FAQ 模块的 HTTP 出入参：只承载传输形状，不参与业务判断。 |
| `:backend` | `com.ragagent.knowledge.domain` | 知识库持久化实体与 JSON 结构（MyBatis-Plus 注解 + Jackson 序列化注解）。 |
| `:backend` | `com.ragagent.knowledge.domain.access` | 知识库访问守卫：KnowledgeRouteGuards（路由级租户/成员校验）+ KnowledgeAccessGuard（知识库读写权限）+ ChunkAccessGuard（chunk 写守卫） |
| `:backend` | `com.ragagent.knowledge.domain.ingest` | 知识 · 入库状态：5 个 canonical 阶段（IngestStage）与一次尝试的内存态 （IngestJob）。 |
| `:backend` | `com.ragagent.knowledge.domain.span` | 处理轨迹（span）的纯值对象 SpanRef/AttemptHandle 与记录契约 SpanRecorder。 |
| `:backend` | `com.ragagent.knowledge.dto` | 知识库域的**请求/响应载荷**（HTTP 面 DTO，无逻辑）。 |
| `:backend` | `com.ragagent.knowledge.dto.chunk` | chunk 面载荷：chunk 读写与修订、重解析、内容预览（Chunk* / *Reparse* / Preview*）。 |
| `:backend` | `com.ragagent.knowledge.dto.doc` | 文档（Knowledge）面载荷：列表/详情/搜索/移动与文件夹、重新索引、清空内容、最后导入状态。 |
| `:backend` | `com.ragagent.knowledge.dto.faq` | FAQ 面载荷：条目/导入/搜索/合并（Faq*）与生成问题（*GeneratedQuestion*、AddSimilarQuestions*）。 |
| `:backend` | `com.ragagent.knowledge.dto.kb` | 知识库本体载荷：增删改查/复制/副本，以及它的配置视图（ASR / VLM / 分块 / 索引策略 / 解析引擎规则）。 |
| `:backend` | `com.ragagent.knowledge.dto.tag` | 标签面载荷：标签增删改查分页，以及知识库标签批量绑定与统计。 |
| `:backend` | `com.ragagent.knowledge.index` | 索引面：知识条目与向量/检索引擎的绑定、写入与回收适配。 |
| `:backend` | `com.ragagent.knowledge.mapper` | MyBatis-Plus mapper 接口层：每张表一个 *Mapper，只声明 SQL/条件构造， 不承载业务规则。 |
| `:backend` | `com.ragagent.knowledge.recovery` | 知识侧启动恢复：重启后把卡在 pending/processing/finalizing/deleting 的解析行复位为 failed 并取消孤儿 span，summary 的 pending/processing 同样复位。 |
| `:backend` | `com.ragagent.knowledge.repository` | 仓储门面层：把 mapper 的原子操作组合成领域可用的读写契约，并集中承载 软删三面孔、全字段 UPDATE、乐观锁冲突与 PG/H2 方言分支。 |
| `:backend` | `com.ragagent.knowledge.runtime` | 知识库运行面：任务观测门面。 |
| `:backend` | `com.ragagent.knowledge.service` | 知识库用例层（顶层残部）。 |
| `:backend` | `com.ragagent.knowledge.service.access` | 知识 · 访问守卫：chunk 路由的 KB/所有权判定。 |
| `:backend` | `com.ragagent.knowledge.service.base` | 知识库（KB）用例面：命令、查询与模型/向量/存储绑定。 |
| `:backend` | `com.ragagent.knowledge.service.chunk` | 分块面：分块的编辑、抽取与读取。 |
| `:backend` | `com.ragagent.knowledge.service.dispatch` | service 侧的任务派发支持：任务运行器、进度存储端口、任务 id 编码与子任务排空。 |
| `:backend` | `com.ragagent.knowledge.service.document` | 文档用例面：文档删除回收，以及创建/查询主路径。 |
| `:backend` | `com.ragagent.knowledge.service.enrichment` | 富化面：处理管线完成后的 LLM 富化——摘要与问题生成。 |
| `:backend` | `com.ragagent.knowledge.service.faq` | FAQ 面：导入受理/执行/校验/批次、条目读写、索引与形态。 |
| `:backend` | `com.ragagent.knowledge.service.image` | 服务 · 图片：ExtractedImageStore。 |
| `:backend` | `com.ragagent.knowledge.service.management` | 知识域文档专项用例面：文件夹、文件、解析、标签、批量、克隆/移动与跨域删除适配。 |
| `:backend` | `com.ragagent.knowledge.service.parser` | 解析引擎目录：本地静态注册表 + docreader 远端发现的合并（ParserEngineCatalog）。 |
| `:backend` | `com.ragagent.knowledge.service.query` | 查询面（从 service 切出，按 命名）：检索与 span 读取。 |
| `:backend` | `com.ragagent.knowledge.storage` | 知识库文件与对象存储：LocalStorageService（本地卷）+ TenantFileStorage（租户感知门面， 知识上传/读取/删除的唯一入口）。 |
| `:backend` | `com.ragagent.knowledge.support` | knowledge 的跨切共享小工具：文件名/下载名规则（KnowledgePaths）、内容摘要、 实体→行视图映射与源类型常量。 |
| `:backend` | `com.ragagent.knowledge.task` | 知识库异步任务：队列与执行两个子包。 |
| `:backend` | `com.ragagent.knowledge.task.ingest` | 知识解析主链路：入库 Pipeline/Worker/状态机/阶段/写入器，以及文本、图片与媒体处理支持。 |
| `:backend` | `com.ragagent.knowledge.task.queue` | 知识任务队列与状态存储：ChunkExtract/QuestionGeneration 队列、进度存储、 FAQ 导入任务存储与任务 id/运行器辅助。 |
| `:backend` | `com.ragagent.knowledge.task.span` | 处理轨迹（span）的技术实现：IngestSpanRecorder（记录与 duration 缓存）、 IngestSpanTree（阶段依赖闭包与级联取消计算）、SpanHeartbeat （ro |
| `:backend` | `com.ragagent.knowledge.wiki` | wiki 域：知识库内联百科（页面/修订/文件夹树/链接图/摄取管线）。 |
| `:backend` | `com.ragagent.knowledge.wiki.adapter` | Wiki · 端口实现：WikiPageAdapter。 |
| `:backend` | `com.ragagent.knowledge.wiki.api` | Wiki 域对外契约。 |
| `:backend` | `com.ragagent.knowledge.wiki.controller` | wiki 的 @RestController:页面 CRUD/修订/文件夹/索引/图谱/统计/问题端点(raw-JSON 对齐形态,契约换锚时整体重写为 DTO)。 |
| `:backend` | `com.ragagent.knowledge.wiki.domain` | wiki 域留存面（拆簇后）：WikiConfig / WikiConstants / WikiException / WikiExtractionGranularity / WikiSourceRe |
| `:backend` | `com.ragagent.knowledge.wiki.domain.folder` | wiki 文件夹面（拆自 wiki.domain，对齐方案）：WikiFolder 与其创建/更新/列表请求-响应、冲突与"非空""不存在"异常。 |
| `:backend` | `com.ragagent.knowledge.wiki.domain.graph` | wiki 链接图面（拆自 wiki.domain）：WikiGraph（页面入链/出链视图）。 |
| `:backend` | `com.ragagent.knowledge.wiki.domain.index` | wiki 索引面（拆自 wiki.domain）：WikiIndex / WikiIndexEntry（目录树条目）与 WikiCategoryPaths（分类路径规范化）。 |
| `:backend` | `com.ragagent.knowledge.wiki.domain.ingest` | ingest 领域形状与跨层端口：任务载荷（WikiIngestTask / WikiIngestPayload）、 finalize 变更行、超时常量，以及队列侧需要的槽位收尾端口。 |
| `:backend` | `com.ragagent.knowledge.wiki.domain.issue` | wiki 巡检问题面（拆自 wiki.domain）：WikiLintIssue / WikiLintReport（lint 单条问题与汇总报告）。 |
| `:backend` | `com.ragagent.knowledge.wiki.domain.page` | wiki 页面面（拆自 wiki.domain）：WikiPage 与页面修订、列表/移动/回滚/裁剪请求-响应、冲突与"不存在"异常，以及页面统计 WikiStats。 |
| `:backend` | `com.ragagent.knowledge.wiki.dto` | Wiki 模块请求/响应 DTO（不依赖 domain 实体）。 |
| `:backend` | `com.ragagent.knowledge.wiki.mapper` | wiki 的 MyBatis-Plus 接口（@MapperScan 扫描范围内）。 |
| `:backend` | `com.ragagent.knowledge.wiki.prompt` | wiki 的提示词模板目录与渲染支撑。 |
| `:backend` | `com.ragagent.knowledge.wiki.repository` | 仓储门面层：把 mapper 的原子操作组合成页面/文件夹级的读写契约，并集中承载软删、 版本冲突与 PG 方言分支。 |
| `:backend` | `com.ragagent.knowledge.wiki.repository.ingest` | wiki 摄取的存储与并发协调：任务队列、finalize 锁、身份认领、在途限流、删除墓碑。 |
| `:backend` | `com.ragagent.knowledge.wiki.repository.page` | wiki 页面仓储面：slug 锁的进程内/Redis 实现。 |
| `:backend` | `com.ragagent.knowledge.wiki.service` | wiki 用例层根包：**跨切面端口与 LLM/提示词适配**——分块清洗（ com.ragagent.knowledge.wiki.service.WikiChunkCleaner + 缺省实现）、 |
| `:backend` | `com.ragagent.knowledge.wiki.service.ingest` | wiki 摄取管线：批量/单篇入库的门面与协作者 （com.ragagent.knowledge.wiki.service.ingest.WikiIngestService、 com.ragagent |
| `:backend` | `com.ragagent.knowledge.wiki.service.ingest.graph` | wiki 摄取·链接图面（拆自 wiki.service.ingest，对齐方案 的 service.ingest.graph/）： WikiGraphCalculator——从页面/引用计算链接图（入链、出链、孤儿）。 |
| `:backend` | `com.ragagent.knowledge.wiki.service.ingest.support` | wiki 摄取 · 支撑：批上下文、去重工具与预览等无状态叶子类型 （WikiBatchContext、WikiCleanupScope、WikiIngestPreviews 等）。 |
| `:backend` | `com.ragagent.knowledge.wiki.service.page` | wiki **页面**面：页面服务（接口门面 + 实现）、文件夹/视图支撑、链接与 lint （com.ragagent.knowledge.wiki.service.page.WikiLinkify |
| `:backend` | `com.ragagent.mcp` | MCP 域：Model Context Protocol 的仓内实现——协议、OAuth（含回调与令牌存储）、 服务注册与调用面；对外 /api/v1/mcp-services。 |
| `:backend` | `com.ragagent.mcp.adapter` | MCP · 端口实现：McpToolRegistrationAdapter / McpApprovalAdapter。 |
| `:backend` | `com.ragagent.mcp.api` | 种类：集成适配 入口：MCP 审批与 OAuth 的事件载荷（com.ragagent.mcp.api.ToolApprovalRequiredData 等） 对外契约面：MCP 危险工具审批 / 会 |
| `:backend` | `com.ragagent.mcp.approval` | 工具审批域：审批门（Gate）、待审请求/决议消息、Redis pub/sub 适配与工具策略。 |
| `:backend` | `com.ragagent.mcp.controller` | mcp 域控制器的 HTTP 端点与协作类（2 个协作类）。 |
| `:backend` | `com.ragagent.mcp.domain` | MCP · 领域模型：McpService / McpAuthConfigTypeHandler / McpToolListTypeHandler…。 |
| `:backend` | `com.ragagent.mcp.dto` | MCP · 数据传输：McpToolApprovalPolicyRequest / McpCredentialFieldMetadata / ResolveToolApprovalRequest…。 |
| `:backend` | `com.ragagent.mcp.mapper` | MCP · 映射：McpToolApprovalMapper / McpOAuthClientMapper / McpOAuthTokenMapper…。 |
| `:backend` | `com.ragagent.mcp.oauth` | MCP · OAuth 流程：授权发现、令牌获取/刷新、传输与运行时，以及配置 （OAuthConfig）与「需要授权」异常（OAuthAuthorizationRequiredException）。 |
| `:backend` | `com.ragagent.mcp.oauth.error` | OAuth 异常族与标准错误体：协议错误、需要授权/重新授权、无令牌、状态缺失。 |
| `:backend` | `com.ragagent.mcp.oauth.model` | OAuth 协议模型：授权服务器元数据、发现结果、令牌、授权状态与 PKCE。 |
| `:backend` | `com.ragagent.mcp.oauth.store` | OAuth 存储：令牌仓库与授权状态的端口，以及数据库/Redis 实现。 |
| `:backend` | `com.ragagent.mcp.oauth.wiring` | OAuth 装配：把配置、存储与流程组装成对 MCP 侧暴露的支持面。 |
| `:backend` | `com.ragagent.mcp.protocol` | MCP · 协议：StreamableHttpTransport / ReadResourceResult / ServerCapabilities…。 |
| `:backend` | `com.ragagent.mcp.repository` | MCP · 仓储：McpToolApprovalRepository / McpMetadataRepository / McpOAuthRepository。 |
| `:backend` | `com.ragagent.mcp.service` | MCP · 服务：AgentToolApprovalService / McpToolApprovalService / McpOAuthFlowService…。 |
| `:backend` | `com.ragagent.mcp.tool` | MCP 工具实现族（方案 的 tool/）：把 MCP 服务暴露的工具翻译为 Agent 工具—— 调用（McpCallTool）、发现与目录（McpDiscoverTool / McpCatalog |
| `:backend` | `com.ragagent.memory` | 记忆域：用户长期记忆的抽取、去重与合并、检索与生命周期（租约、墓碑、容量）。 |
| `:backend` | `com.ragagent.memory.adapter` | 记忆 · 端口实现：MemoryPipelineAdapter。 |
| `:backend` | `com.ragagent.memory.api` | 记忆 · 对外入口：MemoryAccess（session 等跨域消费方经此读记忆）。 |
| `:backend` | `com.ragagent.memory.assembler` | 领域对象与 HTTP 出入参之间的装配：只做字段搬运与空值处理，不含业务判断。 |
| `:backend` | `com.ragagent.memory.config` | 记忆 · 配置值：MemorySettings（记忆开关、阈值与策略）。 |
| `:backend` | `com.ragagent.memory.controller` | 记忆 · HTTP 层：MemoryController。 |
| `:backend` | `com.ragagent.memory.controller.vo` | 记忆模块的 HTTP 出参：只承载传输形状，不参与业务判断。 |
| `:backend` | `com.ragagent.memory.domain` | 记忆域实体（留存面）：抽取会话/批次/失败/状态（MemoryExtraction*）、 渲染与投影（MemoryRender / MemoryDocView / MemoryTopicView / |
| `:backend` | `com.ragagent.memory.domain.extraction` | 记忆抽取领域类型：任务、批次、会话、状态与失败。 |
| `:backend` | `com.ragagent.memory.domain.item` | 记忆条目面（拆自 memory.domain，对齐方案 的 domain.item/）： MemoryItem（可检索的条目）、MemoryItemEmbedding（其向量）、 MemoryTombstone（删除墓碑）。 |
| `:backend` | `com.ragagent.memory.domain.scope` | 记忆范围面（拆自 memory.domain，对齐方案 的 domain.scope/）： MemoryScope（作用域）、MemorySettings（开关与阈值）、 MemorySubject 与缺失异常。 |
| `:backend` | `com.ragagent.memory.domain.vector` | 记忆向量检索面（拆自 memory.domain，对齐方案 的 domain.vector/）： MemoryVectors（向量读写）、MemoryVectorQuery（检索请求）、 MemoryVectorHit（命中行）。 |
| `:backend` | `com.ragagent.memory.dto` | 记忆模块对外 HTTP 响应/请求的 DTO。 |
| `:backend` | `com.ragagent.memory.mapper` | 记忆 · 映射：MemoryExtractionSessionMapper / MemoryItemEmbeddingMapper / MemoryDocAffinityMapper…。 |
| `:backend` | `com.ragagent.memory.repository` | 仓储门面层：记忆域的持久化门面与其协作者。 |
| `:backend` | `com.ragagent.memory.runtime` | 长期记忆运行面：langfuse 观测门面、蒸馏队列的进程内/Redis 实现与装配。 |
| `:backend` | `com.ragagent.memory.service` | 记忆 · 服务：MemoryConsolidationService / MemoryExtractionService / MemoryVectorService…。 |
| `:backend` | `com.ragagent.memory.service.extraction` | 记忆抽取：抽取服务、LLM 调用、模型解析与转写读取。 |
| `:backend` | `com.ragagent.memory.service.recall` | 记忆召回：召回服务、选择器、主题解析与结果形状。 |
| `:backend` | `com.ragagent.memory.service.write` | 记忆写入：写管线、写入门、用量写入与作用域判定。 |
| `:backend` | `com.ragagent.memory.support` | 记忆 · 支撑类型：冲突异常等跨层共享但不属于实体的词汇。 |
| `:backend` | `com.ragagent.model` | 模型配置域：模型条目 CRUD、凭据子资源、Ollama 管理与调试面（embedding 原始响应等）。 |
| `:backend` | `com.ragagent.model.adapter` | 模型 · 端口实现：ModelCatalogAdapter。 |
| `:backend` | `com.ragagent.model.api` | model 域的对外契约：错误业务码。 |
| `:backend` | `com.ragagent.model.assembler` | 领域对象与 HTTP 出入参之间的装配：只做字段搬运与空值处理，不含业务判断。 |
| `:backend` | `com.ragagent.model.controller` | 模型 · HTTP 层：ModelCredentialsController / ModelDebugController / ModelController。 |
| `:backend` | `com.ragagent.model.controller.vo` | 模型模块的 HTTP 出参：只承载传输形状，不参与业务判断。 |
| `:backend` | `com.ragagent.model.domain` | 模型 · 领域模型：ModelParametersTypeHandler / Model。 |
| `:backend` | `com.ragagent.model.dto` | 模型 · 数据传输：ModelCredentialFieldMetadata / ModelCredentialsPutRequest / ModelCredentialsResponse…。 |
| `:backend` | `com.ragagent.model.mapper` | 模型 · 映射：ModelUsageMapper / ModelMapper。 |
| `:backend` | `com.ragagent.model.repository` | 模型仓储门面：可见性查询、写入、软删与内置模型对账；另有使用关系只读仓储。 |
| `:backend` | `com.ragagent.model.service` | 模型 · 服务：ModelService / BuiltinModelsReconciler / ModelProviderCatalog…。 |
| `:backend` | `com.ragagent.modelruntime` | 模型运行时：模型调用与 provider 适配、流生命周期与限流。 |
| `:backend` | `com.ragagent.modelruntime.api` | 模型运行时对外契约：聊天/嵌入/重排/VLM/ASR 客户端、模型行视图、运行时端口、 模型上下文（ModelContext/ModelContextFactory/ModelContextStream）。 |
| `:backend` | `com.ragagent.modelruntime.api.prompt` | 提示词缓存指纹契约：稳定前缀哈希与进程内协调 key。 |
| `:backend` | `com.ragagent.modelruntime.api.provider` | 模型服务商元数据契约：厂商名、模型类型、展示名/默认 URL/额外字段。 |
| `:backend` | `com.ragagent.modelruntime.assembly` | 模型运行时装配：ModelRuntimeAssembler 与配置/客户端工厂；不做取数与观测装饰策略。 |
| `:backend` | `com.ragagent.modelruntime.context` | 模型上下文实现：来源/资源句柄表、引用协议、工具结果渲染、MCP 编解码与流式解码。 |
| `:backend` | `com.ragagent.modelruntime.embedding` | 嵌入向量 provider 客户端（库式域，无 HTTP 面）：com.ragagent.modelruntime.embedding.EmbedderFactory 选择器、 EmbeddingHt |
| `:backend` | `com.ragagent.modelruntime.embedding.provider` | 嵌入 provider 的**具体实现**（各家 HTTP 调用与响应解析）：OpenAI / AzureOpenAI / Gemini / Jina / Nvidia / Ollama / Aliy |
| `:backend` | `com.ragagent.modelruntime.extract` | LLM · extract：EntityExtractionAdapter / EntityExtraction。 |
| `:backend` | `com.ragagent.modelruntime.json` | 模型面契约载荷的 Jackson 装配（mixin 与注册表）。 |
| `:backend` | `com.ragagent.modelruntime.limiter` | LLM · limiter：ModelConcurrencyLimiter / BackgroundTaskContext / ConcurrencyGovernor…。 |
| `:backend` | `com.ragagent.modelruntime.ollama` | LLM · ollama：OllamaService / OllamaChatResponse / OllamaChatRequest…。 |
| `:backend` | `com.ragagent.modelruntime.prompt` | 提示词指纹与缓存键计算。 |
| `:backend` | `com.ragagent.modelruntime.provider` | 模型厂商目录与协议实现：注册表/厂商元数据，chat/anthropic/asr/vlm 子包。 |
| `:backend` | `com.ragagent.modelruntime.provider.anthropic` | 模型厂商协议实现：anthropic 能力族的请求/响应与传输适配。 |
| `:backend` | `com.ragagent.modelruntime.provider.asr` | 模型厂商协议实现：asr 能力族的请求/响应与传输适配。 |
| `:backend` | `com.ragagent.modelruntime.provider.chat` | 模型厂商协议实现：chat 能力族的请求/响应与传输适配。 |
| `:backend` | `com.ragagent.modelruntime.provider.chat.common` | chat provider 公共件：适配解析、并发客户端与 thinking 策略。 |
| `:backend` | `com.ragagent.modelruntime.provider.vlm` | 模型厂商协议实现：vlm 能力族的请求/响应与传输适配。 |
| `:backend` | `com.ragagent.modelruntime.rerank` | 重排 provider 客户端（库式域，无 HTTP 面）：RerankerFactory 选择器、RerankHttp/ProviderJson 传输与 RankResult 形态，只做"候选 → 重排分"。 |
| `:backend` | `com.ragagent.modelruntime.rerank.provider` | 重排 provider 的**具体实现**：OpenAI / Jina / Nvidia / Aliyun / Volcengine / Zhipu / Lkeap / 各家 HTTP 调用与响应解析。 |
| `:backend` | `com.ragagent.modelruntime.spi` | 模型运行时 SPI：由外部（app 模型域 / 装配层）实现、引擎反向调用的只读端口。 |
| `:backend` | `com.ragagent.modelruntime.stream` | 模型调用专用的流句柄：QueuedChatStream/SyncChatStream（ChatStream 的队列实现）。 |
| `:backend` | `com.ragagent.modelruntime.tracing` | Langfuse 追踪装饰器：聊天 / 嵌入 / 重排 / VLM 的观测包装。 |
| `:backend` | `com.ragagent.retrieval` | 检索引擎域（库式，无 HTTP 面）：engine/ 驱动与注册，hybrid/ 混合检索编排， spi/ 外部实现端口（store 目录/知识来源/租户设置），api/ 对外契约。 |
| `:backend` | `com.ragagent.retrieval.api` | 检索对外契约：搜索/索引端口、DTO 与配置形状；api.support 放可被 app 依赖的纯文本工具。 |
| `:backend` | `com.ragagent.retrieval.artifact` | 检索 · artifact：ArtifactReferenceRewriter。 |
| `:backend` | `com.ragagent.retrieval.config` | 检索 · 配置：RetrievalEnvLookup。 |
| `:backend` | `com.ragagent.retrieval.engine` | 检索引擎驱动层： EngineRegistry/EngineFactory/RetrieveEngineFactories：注册表与工厂； |
| `:backend` | `com.ragagent.retrieval.engine.doris` | 引擎 · doris：DorisRetrieveRepository / DorisStreamLoadClient / DorisVectorEmbedding…。 |
| `:backend` | `com.ragagent.retrieval.engine.elasticsearch` | 引擎 · elasticsearch：ElasticsearchV8RetrieveRepository / ElasticsearchV8SearchClient / ElasticsearchV8IndexWriter…。 |
| `:backend` | `com.ragagent.retrieval.engine.milvus` | 引擎 · milvus：MilvusRetrieveRepository / MilvusVectorEmbedding / MilvusRestClient…。 |
| `:backend` | `com.ragagent.retrieval.engine.opensearch` | 引擎 · opensearch：OpenSearchRetrieveRepository / OpenSearchSearchOps / OpenSearchWriteOps…。 |
| `:backend` | `com.ragagent.retrieval.engine.pgvector` | PostgreSQL/pgvector/pgvector+PGroonga 驱动实现（keywords/vector 读写面）。 |
| `:backend` | `com.ragagent.retrieval.engine.qdrant` | 引擎 · qdrant：QdrantRetrieveRepository / QdrantVectorEmbedding / QdrantRestClient…。 |
| `:backend` | `com.ragagent.retrieval.engine.sqlite` | 引擎 · sqlite：SqliteRetrieveRepository / SqliteCjkBigram / SqliteSearchOps…。 |
| `:backend` | `com.ragagent.retrieval.engine.tencentvectordb` | 引擎 · tencentvectordb：TencentVectorDbRetrieveRepository / TencentVectorDbRestClient / TencentVectorDbSearchOps…。 |
| `:backend` | `com.ragagent.retrieval.engine.weaviate` | 引擎 · weaviate：WeaviateRetrieveRepository / WeaviateVectorEmbedding / WeaviateRestClient…。 |
| `:backend` | `com.ragagent.retrieval.graph` | Neo4j 图谱仓储与配置。 |
| `:backend` | `com.ragagent.retrieval.hybrid` | 混合检索编排：多 KB/store 分组、扇出、RRF 融合、FAQ 后处理与结果装配。 |
| `:backend` | `com.ragagent.retrieval.json` | 检索与向量库面载荷的 Jackson 装配（mixin 与注册表）。 |
| `:backend` | `com.ragagent.retrieval.spi` | 检索域反向端口：store 目录、知识来源与租户检索设置，由 app adapter 实现。 |
| `:backend` | `com.ragagent.retrieval.support` | 检索支撑小件（当前 KeywordScoreNormalizer）；文本工具已归 api.support。 |
| `:backend` | `com.ragagent.retrieval.telemetry` | 检索观测载荷装配（Langfuse span 输出摘要）。 |
| `:backend` | `com.ragagent.session` | 会话域：会话与消息读写（conversation/）、两条问答入口（知识库问答 / Agent 问答）、 SSE 流桥、附件（attachment/）与会话侧管线（rag/）。 |
| `:backend` | `com.ragagent.session.adapter` | 会话 · 端口实现：SessionQaAdapter / EmbedSessionAdapter / EmbedSessionCatalogAdapter / KnowledgeQaEventAdap |
| `:backend` | `com.ragagent.session.api` | 种类：产品能力（编排域） 入口：会话域跨域形状（com.ragagent.session.api.StopData） 对外契约面：会话编排对外暴露的事件载荷（continue-stream 的停止请求 |
| `:backend` | `com.ragagent.session.assembler` | 领域对象与 HTTP 出入参之间的装配：只做字段搬运与空值处理，不含业务判断。 |
| `:backend` | `com.ragagent.session.attachment` | 会话附件：临时文档的落盘、解析、提示词渲染与生命周期，以及附件提示词/管线视图形状。 |
| `:backend` | `com.ragagent.session.controller` | session 域控制器的 HTTP 端点（协议适配层）。 |
| `:backend` | `com.ragagent.session.controller.sse` | SSE 控制器辅助（探针 EmitterFrameBytesTest 所在包）：帧出口实现与契约 已迁 framework.web（SseSink/EmitterSseSink/SseEndpoint |
| `:backend` | `com.ragagent.session.controller.vo` | 会话模块的 HTTP 出参：只承载传输形状，不参与业务判断。 |
| `:backend` | `com.ragagent.session.conversation` | 会话与消息生命周期：会话/消息读写、消息检索、停止会话与 SSE 流桥 （AgentStreamBridge / AgentStreamEmitter）。 |
| `:backend` | `com.ragagent.session.domain` | 会话域实体（留存面；已切出三簇：conversation/（会话与分页）、 document/（临时文档）、message/（消息族 + artifact 版本化））。 |
| `:backend` | `com.ragagent.session.domain.conversation` | 会话实体面（由 session.domain 切出，对齐方案）： Session 及其列表/分页/状态（SessionListItem / SessionListQuery / SessionPage |
| `:backend` | `com.ragagent.session.domain.document` | 会话文档面（由 session.domain 切出，对齐方案）：TemporaryDocument。 |
| `:backend` | `com.ragagent.session.domain.message` | 消息实体面（由 session.domain 切出，对齐方案）：Message 与其 附件/图片/工件/搜索/建议集（MessageArtifact / MessageSuggestionSet …） |
| `:backend` | `com.ragagent.session.dto` | 会话 · 数据传输：BatchDeleteSessionsRequest / GenerateTitleResponse / SearchMessagesRequest…。 |
| `:backend` | `com.ragagent.session.dto.suggestion` | 追问建议 HTTP 请求 DTO。 |
| `:backend` | `com.ragagent.session.mapper` | 会话 · 映射：TemporaryDocumentMapper / MessageSuggestionMapper / MessageMapper…。 |
| `:backend` | `com.ragagent.session.qa` | QA 轮的编排簇。 |
| `:backend` | `com.ragagent.session.qa.agent` | Agent 问答（AGENT 模式）簇。 |
| `:backend` | `com.ragagent.session.qa.config` | QA 面的装配：QaWiring 把 chat 管线、租户配置、检索面与模型工厂接到运行端口。 |
| `:backend` | `com.ragagent.session.qa.knowledge` | 知识库问答（NORMAL 模式）簇。 |
| `:backend` | `com.ragagent.session.qa.sse` | 会话 · SSE 组装（传输无关）：事件 → 响应体（StreamResponseBuilder）、 重写与写出（StreamEventEmitter）、帧写出端口（SseFrameSink）。 |
| `:backend` | `com.ragagent.session.qa.suggestion` | 消息建议面：MessageSuggestionService（建议生成的编排与落库）、 MessageSuggestionPipeline（候选收集、证据与排序管线）与请求入口。 |
| `:backend` | `com.ragagent.session.qa.tool` | agent 工具族后端：按族拆分的 seam 桥接与工具构造（KB 检索 / wiki / data_* / web）。 |
| `:backend` | `com.ragagent.session.rag` | 聊天管线（库式域，无 HTTP 面）：可插拔的 Plugin 链——检索、合并、重排、实体抽取、数据分析、历史装载等， 由会话域按顺序驱动。 |
| `:backend` | `com.ragagent.session.rag.plugin` | chat 管线的**插件实现**：Plugin 接口 + 18 个步骤实现 （query_understand → search → merge → rerank → into_chat_messag |
| `:backend` | `com.ragagent.session.rag.spi` | 管线 · spi：KnowledgeQaEventPort。 |
| `:backend` | `com.ragagent.session.rag.support` | chat 管线的**纯逻辑辅助**：检索结果去重/去包含（com.ragagent.session.rag.support.SearchResultNormalizer）、 查询分词与关键词抽取（co |
| `:backend` | `com.ragagent.session.repository` | 仓储门面层：把 mapper 的原子操作组合成领域可用的读写契约，并集中承载软删、全字段 UPDATE 与 PG/H2 方言分支。 |
| `:backend` | `com.ragagent.session.runtime` | 会话运行面：模型观测装饰入口与 span 门面。 |
| `:backend` | `com.ragagent.session.support` | 会话 · 支撑：MessageReferenceRewriter / PipelineViews。 |
| `:backend` | `com.ragagent.storage` | 存储后端域：存储后端配置与凭据（对外 /api/v1/storage-backends）与文件服务 （传输、解析、文件解析器）。 |
| `:backend` | `com.ragagent.storage.adapter` | 存储 · 端口实现：StorageBackendPortAdapter / ProviderFileStoreAdapter / GlobalFileServiceAdapter / ResourceCatalogAdapter。 |
| `:backend` | `com.ragagent.storage.api` | storage 域对外契约。 |
| `:backend` | `com.ragagent.storage.assembler` | 领域对象与 HTTP 出入参之间的装配：只做字段搬运与空值处理，不含业务判断。 |
| `:backend` | `com.ragagent.storage.config` | 存储 · 配置：LocalStorageEnvProperties / ResourceUrlModeProperties / StorageProviderEnv。 |
| `:backend` | `com.ragagent.storage.controller` | 存储 · HTTP 层：StorageBackendController / FileProxyController。 |
| `:backend` | `com.ragagent.storage.controller.vo` | 存储模块的 HTTP 出参：只承载传输形状，不参与业务判断。 |
| `:backend` | `com.ragagent.storage.domain` | 存储 · 领域模型：StoredResource / StorageBackend。 |
| `:backend` | `com.ragagent.storage.dto` | 存储 · 数据传输：StorageBackendResponse / StorageConfig。 |
| `:backend` | `com.ragagent.storage.fileserve` | 存储 · 文件服务：ProviderFileContentService / BackendScopedFileService / LocalFileContentService…。 |
| `:backend` | `com.ragagent.storage.provider` | 存储 · 提供方：S3CompatibleFileService / SeekableFileService / LocalFileService…。 |
| `:backend` | `com.ragagent.storage.repository` | 存储后端与资源仓储门面：存储元数据与资源行的查询（JdbcClient 方言 SQL）。 |
| `:backend` | `com.ragagent.storage.service` | 存储 · 服务：ResourceCatalogService / StorageBackendService / DefaultStorageBackendProvisioner…。 |
| `:backend` | `com.ragagent.storage.support` | 存储域的支撑层：存储 URL 解析与重写——签名 URL、流式重写与文件服务解析 （原顶层包 storageurl， 并入）。 |
| `:backend` | `com.ragagent.vectorstore` | 向量库配置域：向量库类型目录与配置校验/持久化，对外 /api/v1/vector-stores。 |
| `:backend` | `com.ragagent.vectorstore.api` | vectorstore 域的对外契约：错误业务码。 |
| `:backend` | `com.ragagent.vectorstore.assembler` | 领域对象与 HTTP 出入参之间的装配：只做字段搬运与空值处理，不含业务判断。 |
| `:backend` | `com.ragagent.vectorstore.config` | 向量存储 · 环境配置：EnvVectorStores 的读取与查询视图。 |
| `:backend` | `com.ragagent.vectorstore.controller` | 向量库 · HTTP 层：VectorStoreController。 |
| `:backend` | `com.ragagent.vectorstore.controller.vo` | 向量库模块的 HTTP 出参：只承载传输形状，不参与业务判断。 |
| `:backend` | `com.ragagent.vectorstore.domain` | 向量库 · 领域模型：ConnectionConfigTypeHandler / IndexConfigTypeHandler / VectorStoreEngines…。 |
| `:backend` | `com.ragagent.vectorstore.dto` | 向量库 · 数据传输：VectorStoreResponse。 |
| `:backend` | `com.ragagent.vectorstore.mapper` | 向量库 · 映射：com.ragagent.vectorstore.mapper.VectorStoreMapper。 |
| `:backend` | `com.ragagent.vectorstore.repository` | 向量库仓储门面：VectorStoreMapper 显式 SQL 方法的收口点。 |
| `:backend` | `com.ragagent.vectorstore.service` | 向量库 · 服务：VectorStoreConfigService / VectorStoreLookupAdapter。 |
| `:backend` | `com.ragagent.websearch` | 联网搜索域：搜索 provider 目录与凭据（对外 /api/v1/web-search-providers）、 搜索执行与各家 provider 适配。 |
| `:backend` | `com.ragagent.websearch.adapter` | 网页搜索 · 端口实现：WebSearchBackendsAdapter / WebSearchSupportAdapter。 |
| `:backend` | `com.ragagent.websearch.api` | websearch 域对外契约。 |
| `:backend` | `com.ragagent.websearch.assembler` | 领域对象与 HTTP 出入参之间的装配：只做字段搬运与空值处理，不含业务判断。 |
| `:backend` | `com.ragagent.websearch.config` | 网页搜索 · 配置值：WebSearchProviderParams（provider 的 parameters 载荷）。 |
| `:backend` | `com.ragagent.websearch.controller` | 网页搜索 · HTTP 层：WebSearchProviderCredentialsController / WebSearchProviderController / WebSearchController。 |
| `:backend` | `com.ragagent.websearch.controller.vo` | 搜索模块的 HTTP 出参：只承载传输形状，不参与业务判断。 |
| `:backend` | `com.ragagent.websearch.domain` | 网页搜索 · 领域模型：WebSearchParamsTypeHandler / WebSearchProviderEntity。 |
| `:backend` | `com.ragagent.websearch.dto` | 网页搜索 · 数据传输：WebSearchProviderResponse / WebSearchProviderTypes。 |
| `:backend` | `com.ragagent.websearch.fetch` | 网页搜索 · 抓取：PipelinePageFetcherImpl / ToolPageFetcherImpl / BrowserRenderer…。 |
| `:backend` | `com.ragagent.websearch.mapper` | 网页搜索 · 映射：WebSearchProviderRepository。 |
| `:backend` | `com.ragagent.websearch.provider` | 网页搜索 · 提供方：WebSearchProviderRegistry / ZhipuWebSearchProvider / DuckDuckGoProvider…。 |
| `:backend` | `com.ragagent.websearch.repository` | 联网搜索仓储门面：提供方配置的查询与写入。 |
| `:backend` | `com.ragagent.websearch.runtime` | 联网搜索运行面：临时知识库的 Redis 状态。 |
| `:backend` | `com.ragagent.websearch.service` | 网页搜索 · 服务：WebSearchTempKbStateService / WebSearchProviderService / WebSearchService。 |
