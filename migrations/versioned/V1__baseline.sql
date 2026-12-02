-- =============================================================================
-- V1__baseline.sql —— 由 scripts/assemble-v1-baseline.py 生成，不要手改。
-- 源文件：migrations/schema/*.sql，按文件名排序拼接（00_extensions … 90_rls）。
-- =============================================================================

-- ── 源文件：00_extensions.sql ──────────────────────────────────────────
-- =============================================================================
-- 00_extensions.sql —— 新 V1 的扩展基线
-- =============================================================================
-- 新库不再需要 uuid-ossp：代理键由应用侧雪花算法（MyBatis-Plus ASSIGN_ID）生成。
-- 部署镜像自带 vector / pgroonga / pg_trgm 的二进制，这里只声明依赖。
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pgroonga;
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- ── 源文件：10_foundation.sql ──────────────────────────────────────────
-- =============================================================================
-- 10_foundation.sql —— 基础域：租户、用户、认证、成员、邀请、API Key、
-- 系统设置、审计、C 端护照/客户。
-- 代理键统一 bigint（应用侧雪花 ASSIGN_ID），时间统一 timestamptz。
-- =============================================================================

SET search_path = public, pg_catalog;

-- ── 公共函数 ──────────────────────────────────────────────────────────────
CREATE FUNCTION public.unify_prompt_placeholder(input text) RETURNS text
    LANGUAGE plpgsql
    AS $$
DECLARE
    result TEXT := COALESCE(input, '');
    replacements TEXT[][] := ARRAY[
        -- Go template variables -> simple placeholders
        ['{{.Query}}', '{{query}}'],
        ['{{.Answer}}', '{{answer}}'],
        ['{{.CurrentTime}}', '{{current_time}}'],
        ['{{.CurrentWeek}}', '{{current_week}}'],
        ['{{.Yesterday}}', '{{yesterday}}'],
        ['{{.Contexts}}', '{{contexts}}'],
        -- Go template control structures -> simple placeholders or remove
        ['{{range .Contexts}}', '{{contexts}}'],
        -- Remove Go template syntax
        ['{{if .Contexts}}', ''],
        ['{{else}}', ''],
        ['{{.}}', '']
    ];
    r TEXT[];
BEGIN
    FOREACH r SLICE 1 IN ARRAY replacements LOOP
        result := REPLACE(result, r[1], r[2]);
    END LOOP;

    -- Handle {{range .Conversation}}...{{end}} block specially
    -- Replace the entire block with just {{conversation}}
    result := regexp_replace(
        result,
        '\{\{range \.Conversation\}\}[\s\S]*?\{\{end\}\}',
        '{{conversation}}',
        'g'
    );

    -- Clean up any remaining {{end}} tags
    result := REPLACE(result, '{{end}}', '');

    RETURN result;
END;
$$;

-- ── 租户 ──────────────────────────────────────────────────────────────────
CREATE TABLE public.tenants (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    retriever_engines jsonb DEFAULT '[]'::jsonb NOT NULL,
    status character varying(50) DEFAULT 'active',
    business character varying(255) NOT NULL,
    storage_quota bigint DEFAULT 10737418240 NOT NULL,
    storage_used bigint DEFAULT 0 NOT NULL,
    agent_config jsonb,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    context_config jsonb,
    conversation_config jsonb,
    web_search_config jsonb,
    parser_engine_config jsonb,
    storage_engine_config jsonb,
    chat_history_config jsonb,
    retrieval_config jsonb,
    credentials jsonb,
    api_principal_config jsonb,
    default_storage_backend_id bigint,
    memory_config jsonb,
    CONSTRAINT pk_tenants PRIMARY KEY (id)
);

CREATE INDEX idx_tenants_status ON public.tenants (status);
CREATE INDEX idx_tenants_agent_config ON public.tenants USING gin (agent_config);

-- ── 用户（home 工作空间；tenant_id 不参与 RLS 归属） ───────────────────────
CREATE TABLE public.users (
    id bigint NOT NULL,
    username character varying(100) NOT NULL,
    email character varying(255) NOT NULL,
    password_hash character varying(255) NOT NULL,
    avatar character varying(500),
    tenant_id bigint,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    can_access_all_tenants boolean DEFAULT false NOT NULL,
    preferences jsonb DEFAULT '{}'::jsonb NOT NULL,
    is_system_admin boolean DEFAULT false NOT NULL,
    CONSTRAINT pk_users PRIMARY KEY (id),
    CONSTRAINT fk_users_tenant FOREIGN KEY (tenant_id) REFERENCES public.tenants (id) ON DELETE SET NULL
);

CREATE UNIQUE INDEX uq_users_email_active ON public.users (email)
    WHERE deleted_at IS NULL;
CREATE UNIQUE INDEX uq_users_username_active ON public.users (username)
    WHERE deleted_at IS NULL;
CREATE INDEX idx_users_tenant_id ON public.users (tenant_id);
CREATE INDEX idx_users_is_system_admin ON public.users (is_system_admin);
CREATE INDEX idx_users_deleted_at ON public.users (deleted_at);

-- ── 登录令牌（认证系统通道；不软删） ─────────────────────────────────────
CREATE TABLE public.auth_tokens (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    token text NOT NULL,
    token_type character varying(50) NOT NULL,
    expires_at timestamptz NOT NULL,
    is_revoked boolean DEFAULT false NOT NULL,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    CONSTRAINT pk_auth_tokens PRIMARY KEY (id),
    CONSTRAINT fk_auth_tokens_user FOREIGN KEY (user_id) REFERENCES public.users (id) ON DELETE CASCADE
);

CREATE INDEX idx_auth_tokens_user_id ON public.auth_tokens (user_id);
CREATE INDEX idx_auth_tokens_token ON public.auth_tokens (token);
CREATE INDEX idx_auth_tokens_token_type ON public.auth_tokens (token_type);
CREATE INDEX idx_auth_tokens_expires_at ON public.auth_tokens (expires_at);

-- ── 租户成员 ──────────────────────────────────────────────────────────────
CREATE TABLE public.tenant_members (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    role character varying(20) DEFAULT 'contributor' NOT NULL,
    status character varying(20) DEFAULT 'active' NOT NULL,
    invited_by bigint,
    joined_at timestamptz DEFAULT now() NOT NULL,
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    deleted_at timestamptz,
    CONSTRAINT pk_tenant_members PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_tenant_members_user_tenant_active
    ON public.tenant_members (user_id, tenant_id) WHERE deleted_at IS NULL;
CREATE INDEX idx_tenant_members_tenant_role
    ON public.tenant_members (tenant_id, role) WHERE deleted_at IS NULL;
CREATE INDEX idx_tenant_members_user
    ON public.tenant_members (user_id) WHERE deleted_at IS NULL;

-- ── 租户邀请 ──────────────────────────────────────────────────────────────
CREATE TABLE public.tenant_invitations (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    invitee_user_id bigint,
    invited_by bigint,
    role character varying(20) NOT NULL,
    status character varying(20) DEFAULT 'pending' NOT NULL,
    message character varying(500),
    expires_at timestamptz NOT NULL,
    responded_at timestamptz,
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    deleted_at timestamptz,
    token character varying(64) DEFAULT '' NOT NULL,
    accepted_count integer DEFAULT 0 NOT NULL,
    CONSTRAINT pk_tenant_invitations PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_tenant_invitations_token_active
    ON public.tenant_invitations (token)
    WHERE token <> '' AND deleted_at IS NULL;
CREATE UNIQUE INDEX uq_tenant_invitations_pending_invitee
    ON public.tenant_invitations (tenant_id, invitee_user_id)
    WHERE status = 'pending' AND deleted_at IS NULL AND invitee_user_id IS NOT NULL;
CREATE INDEX idx_tenant_invitations_invitee
    ON public.tenant_invitations (invitee_user_id) WHERE deleted_at IS NULL;
CREATE INDEX idx_tenant_invitations_tenant
    ON public.tenant_invitations (tenant_id) WHERE deleted_at IS NULL;

-- ── 租户 API Key（tenant_id NULL = 平台 Key） ────────────────────────────
CREATE TABLE public.tenant_api_keys (
    id bigint NOT NULL,
    tenant_id bigint,
    name character varying(128) NOT NULL,
    key_hash character varying(64) NOT NULL,
    api_key text DEFAULT '' NOT NULL,
    full_access boolean DEFAULT false NOT NULL,
    knowledge_base_ids jsonb DEFAULT '[]'::jsonb NOT NULL,
    capabilities jsonb DEFAULT '[]'::jsonb NOT NULL,
    last_used_at timestamptz,
    expires_at timestamptz,
    revoked_at timestamptz,
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    scope_type character varying(16) DEFAULT 'tenant' NOT NULL,
    CONSTRAINT pk_tenant_api_keys PRIMARY KEY (id),
    CONSTRAINT uq_tenant_api_keys_key_hash UNIQUE (key_hash),
    CONSTRAINT fk_tenant_api_keys_tenant FOREIGN KEY (tenant_id)
        REFERENCES public.tenants (id) ON DELETE CASCADE,
    CONSTRAINT chk_tenant_api_keys_scope CHECK (
        (scope_type = 'tenant' AND tenant_id IS NOT NULL)
        OR (scope_type = 'platform' AND tenant_id IS NULL AND full_access = false))
);

CREATE INDEX idx_tenant_api_keys_tenant ON public.tenant_api_keys (tenant_id);
CREATE INDEX idx_tenant_api_keys_scope_type ON public.tenant_api_keys (scope_type);
CREATE INDEX idx_tenant_api_keys_revoked_at ON public.tenant_api_keys (revoked_at);

-- ── 系统设置（全局；不软删） ──────────────────────────────────────────────
CREATE TABLE public.system_settings (
    id bigint NOT NULL,
    key character varying(128) NOT NULL,
    value jsonb NOT NULL,
    value_type character varying(16) NOT NULL,
    category character varying(32) NOT NULL,
    description text DEFAULT '' NOT NULL,
    is_secret boolean DEFAULT false NOT NULL,
    requires_restart boolean DEFAULT false NOT NULL,
    last_modified_by bigint,
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_system_settings PRIMARY KEY (id),
    CONSTRAINT uq_system_settings_key UNIQUE (key)
);

CREATE INDEX idx_system_settings_category ON public.system_settings (category);

-- ── 审计（系统动作 actor/target_user 写 NULL） ────────────────────────────
CREATE TABLE public.audit_logs (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    actor_user_id bigint,
    actor_role character varying(32) DEFAULT '' NOT NULL,
    action character varying(64) NOT NULL,
    target_type character varying(32) DEFAULT '' NOT NULL,
    target_id character varying(64) DEFAULT '' NOT NULL,
    target_user_id bigint,
    request_path character varying(512) DEFAULT '' NOT NULL,
    request_method character varying(16) DEFAULT '' NOT NULL,
    outcome character varying(16) DEFAULT 'success' NOT NULL,
    details jsonb DEFAULT '{}'::jsonb NOT NULL,
    created_at timestamptz DEFAULT now() NOT NULL,
    scope_type character varying(32) DEFAULT '' NOT NULL,
    scope_id character varying(64) DEFAULT '' NOT NULL,
    CONSTRAINT pk_audit_logs PRIMARY KEY (id)
);

CREATE INDEX idx_audit_logs_actor ON public.audit_logs (actor_user_id);
CREATE INDEX idx_audit_logs_created_at ON public.audit_logs (created_at);
CREATE INDEX idx_audit_logs_tenant_action ON public.audit_logs (tenant_id, action);
CREATE INDEX idx_audit_logs_tenant_id_desc ON public.audit_logs (tenant_id, id DESC);
CREATE INDEX idx_audit_logs_tenant_scope_desc
    ON public.audit_logs (tenant_id, scope_type, scope_id, id DESC);

-- ── C 端护照（全局身份；不租户化） ───────────────────────────────────────
CREATE TABLE public.passports (
    id bigint NOT NULL,
    kind character varying(16) NOT NULL,
    identifier character varying(255) NOT NULL,
    credential_hash character varying(255),
    status character varying(16) DEFAULT 'active' NOT NULL,
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    deleted_at timestamptz,
    CONSTRAINT pk_passports PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_passports_kind_identifier_active
    ON public.passports (kind, identifier) WHERE deleted_at IS NULL;

-- ── C 端客户（宿主租户；不进入 tenant_members） ──────────────────────────
CREATE TABLE public.customers (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    passport_id bigint NOT NULL,
    display_name character varying(255),
    avatar character varying(500),
    status character varying(16) DEFAULT 'active' NOT NULL,
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    deleted_at timestamptz,
    CONSTRAINT pk_customers PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_customers_tenant_passport_active
    ON public.customers (tenant_id, passport_id) WHERE deleted_at IS NULL;
CREATE INDEX idx_customers_tenant_status_active
    ON public.customers (tenant_id, status, created_at DESC) WHERE deleted_at IS NULL;

-- ── 源文件：20_knowledge.sql ──────────────────────────────────────────
-- =============================================================================
-- 20_knowledge.sql —— 知识域：知识库、文档、分块、修订、向量、标签、
-- 处理 span、资源、临时文档、Wiki。
-- 代理键统一 bigint；对象引用统一 bigint；时间统一 timestamptz。
-- =============================================================================

SET search_path = public, pg_catalog;

CREATE SEQUENCE public.chunks_seq_id_seq AS bigint
    START WITH 1 INCREMENT BY 1 NO MINVALUE NO MAXVALUE CACHE 1;
CREATE SEQUENCE public.knowledge_tags_seq_id_seq AS bigint
    START WITH 1 INCREMENT BY 1 NO MINVALUE NO MAXVALUE CACHE 1;

-- ── 知识库 ────────────────────────────────────────────────────────────────
CREATE TABLE public.knowledge_bases (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    tenant_id bigint NOT NULL,
    chunking_config jsonb DEFAULT '{"chunkSize": 512, "chunkOverlap": 50, "splitMarkers": ["\n\n", "\n", "。"], "keepSeparator": true}'::jsonb NOT NULL,
    image_processing_config jsonb DEFAULT '{"modelId": "", "enableMultimodal": false}'::jsonb NOT NULL,
    embedding_model_id bigint NOT NULL,
    summary_model_id bigint NOT NULL,
    storage_config jsonb DEFAULT '{}'::jsonb NOT NULL,
    vlm_config jsonb DEFAULT '{}'::jsonb NOT NULL,
    extract_config jsonb,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    is_temporary boolean DEFAULT false NOT NULL,
    type character varying(32) DEFAULT 'document' NOT NULL,
    faq_config jsonb,
    question_generation_config jsonb,
    storage_provider_config jsonb,
    is_pinned boolean DEFAULT false NOT NULL,
    pinned_at timestamptz,
    asr_config jsonb,
    vector_store_id bigint,
    wiki_config jsonb,
    indexing_strategy jsonb,
    creator_id bigint,
    storage_backend_id bigint,
    auto_tag_config jsonb,
    CONSTRAINT pk_knowledge_bases PRIMARY KEY (id)
);

CREATE INDEX idx_knowledge_bases_tenant_id ON public.knowledge_bases (tenant_id);
CREATE INDEX idx_knowledge_bases_tenant_creator
    ON public.knowledge_bases (tenant_id, creator_id);
CREATE INDEX idx_knowledge_bases_tenant_vector_store
    ON public.knowledge_bases (tenant_id, vector_store_id);
CREATE INDEX idx_knowledge_bases_storage_backend
    ON public.knowledge_bases (tenant_id, storage_backend_id);

-- ── 文档 ──────────────────────────────────────────────────────────────────
CREATE TABLE public.knowledges (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    knowledge_base_id bigint NOT NULL,
    type character varying(50) NOT NULL,
    title character varying(255) NOT NULL,
    description text,
    source character varying(2048) NOT NULL,
    parse_status character varying(50) DEFAULT 'unprocessed' NOT NULL,
    enable_status character varying(50) DEFAULT 'enabled' NOT NULL,
    embedding_model_id bigint,
    file_name character varying(255),
    file_type character varying(50),
    file_size bigint,
    file_path text,
    file_hash character varying(64),
    storage_size bigint DEFAULT 0 NOT NULL,
    metadata jsonb,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    processed_at timestamptz,
    error_message text,
    deleted_at timestamptz,
    summary_status character varying(32) DEFAULT 'none',
    last_faq_import_result json,
    channel character varying(50) DEFAULT 'web' NOT NULL,
    pending_subtasks_count integer DEFAULT 0 NOT NULL,
    custom_metadata jsonb DEFAULT '{}'::jsonb NOT NULL,
    folder_path character varying(1024) DEFAULT '' NOT NULL,
    parse_attempt bigint DEFAULT 0 NOT NULL,
    CONSTRAINT pk_knowledges PRIMARY KEY (id)
);

CREATE INDEX idx_knowledges_base_id ON public.knowledges (knowledge_base_id);
CREATE INDEX idx_knowledges_tenant_id ON public.knowledges (tenant_id);
CREATE INDEX idx_knowledges_parse_status ON public.knowledges (parse_status);
CREATE INDEX idx_knowledges_enable_status ON public.knowledges (enable_status);
CREATE INDEX idx_knowledges_summary_status ON public.knowledges (summary_status);
CREATE INDEX idx_knowledges_folder_path
    ON public.knowledges (tenant_id, knowledge_base_id, folder_path);
CREATE INDEX idx_knowledges_kb_metadata_external_id
    ON public.knowledges (knowledge_base_id, ((metadata ->> 'external_id')::text) text_pattern_ops)
    WHERE deleted_at IS NULL;

-- ── 分块 ──────────────────────────────────────────────────────────────────
CREATE TABLE public.chunks (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    knowledge_base_id bigint NOT NULL,
    knowledge_id bigint NOT NULL,
    content text NOT NULL,
    chunk_index integer NOT NULL,
    is_enabled boolean DEFAULT true NOT NULL,
    start_at integer NOT NULL,
    end_at integer NOT NULL,
    pre_chunk_id bigint,
    next_chunk_id bigint,
    chunk_type character varying(20) DEFAULT 'text' NOT NULL,
    parent_chunk_id bigint,
    image_info text,
    relation_chunks jsonb,
    indirect_relation_chunks jsonb,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    metadata jsonb,
    tag_id bigint,
    status integer DEFAULT 0 NOT NULL,
    content_hash character varying(64),
    flags integer DEFAULT 1 NOT NULL,
    seq_id bigint DEFAULT nextval('public.chunks_seq_id_seq'::regclass) NOT NULL,
    video_info text,
    source_content text DEFAULT '' NOT NULL,
    content_revision integer DEFAULT 0 NOT NULL,
    index_status character varying(16) DEFAULT 'ready' NOT NULL,
    last_editor_id bigint,
    context_header text DEFAULT '' NOT NULL,
    CONSTRAINT pk_chunks PRIMARY KEY (id)
);

CREATE INDEX idx_chunks_tenant_kg ON public.chunks (tenant_id, knowledge_id);
CREATE INDEX idx_chunks_kb_tenant ON public.chunks (knowledge_base_id, tenant_id);
CREATE INDEX idx_chunks_knowledge_enabled
    ON public.chunks (knowledge_id, is_enabled, deleted_at);
CREATE INDEX idx_chunks_parent_id ON public.chunks (parent_chunk_id);
CREATE INDEX idx_chunks_tag ON public.chunks (tag_id);
CREATE INDEX idx_chunks_content_hash ON public.chunks (content_hash);
CREATE INDEX idx_chunks_chunk_type ON public.chunks (chunk_type);
CREATE UNIQUE INDEX uq_chunks_seq_id_active ON public.chunks (seq_id)
    WHERE deleted_at IS NULL;

-- ── 分块修订 ──────────────────────────────────────────────────────────────
CREATE TABLE public.chunk_revisions (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    knowledge_base_id bigint NOT NULL,
    knowledge_id bigint NOT NULL,
    chunk_id bigint NOT NULL,
    revision integer NOT NULL,
    content text DEFAULT '' NOT NULL,
    is_enabled boolean DEFAULT true NOT NULL,
    editor_id bigint,
    edit_source character varying(16) DEFAULT 'user' NOT NULL,
    edited_at timestamptz DEFAULT now() NOT NULL,
    created_at timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_chunk_revisions PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_chunk_revisions_chunk_revision
    ON public.chunk_revisions (chunk_id, revision);
CREATE INDEX idx_chunk_revisions_tenant_chunk
    ON public.chunk_revisions (tenant_id, chunk_id);

-- ── 向量 ──────────────────────────────────────────────────────────────────
CREATE TABLE public.embeddings (
    id bigint NOT NULL,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    source_id character varying(64) NOT NULL,
    source_type integer NOT NULL,
    chunk_id bigint,
    knowledge_id bigint,
    knowledge_base_id bigint,
    content text,
    dimension integer NOT NULL,
    embedding halfvec,
    is_enabled boolean DEFAULT true,
    tag_id bigint,
    tenant_id bigint NOT NULL,
    CONSTRAINT pk_embeddings PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_embeddings_source ON public.embeddings (source_id, source_type);
CREATE INDEX idx_embeddings_tenant_kb ON public.embeddings (tenant_id, knowledge_base_id);
CREATE INDEX idx_embeddings_knowledge_base_id ON public.embeddings (knowledge_base_id);
CREATE INDEX idx_embeddings_tag_id ON public.embeddings (tag_id);
CREATE INDEX idx_embeddings_is_enabled ON public.embeddings (is_enabled);
CREATE INDEX embeddings_embedding_idx_798
    ON public.embeddings USING hnsw (((embedding)::halfvec(798)) halfvec_cosine_ops)
    WITH (m = '16', ef_construction = '64') WHERE (dimension = 798);
CREATE INDEX embeddings_embedding_idx_1024
    ON public.embeddings USING hnsw (((embedding)::halfvec(1024)) halfvec_cosine_ops)
    WITH (m = '16', ef_construction = '64') WHERE (dimension = 1024);
CREATE INDEX embeddings_embedding_idx_3584
    ON public.embeddings USING hnsw (((embedding)::halfvec(3584)) halfvec_cosine_ops)
    WITH (m = '16', ef_construction = '64') WHERE (dimension = 3584);
CREATE INDEX embeddings_content_pgroonga ON public.embeddings
    USING pgroonga (content public.pgroonga_text_full_text_search_ops_v2)
    WITH (tokenizer = 'TokenBigramSplitSymbolAlphaDigit',
          normalizers = 'NormalizerNFKC("unify_latin_alphabet_with", true)');

-- ── 标签与关联 ────────────────────────────────────────────────────────────
CREATE TABLE public.knowledge_tags (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    knowledge_base_id bigint NOT NULL,
    name character varying(128) NOT NULL,
    color character varying(32),
    sort_order integer DEFAULT 0 NOT NULL,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    seq_id bigint DEFAULT nextval('public.knowledge_tags_seq_id_seq'::regclass) NOT NULL,
    CONSTRAINT pk_knowledge_tags PRIMARY KEY (id)
);

CREATE INDEX idx_knowledge_tags_kb ON public.knowledge_tags (tenant_id, knowledge_base_id);
CREATE UNIQUE INDEX uq_knowledge_tags_kb_name_active
    ON public.knowledge_tags (tenant_id, knowledge_base_id, name) WHERE deleted_at IS NULL;
CREATE UNIQUE INDEX uq_knowledge_tags_seq_id_active
    ON public.knowledge_tags (seq_id) WHERE deleted_at IS NULL;

CREATE TABLE public.knowledge_tag_relations (
    knowledge_id bigint NOT NULL,
    tag_id bigint NOT NULL,
    created_at timestamptz DEFAULT now(),
    tenant_id bigint NOT NULL,
    CONSTRAINT pk_knowledge_tag_relations PRIMARY KEY (knowledge_id, tag_id)
);

CREATE INDEX idx_ktr_knowledge ON public.knowledge_tag_relations (knowledge_id);
CREATE INDEX idx_ktr_tag ON public.knowledge_tag_relations (tag_id);
CREATE INDEX idx_ktr_tenant_knowledge ON public.knowledge_tag_relations (tenant_id, knowledge_id);
CREATE INDEX idx_ktr_tenant_tag ON public.knowledge_tag_relations (tenant_id, tag_id);

-- ── 处理 span（外部追踪标识保持字符串） ──────────────────────────────────
CREATE TABLE public.knowledge_processing_spans (
    id bigint NOT NULL,
    knowledge_id bigint NOT NULL,
    attempt integer DEFAULT 1 NOT NULL,
    span_id character varying(64) NOT NULL,
    parent_span_id character varying(64),
    name character varying(255) NOT NULL,
    kind character varying(16) NOT NULL,
    status character varying(16) NOT NULL,
    input jsonb,
    output jsonb,
    metadata jsonb,
    error_code character varying(64),
    error_message text,
    error_detail text,
    started_at timestamptz,
    finished_at timestamptz,
    duration_ms bigint,
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    tenant_id bigint NOT NULL,
    CONSTRAINT pk_knowledge_processing_spans PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_knowledge_processing_spans_attempt_span
    ON public.knowledge_processing_spans (knowledge_id, attempt, span_id);
CREATE INDEX idx_kpspan_knowledge_attempt
    ON public.knowledge_processing_spans (knowledge_id, attempt);
CREATE INDEX idx_kpspan_tenant_knowledge_attempt
    ON public.knowledge_processing_spans (tenant_id, knowledge_id, attempt);
CREATE INDEX idx_kpspan_status_started
    ON public.knowledge_processing_spans (status, started_at);
CREATE INDEX idx_kpspan_parent
    ON public.knowledge_processing_spans (parent_span_id) WHERE parent_span_id IS NOT NULL;

-- ── 资源（对象存储抽象） ─────────────────────────────────────────────────
CREATE TABLE public.resources (
    id bigint NOT NULL,
    handle character varying(22) NOT NULL,
    tenant_id bigint NOT NULL,
    storage_backend_id bigint,
    provider character varying(32) NOT NULL,
    physical_path text NOT NULL,
    location_hash character varying(64) NOT NULL,
    kind character varying(32) DEFAULT 'file' NOT NULL,
    mime_type character varying(255) DEFAULT '' NOT NULL,
    original_name character varying(1024) DEFAULT '' NOT NULL,
    size bigint DEFAULT 0 NOT NULL,
    content_hash character varying(64) DEFAULT '' NOT NULL,
    lifecycle character varying(16) DEFAULT 'persistent' NOT NULL,
    expires_at timestamptz,
    state character varying(16) DEFAULT 'active' NOT NULL,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    CONSTRAINT pk_resources PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_resources_handle_active ON public.resources (handle)
    WHERE deleted_at IS NULL;
CREATE UNIQUE INDEX uq_resources_tenant_location_active
    ON public.resources (tenant_id, location_hash) WHERE deleted_at IS NULL;
CREATE INDEX idx_resources_tenant ON public.resources (tenant_id);
CREATE INDEX idx_resources_backend ON public.resources (storage_backend_id);

CREATE TABLE public.resource_bindings (
    id bigint NOT NULL,
    resource_id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    owner_type character varying(32) NOT NULL,
    owner_id character varying(64) NOT NULL,
    relation character varying(32) DEFAULT 'attachment' NOT NULL,
    created_at timestamptz DEFAULT now(),
    CONSTRAINT pk_resource_bindings PRIMARY KEY (id),
    CONSTRAINT fk_resource_bindings_resource FOREIGN KEY (resource_id)
        REFERENCES public.resources (id) ON DELETE CASCADE
);

CREATE UNIQUE INDEX uq_resource_bindings_owner_relation
    ON public.resource_bindings (resource_id, owner_type, owner_id, relation);
CREATE INDEX idx_resource_bindings_owner
    ON public.resource_bindings (tenant_id, owner_type, owner_id);

CREATE TABLE public.resource_access_grants (
    id bigint NOT NULL,
    token_hash character varying(64) NOT NULL,
    resource_id bigint NOT NULL,
    access_scope character varying(16) DEFAULT 'read' NOT NULL,
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz,
    created_at timestamptz DEFAULT now(),
    tenant_id bigint NOT NULL,
    CONSTRAINT pk_resource_access_grants PRIMARY KEY (id),
    CONSTRAINT uq_resource_access_grants_token_hash UNIQUE (token_hash),
    CONSTRAINT fk_resource_access_grants_resource FOREIGN KEY (resource_id)
        REFERENCES public.resources (id) ON DELETE CASCADE
);

CREATE INDEX idx_resource_access_grants_resource
    ON public.resource_access_grants (resource_id);
CREATE INDEX idx_resource_access_grants_tenant_resource
    ON public.resource_access_grants (tenant_id, resource_id);
CREATE INDEX idx_resource_access_grants_expires
    ON public.resource_access_grants (expires_at);

-- ── 临时文档（会话上传） ─────────────────────────────────────────────────
CREATE TABLE public.temporary_documents (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    session_id bigint NOT NULL,
    resource_ref text NOT NULL,
    file_name character varying(1024) NOT NULL,
    file_type character varying(32) NOT NULL,
    mime_type character varying(255) DEFAULT '' NOT NULL,
    file_size bigint NOT NULL,
    status character varying(16) DEFAULT 'uploaded' NOT NULL,
    content text DEFAULT '' NOT NULL,
    chunks jsonb DEFAULT '[]'::jsonb NOT NULL,
    image_refs jsonb DEFAULT '[]'::jsonb NOT NULL,
    metadata jsonb DEFAULT '{}'::jsonb NOT NULL,
    processing_options jsonb DEFAULT '{}'::jsonb NOT NULL,
    token_count integer DEFAULT 0 NOT NULL,
    chunk_count integer DEFAULT 0 NOT NULL,
    error_message text DEFAULT '' NOT NULL,
    expires_at timestamptz NOT NULL,
    started_at timestamptz,
    ready_at timestamptz,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    CONSTRAINT pk_temporary_documents PRIMARY KEY (id)
);

CREATE INDEX idx_temporary_documents_scope
    ON public.temporary_documents (tenant_id, session_id);
CREATE INDEX idx_temporary_documents_status ON public.temporary_documents (status);
CREATE INDEX idx_temporary_documents_expires ON public.temporary_documents (expires_at);

-- ── Wiki ──────────────────────────────────────────────────────────────────
-- folder_id / parent_id 用 0 表示“根/无文件夹”，沿用旧 schema 的空串哨兵语义。
CREATE TABLE public.wiki_folders (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    knowledge_base_id bigint NOT NULL,
    parent_id bigint DEFAULT 0 NOT NULL,
    name character varying(255) NOT NULL,
    path character varying(1024) DEFAULT '' NOT NULL,
    depth integer DEFAULT 0 NOT NULL,
    sort_order integer DEFAULT 0 NOT NULL,
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    deleted_at timestamptz,
    CONSTRAINT pk_wiki_folders PRIMARY KEY (id)
);

CREATE INDEX idx_wiki_folders_parent
    ON public.wiki_folders (knowledge_base_id, parent_id);
CREATE UNIQUE INDEX uq_wiki_folders_parent_name_active
    ON public.wiki_folders (knowledge_base_id, parent_id, name) WHERE deleted_at IS NULL;
CREATE INDEX idx_wiki_folders_deleted_at ON public.wiki_folders (deleted_at);

CREATE TABLE public.wiki_pages (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    knowledge_base_id bigint NOT NULL,
    slug character varying(255) NOT NULL,
    title character varying(512) DEFAULT '' NOT NULL,
    page_type character varying(32) DEFAULT 'summary' NOT NULL,
    status character varying(32) DEFAULT 'published' NOT NULL,
    content text DEFAULT '' NOT NULL,
    summary text DEFAULT '' NOT NULL,
    parent_slug character varying(255) DEFAULT '' NOT NULL,
    folder_id bigint DEFAULT 0 NOT NULL,
    category_path jsonb DEFAULT '[]'::jsonb,
    wiki_path character varying(1024) DEFAULT '' NOT NULL,
    depth integer DEFAULT 0 NOT NULL,
    sort_order integer DEFAULT 0 NOT NULL,
    source_refs jsonb DEFAULT '[]'::jsonb,
    chunk_refs jsonb DEFAULT '[]'::jsonb,
    in_links jsonb DEFAULT '[]'::jsonb,
    out_links jsonb DEFAULT '[]'::jsonb,
    page_metadata jsonb DEFAULT '{}'::jsonb,
    aliases jsonb DEFAULT '[]'::jsonb,
    version integer DEFAULT 1 NOT NULL,
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    deleted_at timestamptz,
    last_edit_source character varying(16) DEFAULT '' NOT NULL,
    last_editor_id bigint,
    CONSTRAINT pk_wiki_pages PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_wiki_pages_kb_slug_active
    ON public.wiki_pages (knowledge_base_id, slug) WHERE deleted_at IS NULL;
CREATE INDEX idx_wiki_pages_folder ON public.wiki_pages (knowledge_base_id, folder_id);
CREATE INDEX idx_wiki_pages_folder_id ON public.wiki_pages (folder_id);
CREATE INDEX idx_wiki_pages_kb_id ON public.wiki_pages (knowledge_base_id);
CREATE INDEX idx_wiki_pages_page_type ON public.wiki_pages (knowledge_base_id, page_type);
CREATE INDEX idx_wiki_pages_parent_slug ON public.wiki_pages (knowledge_base_id, parent_slug);
CREATE INDEX idx_wiki_pages_tenant_id ON public.wiki_pages (tenant_id);
CREATE INDEX idx_wiki_pages_tree
    ON public.wiki_pages (knowledge_base_id, page_type, wiki_path, sort_order, title);
CREATE INDEX idx_wiki_pages_fulltext ON public.wiki_pages
    USING gin (to_tsvector('simple', (COALESCE(title, '')::text || ' ' || COALESCE(content, ''::text))));
CREATE INDEX idx_wiki_pages_title_trgm ON public.wiki_pages
    USING gin (lower(title::text) gin_trgm_ops);
CREATE INDEX idx_wiki_pages_source_refs
    ON public.wiki_pages USING gin (source_refs jsonb_path_ops);
CREATE INDEX idx_wiki_pages_source_refs_text ON public.wiki_pages
    USING gin (to_tsvector('simple', source_refs::text));
CREATE INDEX idx_wiki_pages_deleted_at ON public.wiki_pages (deleted_at);

CREATE TABLE public.wiki_page_revisions (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    knowledge_base_id bigint NOT NULL,
    page_id bigint NOT NULL,
    slug character varying(255) NOT NULL,
    version integer NOT NULL,
    title character varying(512) DEFAULT '' NOT NULL,
    page_type character varying(32) DEFAULT 'summary' NOT NULL,
    status character varying(32) DEFAULT 'published' NOT NULL,
    content text DEFAULT '' NOT NULL,
    summary text DEFAULT '' NOT NULL,
    aliases jsonb DEFAULT '[]'::jsonb,
    edit_source character varying(16) DEFAULT '' NOT NULL,
    editor_id bigint,
    edited_at timestamptz DEFAULT now() NOT NULL,
    created_at timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_wiki_page_revisions PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_wiki_page_revisions_page_version
    ON public.wiki_page_revisions (page_id, version);
CREATE INDEX idx_wiki_page_revisions_kb_slug
    ON public.wiki_page_revisions (knowledge_base_id, slug);

CREATE TABLE public.wiki_page_issues (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    knowledge_base_id bigint NOT NULL,
    slug character varying(255) NOT NULL,
    issue_type character varying(50) NOT NULL,
    description text NOT NULL,
    suspected_knowledge_ids jsonb,
    status character varying(20) DEFAULT 'pending' NOT NULL,
    reported_by character varying(100) NOT NULL,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    CONSTRAINT pk_wiki_page_issues PRIMARY KEY (id)
);

CREATE INDEX idx_wiki_page_issues_knowledge_base_id
    ON public.wiki_page_issues (knowledge_base_id);
CREATE INDEX idx_wiki_page_issues_slug ON public.wiki_page_issues (slug);
CREATE INDEX idx_wiki_page_issues_status ON public.wiki_page_issues (status);
CREATE INDEX idx_wiki_page_issues_tenant_id ON public.wiki_page_issues (tenant_id);

-- ── 源文件：30_session_agent_channel.sql ──────────────────────────────────────────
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

-- ── 源文件：40_mcp_datasource_storage.sql ──────────────────────────────────────────
-- =============================================================================
-- 40_mcp_datasource_storage.sql —— MCP 服务/元数据/OAuth/审批、数据源、
-- 同步日志、存储后端。
-- 代理键与内部对象引用统一 bigint；MCP 外部身份（client_id/principal）保持字符串。
-- =============================================================================

SET search_path = public, pg_catalog;

-- ── MCP 服务 ──────────────────────────────────────────────────────────────
CREATE FUNCTION public.update_mcp_services_updated_at() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    NEW.updated_at = CURRENT_TIMESTAMP;
    RETURN NEW;
END;
$$;

CREATE TABLE public.mcp_services (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    enabled boolean DEFAULT true,
    transport_type character varying(50) NOT NULL,
    url character varying(512),
    headers jsonb,
    auth_config jsonb,
    advanced_config jsonb,
    stdio_config jsonb,
    env_vars jsonb,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    is_builtin boolean DEFAULT false NOT NULL,
    usage_instructions text DEFAULT '' NOT NULL,
    CONSTRAINT pk_mcp_services PRIMARY KEY (id)
);

CREATE INDEX idx_mcp_services_tenant_id ON public.mcp_services (tenant_id);
CREATE INDEX idx_mcp_services_enabled ON public.mcp_services (enabled);
CREATE INDEX idx_mcp_services_is_builtin ON public.mcp_services (is_builtin);
CREATE INDEX idx_mcp_services_deleted_at ON public.mcp_services (deleted_at);

CREATE TRIGGER trigger_mcp_services_updated_at
    BEFORE UPDATE ON public.mcp_services
    FOR EACH ROW EXECUTE FUNCTION public.update_mcp_services_updated_at();

CREATE TABLE public.mcp_metadata (
    tenant_id bigint NOT NULL,
    service_id bigint NOT NULL,
    principal character varying(255) DEFAULT '' NOT NULL,
    config_fingerprint character varying(64) NOT NULL,
    tools jsonb NOT NULL,
    instructions text DEFAULT '' NOT NULL,
    server_name text DEFAULT '' NOT NULL,
    server_version text DEFAULT '' NOT NULL,
    server_description text DEFAULT '' NOT NULL,
    synced_at timestamptz NOT NULL,
    CONSTRAINT pk_mcp_metadata PRIMARY KEY (tenant_id, service_id, principal),
    CONSTRAINT fk_mcp_metadata_service FOREIGN KEY (service_id)
        REFERENCES public.mcp_services (id) ON DELETE CASCADE
);

CREATE TABLE public.mcp_oauth_clients (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    service_id bigint NOT NULL,
    client_id character varying(512) NOT NULL,
    client_secret text,
    redirect_uri character varying(1024),
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_mcp_oauth_clients PRIMARY KEY (id),
    CONSTRAINT fk_mcp_oauth_clients_service FOREIGN KEY (service_id)
        REFERENCES public.mcp_services (id) ON DELETE CASCADE
);

CREATE UNIQUE INDEX uq_mcp_oauth_clients_tenant_service
    ON public.mcp_oauth_clients (tenant_id, service_id);
CREATE INDEX idx_mcp_oauth_clients_service_id ON public.mcp_oauth_clients (service_id);

CREATE TABLE public.mcp_oauth_tokens (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    user_id character varying(512) NOT NULL,
    service_id bigint NOT NULL,
    access_token text,
    refresh_token text,
    token_type character varying(32),
    expires_at timestamptz,
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    principal_type character varying(32) NOT NULL,
    principal_id character varying(512) NOT NULL,
    refresh_lease_id character varying(36),
    refresh_lease_until timestamptz,
    CONSTRAINT pk_mcp_oauth_tokens PRIMARY KEY (id),
    CONSTRAINT fk_mcp_oauth_tokens_service FOREIGN KEY (service_id)
        REFERENCES public.mcp_services (id) ON DELETE CASCADE
);

CREATE UNIQUE INDEX uq_mcp_oauth_tokens_tenant_principal_service
    ON public.mcp_oauth_tokens (tenant_id, principal_type, principal_id, service_id);
CREATE INDEX idx_mcp_oauth_tokens_service_id ON public.mcp_oauth_tokens (service_id);
CREATE INDEX idx_mcp_oauth_tokens_user_id ON public.mcp_oauth_tokens (user_id);
CREATE INDEX idx_mcp_oauth_tokens_principal
    ON public.mcp_oauth_tokens (principal_type, principal_id);

CREATE TABLE public.mcp_tool_approvals (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    service_id bigint NOT NULL,
    tool_name character varying(512) NOT NULL,
    require_approval boolean DEFAULT false NOT NULL,
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    CONSTRAINT pk_mcp_tool_approvals PRIMARY KEY (id),
    CONSTRAINT fk_mcp_tool_approvals_service FOREIGN KEY (service_id)
        REFERENCES public.mcp_services (id) ON DELETE CASCADE
);

CREATE UNIQUE INDEX uq_mcp_tool_approvals_tenant_service_tool
    ON public.mcp_tool_approvals (tenant_id, service_id, tool_name);
CREATE INDEX idx_mcp_tool_approvals_service_id ON public.mcp_tool_approvals (service_id);

-- ── 数据源与同步日志 ─────────────────────────────────────────────────────
CREATE TABLE public.data_sources (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    knowledge_base_id bigint NOT NULL,
    name character varying(255) NOT NULL,
    type character varying(50) NOT NULL,
    config jsonb,
    sync_schedule character varying(100),
    sync_mode character varying(20) DEFAULT 'incremental',
    status character varying(32) DEFAULT 'active',
    conflict_strategy character varying(32) DEFAULT 'overwrite',
    sync_deletions boolean DEFAULT true,
    last_sync_at timestamptz,
    last_sync_cursor jsonb,
    last_sync_result jsonb,
    error_message text,
    sync_log_retention_days integer DEFAULT 30,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    CONSTRAINT pk_data_sources PRIMARY KEY (id)
);

CREATE INDEX idx_data_sources_tenant_id ON public.data_sources (tenant_id);
CREATE INDEX idx_data_sources_knowledge_base_id ON public.data_sources (knowledge_base_id);
CREATE INDEX idx_data_sources_status ON public.data_sources (status);
CREATE INDEX idx_data_sources_type ON public.data_sources (type);
CREATE INDEX idx_data_sources_deleted_at ON public.data_sources (deleted_at);

CREATE TABLE public.sync_logs (
    id bigint NOT NULL,
    data_source_id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    status character varying(32) NOT NULL,
    started_at timestamptz DEFAULT now(),
    finished_at timestamptz,
    items_total integer DEFAULT 0,
    items_created integer DEFAULT 0,
    items_updated integer DEFAULT 0,
    items_deleted integer DEFAULT 0,
    items_skipped integer DEFAULT 0,
    items_failed integer DEFAULT 0,
    error_message text,
    result jsonb,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    CONSTRAINT pk_sync_logs PRIMARY KEY (id),
    CONSTRAINT fk_sync_logs_data_source FOREIGN KEY (data_source_id)
        REFERENCES public.data_sources (id) ON DELETE CASCADE
);

CREATE INDEX idx_sync_logs_data_source_id ON public.sync_logs (data_source_id);
CREATE INDEX idx_sync_logs_started_at ON public.sync_logs (started_at);
CREATE INDEX idx_sync_logs_status ON public.sync_logs (status);
CREATE INDEX idx_sync_logs_tenant_id ON public.sync_logs (tenant_id);

-- ── 存储后端 ──────────────────────────────────────────────────────────────
CREATE TABLE public.storage_backends (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    name character varying(255) NOT NULL,
    provider character varying(32) NOT NULL,
    config jsonb DEFAULT '{}'::jsonb NOT NULL,
    source character varying(16) DEFAULT 'user' NOT NULL,
    status character varying(16) DEFAULT 'active' NOT NULL,
    legacy_alias boolean DEFAULT false NOT NULL,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    CONSTRAINT pk_storage_backends PRIMARY KEY (id)
);

CREATE INDEX idx_storage_backends_tenant ON public.storage_backends (tenant_id);
CREATE UNIQUE INDEX uq_storage_backends_name_active
    ON public.storage_backends (tenant_id, name) WHERE deleted_at IS NULL;
CREATE UNIQUE INDEX uq_storage_backends_legacy_alias
    ON public.storage_backends (tenant_id, provider)
    WHERE deleted_at IS NULL AND legacy_alias = true;

-- ── 源文件：50_memory_favorite_task.sql ──────────────────────────────────────────
-- =============================================================================
-- 50_memory_favorite_task.sql —— 记忆（主体/条目/向量/亲和/墓碑/主题/抽取进度）、
-- 用户收藏、任务待办/死信。
-- subject_id 是外部主体命名空间，保持字符串；内部对象引用统一 bigint。
-- =============================================================================

SET search_path = public, pg_catalog;

-- ── 记忆主体 ──────────────────────────────────────────────────────────────
CREATE TABLE public.memory_subjects (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    subject_id character varying(512) NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    block_text text DEFAULT '' NOT NULL,
    block_updated_at timestamptz,
    item_count integer DEFAULT 0 NOT NULL,
    last_extracted_at timestamptz,
    extract_cursor timestamptz,
    pending_sessions jsonb,
    extract_scheduled_at timestamptz,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    consolidated_at timestamptz,
    forced_consolidated_at timestamptz,
    extraction_state jsonb,
    CONSTRAINT pk_memory_subjects PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_memory_subjects_scope
    ON public.memory_subjects (tenant_id, subject_id);

-- ── 记忆条目 ──────────────────────────────────────────────────────────────
CREATE TABLE public.memory_items (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    subject_id character varying(512) NOT NULL,
    kind character varying(32) NOT NULL,
    content text NOT NULL,
    topic character varying(255) DEFAULT '' NOT NULL,
    normalized_key character varying(255) DEFAULT '' NOT NULL,
    importance smallint DEFAULT 3 NOT NULL,
    origin character varying(16) DEFAULT 'extracted' NOT NULL,
    status character varying(16) DEFAULT 'active' NOT NULL,
    source_session_id bigint,
    source_message_id bigint,
    valid_from timestamptz DEFAULT now() NOT NULL,
    invalid_at timestamptz,
    expires_at timestamptz,
    superseded_by bigint,
    last_used_at timestamptz,
    use_count integer DEFAULT 0 NOT NULL,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    replaces_id bigint,
    CONSTRAINT pk_memory_items PRIMARY KEY (id)
);

CREATE INDEX idx_memory_items_key
    ON public.memory_items (tenant_id, subject_id, normalized_key);
CREATE INDEX idx_memory_items_scope
    ON public.memory_items (tenant_id, subject_id, status);
CREATE INDEX idx_memory_replaces
    ON public.memory_items (tenant_id, subject_id, replaces_id, status);

-- ── 记忆向量（一条条目一行） ─────────────────────────────────────────────
CREATE TABLE public.memory_item_embeddings (
    item_id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    subject_id character varying(512) NOT NULL,
    model_id bigint,
    dims integer DEFAULT 0 NOT NULL,
    vector bytea,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    embedding halfvec,
    CONSTRAINT pk_memory_item_embeddings PRIMARY KEY (item_id)
);

CREATE INDEX idx_mem_emb_scope
    ON public.memory_item_embeddings (tenant_id, subject_id);
CREATE INDEX idx_mem_emb_search
    ON public.memory_item_embeddings (tenant_id, subject_id, model_id, dims);

-- ── 记忆-文档亲和 ────────────────────────────────────────────────────────
CREATE TABLE public.memory_doc_affinity (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    subject_id character varying(512) NOT NULL,
    knowledge_id bigint NOT NULL,
    knowledge_base_id bigint,
    title character varying(512) DEFAULT '' NOT NULL,
    hits integer DEFAULT 0 NOT NULL,
    last_used_at timestamptz,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    CONSTRAINT pk_memory_doc_affinity PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_memory_doc_affinity_scope
    ON public.memory_doc_affinity (tenant_id, subject_id, knowledge_id);

-- ── 记忆墓碑 ──────────────────────────────────────────────────────────────
CREATE TABLE public.memory_tombstones (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    subject_id character varying(512) NOT NULL,
    topic character varying(255) DEFAULT '' NOT NULL,
    fingerprint character varying(64) NOT NULL,
    source_message_id bigint,
    created_at timestamptz DEFAULT now(),
    CONSTRAINT pk_memory_tombstones PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_memory_tombstones_fingerprint
    ON public.memory_tombstones (tenant_id, subject_id, fingerprint);
CREATE INDEX idx_memory_tombstones_scope
    ON public.memory_tombstones (tenant_id, subject_id);

-- ── 记忆主题统计 ──────────────────────────────────────────────────────────
CREATE TABLE public.memory_topic_stats (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    subject_id character varying(512) NOT NULL,
    normalized_key character varying(255) NOT NULL,
    topic character varying(255) DEFAULT '' NOT NULL,
    hits integer DEFAULT 0 NOT NULL,
    last_seen_at timestamptz,
    promoted_at timestamptz,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    aliases jsonb DEFAULT '[]'::jsonb NOT NULL,
    CONSTRAINT pk_memory_topic_stats PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_memory_topic_stats_scope
    ON public.memory_topic_stats (tenant_id, subject_id, normalized_key);

-- ── 记忆抽取进度（复合主键；游标是消息 ID） ─────────────────────────────
CREATE TABLE public.memory_extraction_sessions (
    tenant_id bigint NOT NULL,
    subject_id character varying(512) NOT NULL,
    session_id bigint NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    cursor_at timestamptz,
    cursor_id bigint,
    pending boolean DEFAULT false NOT NULL,
    failure_count integer DEFAULT 0 NOT NULL,
    failure_code character varying(64) DEFAULT '' NOT NULL,
    failed_from_at timestamptz,
    failed_from_id bigint,
    failed_to_at timestamptz,
    failed_to_id bigint,
    failed_at timestamptz,
    updated_at timestamptz NOT NULL,
    CONSTRAINT pk_memory_extraction_sessions PRIMARY KEY (tenant_id, subject_id, session_id)
);

CREATE INDEX idx_memory_extraction_pending
    ON public.memory_extraction_sessions
       (tenant_id, subject_id, pending, updated_at, session_id);

-- ── 用户收藏（复合主键；user_id 是公共主体键） ──────────────────────────
CREATE TABLE public.user_kb_pins (
    tenant_id bigint NOT NULL,
    user_id character varying(36) NOT NULL,
    knowledge_base_id bigint NOT NULL,
    pinned_at timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_user_kb_pins PRIMARY KEY (tenant_id, user_id, knowledge_base_id)
);

CREATE INDEX idx_user_kb_pins_user_tenant_pinned_at
    ON public.user_kb_pins (tenant_id, user_id, pinned_at DESC);

CREATE TABLE public.user_resource_favorites (
    user_id character varying(36) NOT NULL,
    tenant_id bigint NOT NULL,
    resource_type character varying(16) NOT NULL,
    resource_id bigint NOT NULL,
    created_at timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_user_resource_favorites
        PRIMARY KEY (user_id, tenant_id, resource_type, resource_id)
);

CREATE INDEX idx_user_resource_favorites_tenant_id
    ON public.user_resource_favorites (tenant_id);
CREATE INDEX idx_user_resource_favorites_user_tenant_type_created_at
    ON public.user_resource_favorites (user_id, tenant_id, resource_type, created_at DESC);

-- ── 任务待办 / 死信（payload 里的 ID 仍为字符串） ───────────────────────
CREATE TABLE public.task_pending_ops (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    task_type character varying(64) NOT NULL,
    scope character varying(32) NOT NULL,
    scope_id character varying(64) NOT NULL,
    op character varying(32) NOT NULL,
    dedup_key character varying(128) DEFAULT '' NOT NULL,
    payload jsonb DEFAULT '{}'::jsonb NOT NULL,
    fail_count integer DEFAULT 0 NOT NULL,
    enqueued_at timestamptz DEFAULT now() NOT NULL,
    claimed_at timestamptz,
    CONSTRAINT pk_task_pending_ops PRIMARY KEY (id)
);

CREATE INDEX idx_task_pending_ops_tenant ON public.task_pending_ops (tenant_id);
CREATE INDEX idx_task_pending_ops_scope
    ON public.task_pending_ops (task_type, scope, scope_id, id);

CREATE TABLE public.task_dead_letters (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    task_type character varying(64) NOT NULL,
    scope character varying(32) NOT NULL,
    scope_id character varying(64) NOT NULL,
    related_id character varying(64) DEFAULT '' NOT NULL,
    payload jsonb NOT NULL,
    last_error text DEFAULT '' NOT NULL,
    fail_count integer NOT NULL,
    failed_at timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_task_dead_letters PRIMARY KEY (id)
);

CREATE INDEX idx_task_dead_letters_tenant
    ON public.task_dead_letters (tenant_id, failed_at DESC);
CREATE INDEX idx_task_dead_letters_task_type
    ON public.task_dead_letters (task_type, failed_at DESC);
CREATE INDEX idx_task_dead_letters_scope
    ON public.task_dead_letters (scope, scope_id, failed_at DESC);

-- ── 源文件：60_model_vectorstore_websearch.sql ──────────────────────────────────────────
-- =============================================================================
-- 60_model_vectorstore_websearch.sql —— 模型目录、向量库、网页搜索提供方。
-- models.id 改雪花 bigint；models.code 是运维/内置 YAML 的稳定自然键。
-- =============================================================================

SET search_path = public, pg_catalog;

CREATE TABLE public.models (
    id bigint NOT NULL,
    code character varying(64) NOT NULL,
    tenant_id bigint NOT NULL,
    name character varying(255) NOT NULL,
    display_name character varying(255) DEFAULT '' NOT NULL,
    type character varying(50) NOT NULL,
    source character varying(50) NOT NULL,
    description text,
    parameters jsonb NOT NULL,
    is_default boolean DEFAULT false NOT NULL,
    status character varying(50) DEFAULT 'active' NOT NULL,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    is_builtin boolean DEFAULT false NOT NULL,
    managed_by character varying(32) DEFAULT '' NOT NULL,
    CONSTRAINT pk_models PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_models_tenant_code_active
    ON public.models (tenant_id, code) WHERE deleted_at IS NULL;
CREATE INDEX idx_models_type ON public.models (type);
CREATE INDEX idx_models_source ON public.models (source);
CREATE INDEX idx_models_is_builtin ON public.models (is_builtin);
CREATE INDEX idx_models_managed_by_yaml ON public.models (managed_by)
    WHERE managed_by <> '';

CREATE TABLE public.vector_stores (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    engine_type character varying(50) NOT NULL,
    connection_config jsonb DEFAULT '{}'::jsonb NOT NULL,
    index_config jsonb DEFAULT '{}'::jsonb NOT NULL,
    tenant_id bigint NOT NULL,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    CONSTRAINT pk_vector_stores PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_vector_stores_name_tenant_active
    ON public.vector_stores (name, tenant_id) WHERE deleted_at IS NULL;
CREATE INDEX idx_vector_stores_tenant_id ON public.vector_stores (tenant_id);
CREATE INDEX idx_vector_stores_engine_type ON public.vector_stores (engine_type);
CREATE INDEX idx_vector_stores_deleted_at ON public.vector_stores (deleted_at);

CREATE TABLE public.web_search_providers (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    name character varying(255) NOT NULL,
    provider character varying(50) NOT NULL,
    description text,
    parameters jsonb,
    is_default boolean DEFAULT false,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    CONSTRAINT pk_web_search_providers PRIMARY KEY (id)
);

CREATE INDEX idx_web_search_providers_tenant_id ON public.web_search_providers (tenant_id);
CREATE INDEX idx_web_search_providers_provider ON public.web_search_providers (provider);
CREATE INDEX idx_web_search_providers_deleted_at ON public.web_search_providers (deleted_at);

-- ── 源文件：90_rls.sql ──────────────────────────────────────────
-- =============================================================================
-- 90_rls.sql —— 由 scripts/gen-rls-policies.py 从
-- scripts/tenant-table-classification.json 生成；不要手改。
-- 57 表 FORCE RLS + A/B/C/D 策略 + ragagent_owner/app/tool 授权。
-- =============================================================================

-- ── 角色（幂等：不存在才创建；已存在只收紧危险属性，不动 LOGIN/密码） ──
DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ragagent_owner') THEN
    CREATE ROLE ragagent_owner NOLOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ragagent_app') THEN
    CREATE ROLE ragagent_app NOLOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE;
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ragagent_tool') THEN
    CREATE ROLE ragagent_tool NOLOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE;
  END IF;
END $$;

ALTER ROLE ragagent_owner NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE;
ALTER ROLE ragagent_app NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE;
ALTER ROLE ragagent_tool NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE;

DO $$
BEGIN
  EXECUTE format('GRANT CONNECT ON DATABASE %I TO ragagent_owner, ragagent_app, ragagent_tool', current_database());
END $$;
GRANT USAGE ON SCHEMA public TO ragagent_owner, ragagent_app, ragagent_tool;

-- ── 策略辅助函数（SECURITY INVOKER；tool 不在 system 名单内） ──
CREATE OR REPLACE FUNCTION public.ragagent_system_scope() RETURNS boolean
LANGUAGE sql STABLE SECURITY INVOKER AS $$
  SELECT coalesce(current_setting('app.tenant_id', true), '') = 'system'
     AND current_user IN ('ragagent_app', 'ragagent_owner')
$$;

CREATE OR REPLACE FUNCTION public.ragagent_tenant_id() RETURNS bigint
LANGUAGE sql STABLE SECURITY INVOKER AS $$
  SELECT CASE
    WHEN coalesce(current_setting('app.tenant_id', true), '') IN ('', 'system') THEN NULL
    ELSE current_setting('app.tenant_id', true)::bigint
  END
$$;

REVOKE ALL ON FUNCTION public.ragagent_system_scope() FROM PUBLIC;
REVOKE ALL ON FUNCTION public.ragagent_tenant_id() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.ragagent_system_scope() TO ragagent_owner, ragagent_app, ragagent_tool;
GRANT EXECUTE ON FUNCTION public.ragagent_tenant_id() TO ragagent_owner, ragagent_app, ragagent_tool;

-- ── A 类：普通直接租户表（tenant_id = 当前租户 OR 合法 system） ──
ALTER TABLE public.audit_logs ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.audit_logs FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.audit_logs FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.chunk_revisions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.chunk_revisions FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.chunk_revisions FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.chunks ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.chunks FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.chunks FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.customers ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.customers FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.customers FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.data_sources ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.data_sources FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.data_sources FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.embed_channels ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.embed_channels FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.embed_channels FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.embeddings ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.embeddings FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.embeddings FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.im_channel_sessions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.im_channel_sessions FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.im_channel_sessions FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.im_channels ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.im_channels FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.im_channels FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.knowledge_bases ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.knowledge_bases FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.knowledge_bases FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.knowledge_processing_spans ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.knowledge_processing_spans FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.knowledge_processing_spans FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.knowledge_tag_relations ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.knowledge_tag_relations FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.knowledge_tag_relations FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.knowledge_tags ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.knowledge_tags FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.knowledge_tags FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.knowledges ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.knowledges FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.knowledges FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.mcp_metadata ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.mcp_metadata FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.mcp_metadata FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.mcp_oauth_clients ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.mcp_oauth_clients FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.mcp_oauth_clients FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.mcp_oauth_tokens ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.mcp_oauth_tokens FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.mcp_oauth_tokens FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.mcp_tool_approvals ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.mcp_tool_approvals FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.mcp_tool_approvals FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.memory_doc_affinity ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.memory_doc_affinity FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.memory_doc_affinity FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.memory_extraction_sessions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.memory_extraction_sessions FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.memory_extraction_sessions FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.memory_item_embeddings ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.memory_item_embeddings FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.memory_item_embeddings FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.memory_items ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.memory_items FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.memory_items FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.memory_subjects ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.memory_subjects FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.memory_subjects FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.memory_tombstones ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.memory_tombstones FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.memory_tombstones FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.memory_topic_stats ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.memory_topic_stats FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.memory_topic_stats FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.message_suggestion_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.message_suggestion_events FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.message_suggestion_events FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.message_suggestion_sets ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.message_suggestion_sets FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.message_suggestion_sets FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.messages ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.messages FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.messages FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.resource_access_grants ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.resource_access_grants FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.resource_access_grants FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.resource_bindings ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.resource_bindings FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.resource_bindings FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.resources ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.resources FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.resources FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.sessions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.sessions FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.sessions FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.storage_backends ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.storage_backends FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.storage_backends FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.sync_logs ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.sync_logs FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.sync_logs FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.task_dead_letters ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.task_dead_letters FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.task_dead_letters FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.task_pending_ops ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.task_pending_ops FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.task_pending_ops FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.temporary_documents ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.temporary_documents FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.temporary_documents FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.tenant_api_keys ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.tenant_api_keys FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.tenant_api_keys FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.tenant_invitations ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.tenant_invitations FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.tenant_invitations FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.tenant_members ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.tenant_members FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.tenant_members FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.user_kb_pins ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.user_kb_pins FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.user_kb_pins FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.user_resource_favorites ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.user_resource_favorites FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.user_resource_favorites FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.vector_stores ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.vector_stores FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.vector_stores FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.web_search_providers ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.web_search_providers FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.web_search_providers FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.wiki_folders ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.wiki_folders FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.wiki_folders FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.wiki_page_issues ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.wiki_page_issues FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.wiki_page_issues FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.wiki_page_revisions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.wiki_page_revisions FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.wiki_page_revisions FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

ALTER TABLE public.wiki_pages ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.wiki_pages FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.wiki_pages FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());


-- ── B 类：平台内置目录共享读表（读含内置；写只允许本租户非内置） ──
ALTER TABLE public.custom_agents ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.custom_agents FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_directory_read ON public.custom_agents FOR SELECT
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id() OR is_builtin);
CREATE POLICY tenant_directory_insert ON public.custom_agents FOR INSERT
  WITH CHECK (public.ragagent_system_scope() OR (tenant_id = public.ragagent_tenant_id() AND NOT is_builtin));
CREATE POLICY tenant_directory_update ON public.custom_agents FOR UPDATE
  USING (public.ragagent_system_scope() OR (tenant_id = public.ragagent_tenant_id() AND NOT is_builtin))
  WITH CHECK (public.ragagent_system_scope() OR (tenant_id = public.ragagent_tenant_id() AND NOT is_builtin));
CREATE POLICY tenant_directory_delete ON public.custom_agents FOR DELETE
  USING (public.ragagent_system_scope() OR (tenant_id = public.ragagent_tenant_id() AND NOT is_builtin));

ALTER TABLE public.mcp_services ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.mcp_services FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_directory_read ON public.mcp_services FOR SELECT
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id() OR is_builtin);
CREATE POLICY tenant_directory_insert ON public.mcp_services FOR INSERT
  WITH CHECK (public.ragagent_system_scope() OR (tenant_id = public.ragagent_tenant_id() AND NOT is_builtin));
CREATE POLICY tenant_directory_update ON public.mcp_services FOR UPDATE
  USING (public.ragagent_system_scope() OR (tenant_id = public.ragagent_tenant_id() AND NOT is_builtin))
  WITH CHECK (public.ragagent_system_scope() OR (tenant_id = public.ragagent_tenant_id() AND NOT is_builtin));
CREATE POLICY tenant_directory_delete ON public.mcp_services FOR DELETE
  USING (public.ragagent_system_scope() OR (tenant_id = public.ragagent_tenant_id() AND NOT is_builtin));

ALTER TABLE public.models ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.models FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_directory_read ON public.models FOR SELECT
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id() OR is_builtin);
CREATE POLICY tenant_directory_insert ON public.models FOR INSERT
  WITH CHECK (public.ragagent_system_scope() OR (tenant_id = public.ragagent_tenant_id() AND NOT is_builtin));
CREATE POLICY tenant_directory_update ON public.models FOR UPDATE
  USING (public.ragagent_system_scope() OR (tenant_id = public.ragagent_tenant_id() AND NOT is_builtin))
  WITH CHECK (public.ragagent_system_scope() OR (tenant_id = public.ragagent_tenant_id() AND NOT is_builtin));
CREATE POLICY tenant_directory_delete ON public.models FOR DELETE
  USING (public.ragagent_system_scope() OR (tenant_id = public.ragagent_tenant_id() AND NOT is_builtin));

ALTER TABLE public.skills ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.skills FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_directory_read ON public.skills FOR SELECT
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id() OR tenant_id IS NULL);
CREATE POLICY tenant_directory_insert ON public.skills FOR INSERT
  WITH CHECK (public.ragagent_system_scope() OR (tenant_id = public.ragagent_tenant_id() AND tenant_id IS NOT NULL));
CREATE POLICY tenant_directory_update ON public.skills FOR UPDATE
  USING (public.ragagent_system_scope() OR (tenant_id = public.ragagent_tenant_id() AND tenant_id IS NOT NULL))
  WITH CHECK (public.ragagent_system_scope() OR (tenant_id = public.ragagent_tenant_id() AND tenant_id IS NOT NULL));
CREATE POLICY tenant_directory_delete ON public.skills FOR DELETE
  USING (public.ragagent_system_scope() OR (tenant_id = public.ragagent_tenant_id() AND tenant_id IS NOT NULL));


-- ── C 类：租户主体表（键是 id） ──
ALTER TABLE public.tenants ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.tenants FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.tenants FOR ALL
  USING (public.ragagent_system_scope() OR id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR id = public.ragagent_tenant_id());


-- ── D 类：全局身份/安全元数据（system-only） ──
ALTER TABLE public.auth_tokens ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.auth_tokens FORCE ROW LEVEL SECURITY;
CREATE POLICY system_only ON public.auth_tokens FOR ALL
  USING (public.ragagent_system_scope())
  WITH CHECK (public.ragagent_system_scope());

ALTER TABLE public.passports ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.passports FORCE ROW LEVEL SECURITY;
CREATE POLICY system_only ON public.passports FOR ALL
  USING (public.ragagent_system_scope())
  WITH CHECK (public.ragagent_system_scope());

ALTER TABLE public.system_settings ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.system_settings FORCE ROW LEVEL SECURITY;
CREATE POLICY system_only ON public.system_settings FOR ALL
  USING (public.ragagent_system_scope())
  WITH CHECK (public.ragagent_system_scope());

ALTER TABLE public.users ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.users FORCE ROW LEVEL SECURITY;
CREATE POLICY system_only ON public.users FOR ALL
  USING (public.ragagent_system_scope())
  WITH CHECK (public.ragagent_system_scope());

-- ── 授权：app 全表 DML + 序列；tool 只读三表 ──
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO ragagent_owner, ragagent_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO ragagent_owner, ragagent_app;
GRANT SELECT ON public.knowledge_bases, public.knowledges, public.chunks TO ragagent_tool;
DO $$
BEGIN
  IF to_regclass('public.flyway_schema_history') IS NOT NULL THEN
    REVOKE INSERT, UPDATE, DELETE ON public.flyway_schema_history FROM ragagent_app;
  END IF;
END $$;
