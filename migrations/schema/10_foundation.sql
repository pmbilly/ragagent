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