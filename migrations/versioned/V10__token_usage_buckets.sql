-- Token 预算账本（小时/日桶，租户 + 主体两维）与租户风控配置。
-- subject_key 用 NOT NULL DEFAULT ''（空串 = 租户汇总）：PG 唯一索引对 NULL 不生效，
-- 空串方案无需 COALESCE 表达式索引且索引可被查询命中。
-- customer_id 是辅助列：登录客户时有值，管理面按客户聚合用。

CREATE TABLE public.token_usage_buckets (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    subject_key character varying(255) DEFAULT '' NOT NULL,
    customer_id bigint,
    bucket_kind character varying(8) NOT NULL,
    bucket_start timestamptz NOT NULL,
    prompt_tokens bigint DEFAULT 0 NOT NULL,
    completion_tokens bigint DEFAULT 0 NOT NULL,
    total_tokens bigint DEFAULT 0 NOT NULL,
    request_count integer DEFAULT 0 NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_token_usage_buckets PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_token_usage_buckets
    ON public.token_usage_buckets (tenant_id, subject_key, bucket_kind, bucket_start);
CREATE INDEX idx_token_usage_buckets_tenant_start
    ON public.token_usage_buckets (tenant_id, bucket_start);

ALTER TABLE public.token_usage_buckets ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.token_usage_buckets FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.token_usage_buckets FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

GRANT SELECT, INSERT, UPDATE, DELETE ON public.token_usage_buckets TO ragagent_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON public.token_usage_buckets TO ragagent_owner;

-- 租户级风控覆盖（0 = 不限；缺键 = 用 system_settings 的全局默认）
ALTER TABLE public.tenants ADD COLUMN risk_control_config jsonb;