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