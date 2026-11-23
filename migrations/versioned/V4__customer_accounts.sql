-- C 端客户域：全局身份（passports）与租户内客户（customers）。
-- 身份与租户解耦：同一个自然人在多个租户各有一条 customers 记录，passports 只按 kind+identifier 唯一。
-- 隔离口径：customers 带 tenant_id，读写一律经 TenantContext 限定租户；行级安全随 RLS 全量批统一上。

CREATE TABLE public.passports (
    id character varying(36) DEFAULT public.uuid_generate_v4() NOT NULL,
    kind character varying(16) NOT NULL,
    identifier character varying(255) NOT NULL,
    credential_hash character varying(255),
    status character varying(16) DEFAULT 'active'::character varying NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    deleted_at timestamp with time zone
);

ALTER TABLE ONLY public.passports
    ADD CONSTRAINT passports_pkey PRIMARY KEY (id);

-- 同一 kind + identifier 只能有一个有效身份；软删后允许重新注册。
CREATE UNIQUE INDEX idx_passports_kind_identifier
    ON public.passports USING btree (kind, identifier)
    WHERE ((deleted_at IS NULL));

CREATE TABLE public.customers (
    id character varying(36) DEFAULT public.uuid_generate_v4() NOT NULL,
    tenant_id integer NOT NULL,
    passport_id character varying(36) NOT NULL,
    display_name character varying(255),
    avatar character varying(500),
    status character varying(16) DEFAULT 'active'::character varying NOT NULL,
    quota jsonb DEFAULT '{}'::jsonb NOT NULL,
    created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    deleted_at timestamp with time zone
);

ALTER TABLE ONLY public.customers
    ADD CONSTRAINT customers_pkey PRIMARY KEY (id);

-- 一人在一租户只有一个客户档案；删除（软删）后同一身份再登录会新建。
CREATE UNIQUE INDEX idx_customers_tenant_passport
    ON public.customers USING btree (tenant_id, passport_id)
    WHERE ((deleted_at IS NULL));

-- 客户管理列表：按租户 + 状态过滤，最近创建在前。
CREATE INDEX idx_customers_tenant_status
    ON public.customers USING btree (tenant_id, status, created_at DESC)
    WHERE ((deleted_at IS NULL));
