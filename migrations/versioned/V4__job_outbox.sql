-- 事务性 outbox：业务事务内写行，提交后由 relay 投递 JobRunr。
--
-- 为什么需要：JobRunr OSS 的 enqueue 不加入 Spring 事务（DefaultSqlStorageProvider 自取连接并 commit），
-- 无法兑现“入队与业务写库同事务”。outbox 行与业务行同库同事务写入，relay 在提交后读取并 enqueue；
-- 进程崩溃时 pending 行仍在，重启可重放（at-least-once，handler 必须幂等）。
--
-- payload 存 JSON 文本（不做 jsonb）：跨 H2/PG 测试同一 SQL，解析/校验在 writer/relay。

CREATE TABLE public.job_outbox (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    job_type character varying(64) NOT NULL,
    payload text NOT NULL,
    dedupe_key character varying(128),
    status character varying(16) NOT NULL DEFAULT 'pending',
    attempts integer NOT NULL DEFAULT 0,
    last_error text,
    created_at timestamptz DEFAULT now(),
    sent_at timestamptz,
    CONSTRAINT pk_job_outbox PRIMARY KEY (id)
);

CREATE INDEX idx_job_outbox_pending ON public.job_outbox (status, created_at);
CREATE INDEX idx_job_outbox_tenant ON public.job_outbox (tenant_id, status);

ALTER TABLE public.job_outbox ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.job_outbox FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON public.job_outbox FOR ALL
  USING (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id())
  WITH CHECK (public.ragagent_system_scope() OR tenant_id = public.ragagent_tenant_id());

GRANT SELECT, INSERT, UPDATE, DELETE ON public.job_outbox TO ragagent_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON public.job_outbox TO ragagent_owner;