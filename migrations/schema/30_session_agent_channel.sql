-- =============================================================================
-- 30_session_agent_channel.sql —— 会话/消息/建议、自定义 Agent、技能、
-- 嵌入渠道、IM 渠道与渠道会话。
-- 对象 ID 统一 bigint；公共主体键（user_id）与内建 Agent 键保持字符串。
-- =============================================================================

SET search_path = public, pg_catalog;

-- ── 会话 ──────────────────────────────────────────────────────────────────
CREATE TABLE public.sessions (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    title character varying(255),
    description text,
    knowledge_base_id bigint,
    max_rounds integer DEFAULT 5 NOT NULL,
    enable_rewrite boolean DEFAULT true NOT NULL,
    fallback_strategy character varying(255) DEFAULT 'fixed' NOT NULL,
    fallback_response text DEFAULT '很抱歉，我暂时无法回答这个问题。' NOT NULL,
    keyword_threshold double precision DEFAULT 0.5 NOT NULL,
    vector_threshold double precision DEFAULT 0.5 NOT NULL,
    rerank_model_id bigint,
    embedding_top_k integer DEFAULT 10 NOT NULL,
    rerank_top_k integer DEFAULT 10 NOT NULL,
    rerank_threshold double precision DEFAULT 0.65 NOT NULL,
    summary_model_id bigint,
    summary_parameters jsonb DEFAULT '{}'::jsonb NOT NULL,
    agent_config jsonb,
    context_config jsonb,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    agent_id character varying(36),
    user_id character varying(512),
    is_pinned boolean DEFAULT false NOT NULL,
    pinned_at timestamptz,
    embed_visitor_id character varying(128),
    customer_id bigint,
    CONSTRAINT pk_sessions PRIMARY KEY (id)
);

CREATE INDEX idx_sessions_tenant_id ON public.sessions (tenant_id);
CREATE INDEX idx_sessions_agent_id ON public.sessions (agent_id);
CREATE INDEX idx_sessions_agent_config ON public.sessions USING gin (agent_config);
CREATE INDEX idx_sessions_context_config ON public.sessions USING gin (context_config);
CREATE INDEX idx_sessions_tenant_user_pin
    ON public.sessions (tenant_id, user_id, is_pinned DESC, pinned_at DESC, updated_at DESC)
    WHERE deleted_at IS NULL;
CREATE INDEX idx_sessions_tenant_embed_visitor
    ON public.sessions (tenant_id, embed_visitor_id, updated_at DESC)
    WHERE embed_visitor_id IS NOT NULL AND deleted_at IS NULL;
CREATE INDEX idx_sessions_tenant_customer
    ON public.sessions (tenant_id, customer_id, created_at DESC)
    WHERE customer_id IS NOT NULL;

-- ── 消息 ──────────────────────────────────────────────────────────────────
CREATE TABLE public.messages (
    id bigint NOT NULL,
    request_id character varying(36) NOT NULL,
    session_id bigint NOT NULL,
    role character varying(50) NOT NULL,
    content text NOT NULL,
    knowledge_references jsonb DEFAULT '[]'::jsonb NOT NULL,
    agent_steps jsonb,
    is_completed boolean DEFAULT false NOT NULL,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    mentioned_items jsonb DEFAULT '[]'::jsonb,
    is_fallback boolean DEFAULT false,
    agent_duration_ms bigint DEFAULT 0,
    knowledge_id bigint,
    images jsonb DEFAULT '[]'::jsonb,
    channel character varying(50) DEFAULT '' NOT NULL,
    rendered_content text DEFAULT '' NOT NULL,
    attachments jsonb DEFAULT '[]'::jsonb,
    agent_id character varying(36) DEFAULT '' NOT NULL,
    agent_tenant_id bigint DEFAULT 0 NOT NULL,
    model_id bigint,
    execution_context jsonb DEFAULT '{}'::jsonb NOT NULL,
    artifacts jsonb DEFAULT '[]'::jsonb,
    used_memories jsonb,
    usage jsonb,
    tenant_id bigint NOT NULL,
    CONSTRAINT pk_messages PRIMARY KEY (id)
);

CREATE INDEX idx_messages_session_id ON public.messages (session_id);
CREATE INDEX idx_messages_tenant_session_created
    ON public.messages (tenant_id, session_id, created_at);
CREATE INDEX idx_messages_agent_id ON public.messages (agent_id);
CREATE INDEX idx_messages_knowledge_id ON public.messages (knowledge_id);
CREATE INDEX idx_messages_agent_steps ON public.messages USING gin (agent_steps);

