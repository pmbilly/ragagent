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