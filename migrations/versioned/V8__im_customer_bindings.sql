-- IM 账号 ↔ 客户档案绑定：绑定后 IM 会话的记忆主体升级为 customer:<id>，与 widget/console 客户态互通。
-- 绑定码只存 HMAC（6 位数字不落明文），一次使用、10 分钟过期。
-- 两张表均为 A 类租户表（tenant_id + tenant_isolation）。

CREATE TABLE public.im_customer_bindings (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    platform character varying(32) NOT NULL,
    openid character varying(255) NOT NULL,
    customer_id bigint NOT NULL,
    bound_at timestamptz DEFAULT now() NOT NULL,
    deleted_at timestamptz,
    CONSTRAINT pk_im_customer_bindings PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_im_customer_bindings_active
    ON public.im_customer_bindings (tenant_id, platform, openid) WHERE deleted_at IS NULL;
CREATE INDEX idx_im_customer_bindings_customer
    ON public.im_customer_bindings (tenant_id, customer_id) WHERE deleted_at IS NULL;

ALTER TABLE public.im_customer_bindings ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.im_customer_bindings FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.im_customer_bindings FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

GRANT SELECT, INSERT, UPDATE, DELETE ON public.im_customer_bindings TO ragagent_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON public.im_customer_bindings TO ragagent_owner;

CREATE TABLE public.im_binding_codes (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    customer_id bigint NOT NULL,
    code_hash character varying(64) NOT NULL,
    expires_at timestamptz NOT NULL,
    used_at timestamptz,
    created_at timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_im_binding_codes PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_im_binding_codes_hash ON public.im_binding_codes (code_hash);
CREATE INDEX idx_im_binding_codes_customer
    ON public.im_binding_codes (tenant_id, customer_id, used_at);

ALTER TABLE public.im_binding_codes ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.im_binding_codes FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.im_binding_codes FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

GRANT SELECT, INSERT, UPDATE, DELETE ON public.im_binding_codes TO ragagent_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON public.im_binding_codes TO ragagent_owner;