-- ── 消息建议集 / 事件 ────────────────────────────────────────────────────
CREATE TABLE public.message_suggestion_sets (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    session_id bigint NOT NULL,
    assistant_message_id bigint NOT NULL,
    agent_id character varying(36) DEFAULT '' NOT NULL,
    agent_tenant_id bigint DEFAULT 0 NOT NULL,
    placement character varying(32) NOT NULL,
    config_hash character varying(64) NOT NULL,
    locale character varying(16) DEFAULT '' NOT NULL,
    status character varying(16) NOT NULL,
    allow_regenerate boolean DEFAULT false NOT NULL,
    suppression_reason character varying(64) DEFAULT '' NOT NULL,
    questions jsonb DEFAULT '[]'::jsonb NOT NULL,
    model_id bigint,
    prompt_tokens integer DEFAULT 0 NOT NULL,
    completion_tokens integer DEFAULT 0 NOT NULL,
    latency_ms bigint DEFAULT 0 NOT NULL,
    error_code character varying(64) DEFAULT '' NOT NULL,
    lease_until timestamptz,
    generated_at timestamptz,
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_message_suggestion_sets PRIMARY KEY (id),
    CONSTRAINT fk_message_suggestion_sets_tenant FOREIGN KEY (tenant_id)
        REFERENCES public.tenants (id) ON DELETE CASCADE
);

CREATE UNIQUE INDEX uq_message_suggestion_sets_cache_key
    ON public.message_suggestion_sets (tenant_id, assistant_message_id, placement, config_hash, locale);
CREATE INDEX idx_message_suggestion_sets_session
    ON public.message_suggestion_sets (tenant_id, session_id, created_at DESC);
CREATE INDEX idx_message_suggestion_sets_status
    ON public.message_suggestion_sets (status, lease_until);

CREATE TABLE public.message_suggestion_events (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    session_id bigint NOT NULL,
    suggestion_set_id bigint NOT NULL,
    question_id character varying(64) DEFAULT '' NOT NULL,
    event_type character varying(32) NOT NULL,
    actor_id character varying(512) DEFAULT '' NOT NULL,
    created_at timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_message_suggestion_events PRIMARY KEY (id),
    CONSTRAINT fk_message_suggestion_events_tenant FOREIGN KEY (tenant_id)
        REFERENCES public.tenants (id) ON DELETE CASCADE,
    CONSTRAINT fk_message_suggestion_events_set FOREIGN KEY (suggestion_set_id)
        REFERENCES public.message_suggestion_sets (id) ON DELETE CASCADE
);

CREATE INDEX idx_message_suggestion_events_session
    ON public.message_suggestion_events (tenant_id, session_id, created_at);
CREATE INDEX idx_message_suggestion_events_set
    ON public.message_suggestion_events (suggestion_set_id, created_at);
CREATE INDEX idx_message_suggestion_events_type
    ON public.message_suggestion_events (event_type, created_at);

-- ── 自定义 Agent（id 单列主键，雪花全局唯一） ─────────────────────────────
CREATE TABLE public.custom_agents (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    avatar character varying(64),
    is_builtin boolean DEFAULT false NOT NULL,
    tenant_id bigint NOT NULL,
    created_by bigint,
    config jsonb DEFAULT '{}'::jsonb NOT NULL,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    runnable_by_viewer boolean DEFAULT true NOT NULL,
    CONSTRAINT pk_custom_agents PRIMARY KEY (id)
);

CREATE INDEX idx_custom_agents_tenant_id ON public.custom_agents (tenant_id);
CREATE INDEX idx_custom_agents_is_builtin ON public.custom_agents (is_builtin);
CREATE INDEX idx_custom_agents_deleted_at ON public.custom_agents (deleted_at);

