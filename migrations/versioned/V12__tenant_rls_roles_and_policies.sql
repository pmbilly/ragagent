-- =============================================================================
-- V12__tenant_rls_roles_and_policies.sql
-- 三角色 + 策略辅助函数 + 57 表 FORCE RLS + 授权。
-- 依赖 V11 的五列；本迁移把五列设为 NOT NULL（仍有 NULL 即中止，不猜归属）。
-- 运行时角色由部署脚本启用 LOGIN 与密码；迁移只创建/收紧角色属性，不改既有 LOGIN。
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

-- ── A 类：普通直接租户表 ──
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

-- ── B 类：共享目录表（读含内置；写只允许本租户非内置） ──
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

-- ── 五列 NOT NULL（仍有 NULL 即中止） ──
DO $$
DECLARE
  t text;
  nulls bigint;
BEGIN
  FOREACH t IN ARRAY ARRAY['embeddings', 'messages', 'knowledge_processing_spans',
                          'knowledge_tag_relations', 'resource_access_grants'] LOOP
    EXECUTE format('SELECT count(*) FROM public.%I WHERE tenant_id IS NULL', t) INTO nulls;
    IF nulls > 0 THEN
      RAISE EXCEPTION '%.tenant_id 仍有 % 行 NULL，禁止设 NOT NULL', t, nulls;
    END IF;
  END LOOP;
END $$;

ALTER TABLE public.embeddings ALTER COLUMN tenant_id SET NOT NULL;
ALTER TABLE public.messages ALTER COLUMN tenant_id SET NOT NULL;
ALTER TABLE public.knowledge_processing_spans ALTER COLUMN tenant_id SET NOT NULL;
ALTER TABLE public.knowledge_tag_relations ALTER COLUMN tenant_id SET NOT NULL;
ALTER TABLE public.resource_access_grants ALTER COLUMN tenant_id SET NOT NULL;

-- ── 授权：app 全表 DML + 序列；tool 只读三表 ──
-- owner 在存量库上不是表属主时同样需要 DML（属主迁移由部署脚本完成）
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO ragagent_owner, ragagent_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO ragagent_owner, ragagent_app;
GRANT SELECT ON public.knowledge_bases, public.knowledges, public.chunks TO ragagent_tool;
DO $$
BEGIN
  IF to_regclass('public.flyway_schema_history') IS NOT NULL THEN
    REVOKE INSERT, UPDATE, DELETE ON public.flyway_schema_history FROM ragagent_app;
  END IF;
END $$;
