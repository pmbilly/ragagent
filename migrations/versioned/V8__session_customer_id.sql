-- 会话的客户归属：登录客户的 embed 会话记 customer_id，供「按客户查历史会话」与管理面统计。
-- 匿名访客会话为空串（归属仍由 embed_visitor_id 表达），Web/API/IM 会话同样为空。
-- 版本号从 5 直接跳到 8：6/7 曾用于已回退的实验性迁移，跳号避免任何环境的历史记录撞车。

ALTER TABLE public.sessions
    ADD COLUMN customer_id character varying(36) DEFAULT ''::character varying NOT NULL;

-- 历史会话按客户查：会话列表与统计都以 (tenant, customer, created_at desc) 为主查询形态。
CREATE INDEX idx_sessions_tenant_customer
    ON public.sessions USING btree (tenant_id, customer_id, created_at DESC)
    WHERE ((customer_id)::text <> ''::text);