-- ── 技能（slug 是稳定自然键；tenant_id NULL = 平台内置） ─────────────────
CREATE TABLE public.skills (
    id bigint NOT NULL,
    slug character varying(64) NOT NULL,
    name character varying(128) NOT NULL,
    description text DEFAULT '' NOT NULL,
    content text NOT NULL,
    version integer DEFAULT 1 NOT NULL,
    created_by bigint,
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    deleted_at timestamptz,
    tenant_id bigint,
    CONSTRAINT pk_skills PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_skills_scope_slug_active
    ON public.skills (COALESCE(tenant_id, 0), slug) WHERE deleted_at IS NULL;
CREATE INDEX idx_skills_tenant_active ON public.skills (tenant_id) WHERE deleted_at IS NULL;

-- ── 嵌入渠道 ──────────────────────────────────────────────────────────────
CREATE TABLE public.embed_channels (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    agent_id character varying(36) DEFAULT 'builtin-quick-answer' NOT NULL,
    name character varying(255) DEFAULT '' NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    publish_token character varying(64) DEFAULT '' NOT NULL,
    allowed_origins jsonb DEFAULT '[]'::jsonb NOT NULL,
    welcome_message text DEFAULT '' NOT NULL,
    rate_limit_per_minute integer DEFAULT 30 NOT NULL,
    rate_limit_per_day integer DEFAULT 10000 NOT NULL,
    primary_color character varying(32) DEFAULT '' NOT NULL,
    page_title character varying(255) DEFAULT '' NOT NULL,
    header_title_mode character varying(32) DEFAULT 'channel' NOT NULL,
    show_suggested_questions boolean DEFAULT true NOT NULL,
    widget_position character varying(32) DEFAULT 'bottom-right' NOT NULL,
    allow_web_search boolean DEFAULT false NOT NULL,
    allow_memory boolean DEFAULT false NOT NULL,
    allow_file_upload boolean DEFAULT false NOT NULL,
    default_locale character varying(16) DEFAULT '' NOT NULL,
    webhook_url character varying(512) DEFAULT '' NOT NULL,
    webhook_secret text DEFAULT '' NOT NULL,
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    deleted_at timestamptz,
    launcher_icon text DEFAULT '' NOT NULL,
    show_thinking boolean DEFAULT false NOT NULL,
    auth_mode character varying(16) DEFAULT 'anonymous' NOT NULL,
    sso_secret text,
    sso_secret_prev text,
    sso_secret_prev_expires_at timestamptz,
    CONSTRAINT pk_embed_channels PRIMARY KEY (id)
);

CREATE INDEX idx_embed_channels_tenant ON public.embed_channels (tenant_id);
CREATE INDEX idx_embed_channels_agent ON public.embed_channels (agent_id);
CREATE UNIQUE INDEX uq_embed_channels_publish_token_active
    ON public.embed_channels (publish_token)
    WHERE publish_token <> '' AND deleted_at IS NULL;
CREATE INDEX idx_embed_channels_deleted ON public.embed_channels (deleted_at)
    WHERE deleted_at IS NOT NULL;

-- ── IM 渠道 / 渠道会话 ───────────────────────────────────────────────────
CREATE TABLE public.im_channels (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    agent_id character varying(36) NOT NULL,
    platform character varying(20) NOT NULL,
    name character varying(255) DEFAULT '' NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    mode character varying(20) DEFAULT 'websocket' NOT NULL,
    output_mode character varying(20) DEFAULT 'stream' NOT NULL,
    credentials jsonb DEFAULT '{}'::jsonb NOT NULL,
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    deleted_at timestamptz,
    knowledge_base_id bigint,
    bot_identity character varying(255) DEFAULT '' NOT NULL,
    session_mode character varying(20) DEFAULT 'user' NOT NULL,
    CONSTRAINT pk_im_channels PRIMARY KEY (id),
    CONSTRAINT chk_im_channels_session_mode CHECK (session_mode IN ('user', 'thread'))
);

CREATE INDEX idx_im_channels_tenant ON public.im_channels (tenant_id);
CREATE INDEX idx_im_channels_agent ON public.im_channels (agent_id);
CREATE UNIQUE INDEX uq_im_channels_bot_identity_active
    ON public.im_channels (bot_identity)
    WHERE deleted_at IS NULL AND bot_identity <> '';
CREATE INDEX idx_im_channels_deleted ON public.im_channels (deleted_at)
    WHERE deleted_at IS NOT NULL;

CREATE TABLE public.im_channel_sessions (
    id bigint NOT NULL,
    platform character varying(20) NOT NULL,
    user_id character varying(128) NOT NULL,
    chat_id character varying(128) DEFAULT '' NOT NULL,
    session_id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    agent_id character varying(36) DEFAULT '',
    status character varying(20) DEFAULT 'active' NOT NULL,
    metadata jsonb DEFAULT '{}'::jsonb,
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    deleted_at timestamptz,
    im_channel_id bigint,
    thread_id character varying(128) DEFAULT '' NOT NULL,
    CONSTRAINT pk_im_channel_sessions PRIMARY KEY (id),
    CONSTRAINT fk_im_channel_sessions_session FOREIGN KEY (session_id)
        REFERENCES public.sessions (id) ON DELETE CASCADE
);

CREATE UNIQUE INDEX uq_im_channel_sessions_channel_lookup
    ON public.im_channel_sessions (platform, user_id, chat_id, tenant_id, agent_id)
    WHERE deleted_at IS NULL;
CREATE UNIQUE INDEX uq_im_channel_sessions_thread_lookup
    ON public.im_channel_sessions (platform, chat_id, thread_id, tenant_id, agent_id)
    WHERE deleted_at IS NULL AND thread_id <> '';
CREATE INDEX idx_im_channel_sessions_session ON public.im_channel_sessions (session_id);
CREATE INDEX idx_im_channel_sessions_channel ON public.im_channel_sessions (im_channel_id)
    WHERE im_channel_id IS NOT NULL;
CREATE INDEX idx_im_channel_sessions_tenant ON public.im_channel_sessions (tenant_id);
CREATE INDEX idx_im_channel_sessions_deleted ON public.im_channel_sessions (deleted_at)
    WHERE deleted_at IS NOT NULL;
-- ── 【存档】原 V3 的键映射（一次性数据改写用；**不执行**，逐字保留供解析与查证）
-- 键表来源约定：AgentConfigKeyUsageTest 直接解析下面的 mapping jsonb := 赋值（块注释内，故不执行）。
/* 原 V3__agent_config_keys_camel.sql 的 mapping 原文：
    mapping jsonb := '{"agent_mode": "agentMode", "agent_type": "agentType", "system_prompt": "systemPrompt", "system_prompt_id": "systemPromptId", "context_template": "contextTemplate", "context_template_id": "contextTemplateId", "model_id": "modelId", "rerank_model_id": "rerankModelId", "max_completion_tokens": "maxCompletionTokens", "citation_enabled": "citationEnabled", "max_iterations": "maxIterations", "llm_call_timeout": "llmCallTimeout", "allowed_tools": "allowedTools", "mcp_selection_mode": "mcpSelectionMode", "mcp_services": "mcpServices", "mcp_auth_wait_timeout": "mcpAuthWaitTimeout", "skills_selection_mode": "skillsSelectionMode", "selected_skills": "selectedSkills", "kb_selection_mode": "kbSelectionMode", "knowledge_bases": "knowledgeBases", "retrieve_kb_only_when_mentioned": "retrieveKbOnlyWhenMentioned", "retain_retrieval_history": "retainRetrievalHistory", "image_upload_enabled": "imageUploadEnabled", "vlm_model_id": "vlmModelId", "audio_upload_enabled": "audioUploadEnabled", "asr_model_id": "asrModelId", "image_storage_provider": "imageStorageProvider", "supported_file_types": "supportedFileTypes", "chat_parser_engine_rules": "chatParserEngineRules", "attachment_image_understanding": "attachmentImageUnderstanding", "attachment_ocr_max_pages": "attachmentOcrMaxPages", "attachment_parse_wait_timeout_sec": "attachmentParseWaitTimeoutSec", "data_analysis_enabled": "dataAnalysisEnabled", "faq_priority_enabled": "faqPriorityEnabled", "faq_direct_answer_threshold": "faqDirectAnswerThreshold", "faq_score_boost": "faqScoreBoost", "web_search_enabled": "webSearchEnabled", "web_search_max_results": "webSearchMaxResults", "web_search_provider_id": "webSearchProviderId", "web_fetch_enabled": "webFetchEnabled", "web_fetch_top_n": "webFetchTopN", "multi_turn_enabled": "multiTurnEnabled", "history_turns": "historyTurns", "memory_enabled": "memoryEnabled", "embedding_top_k": "embeddingTopK", "keyword_threshold": "keywordThreshold", "vector_threshold": "vectorThreshold", "rerank_top_k": "rerankTopK", "rerank_threshold": "rerankThreshold", "enable_query_expansion": "enableQueryExpansion", "enable_rewrite": "enableRewrite", "rewrite_prompt_system": "rewritePromptSystem", "rewrite_prompt_user": "rewritePromptUser", "query_understand_model_id": "queryUnderstandModelId", "fallback_strategy": "fallbackStrategy", "fallback_response": "fallbackResponse", "fallback_prompt": "fallbackPrompt", "intent_prompts": "intentPrompts", "question_suggestions": "questionSuggestions", "follow_ups": "followUps", "max_context_turns": "maxContextTurns", "suppress_on_fallback": "suppressOnFallback", "suppress_when_answer_asks_question": "suppressWhenAnswerAsksQuestion", "knowledge_fallback": "knowledgeFallback", "allow_regenerate": "allowRegenerate", "additional_instruction": "additionalInstruction"}'::jsonb;
*/
