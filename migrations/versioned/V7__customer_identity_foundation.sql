-- 全局自然人身份地基：passports 收敛为「人」，标识拆分到 passport_identifiers 子表。
--
-- 标识值（宿主 sub / 手机号 / 邮箱 / IM openid）不落明文：identifier_enc 是 AES-GCM 密文，
-- identifier_hash 是 HMAC-SHA256（查找键，输入含 issuer/kind/country_code 防跨域撞键）。
-- 哈希/加密需要密钥，SQL 无法完成，存量数据由 Java 侧 PassportIdentityMigrator 幂等迁移；
-- 本迁移只做 DDL，passports.identifier 保留为 legacy 列一个窗口（后续版本删除）。
--
-- passport_identifiers 与 passports 同级（D 类 system-only）：无 tenant_id，挂 system_only RLS。

ALTER TABLE public.passports ADD COLUMN issuer character varying(128) DEFAULT '' NOT NULL;

CREATE TABLE public.passport_identifiers (
    id bigint NOT NULL,
    passport_id bigint NOT NULL,
    kind character varying(16) NOT NULL,
    issuer character varying(128) DEFAULT '' NOT NULL,
    country_code character varying(8) DEFAULT '' NOT NULL,
    identifier_hash character varying(64) NOT NULL,
    identifier_enc text NOT NULL,
    display_name_enc text,
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    deleted_at timestamptz,
    CONSTRAINT pk_passport_identifiers PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_passport_identifiers_active
    ON public.passport_identifiers (issuer, kind, country_code, identifier_hash)
    WHERE deleted_at IS NULL;
CREATE INDEX idx_passport_identifiers_passport
    ON public.passport_identifiers (passport_id) WHERE deleted_at IS NULL;

ALTER TABLE public.passport_identifiers ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.passport_identifiers FORCE ROW LEVEL SECURITY;
CREATE POLICY system_only ON public.passport_identifiers FOR ALL
  USING (public.ragagent_system_scope())
  WITH CHECK (public.ragagent_system_scope());

GRANT SELECT, INSERT, UPDATE, DELETE ON public.passport_identifiers TO ragagent_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON public.passport_identifiers TO ragagent_owner;

-- 注销留痕：租户级（tenant_id=租户）与平台级（tenant_id=0）共用一张表。
-- 合规留痕独立于 audit_logs 的保留期清理，无 deleted_at。
CREATE TABLE public.customer_deletions (
    id bigint NOT NULL,
    level character varying(16) NOT NULL,
    tenant_id bigint NOT NULL,
    passport_id bigint NOT NULL,
    customer_id bigint,
    issuer character varying(128) DEFAULT '' NOT NULL,
    identifier_hash character varying(64) DEFAULT '' NOT NULL,
    operator character varying(128) DEFAULT '' NOT NULL,
    reason character varying(255) DEFAULT '' NOT NULL,
    erased_memories bigint DEFAULT 0 NOT NULL,
    deleted_sessions integer DEFAULT 0 NOT NULL,
    created_at timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_customer_deletions PRIMARY KEY (id)
);

CREATE INDEX idx_customer_deletions_passport ON public.customer_deletions (passport_id);
CREATE INDEX idx_customer_deletions_tenant ON public.customer_deletions (tenant_id, created_at DESC);

ALTER TABLE public.customer_deletions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.customer_deletions FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.customer_deletions FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

GRANT SELECT, INSERT, UPDATE, DELETE ON public.customer_deletions TO ragagent_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON public.customer_deletions TO ragagent_owner;