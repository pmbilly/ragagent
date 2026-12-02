-- =============================================================================
-- 50_memory_favorite_task.sql —— 记忆（主体/条目/向量/亲和/墓碑/主题/抽取进度）、
-- 用户收藏、任务待办/死信。
-- subject_id 是外部主体命名空间，保持字符串；内部对象引用统一 bigint。
-- =============================================================================

SET search_path = public, pg_catalog;

-- ── 记忆主体 ──────────────────────────────────────────────────────────────
CREATE TABLE public.memory_subjects (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    subject_id character varying(512) NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    block_text text DEFAULT '' NOT NULL,
    block_updated_at timestamptz,
    item_count integer DEFAULT 0 NOT NULL,
    last_extracted_at timestamptz,
    extract_cursor timestamptz,
    pending_sessions jsonb,
    extract_scheduled_at timestamptz,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    consolidated_at timestamptz,
    forced_consolidated_at timestamptz,
    extraction_state jsonb,
    CONSTRAINT pk_memory_subjects PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_memory_subjects_scope
    ON public.memory_subjects (tenant_id, subject_id);

-- ── 记忆条目 ──────────────────────────────────────────────────────────────
CREATE TABLE public.memory_items (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    subject_id character varying(512) NOT NULL,
    kind character varying(32) NOT NULL,
    content text NOT NULL,
    topic character varying(255) DEFAULT '' NOT NULL,
    normalized_key character varying(255) DEFAULT '' NOT NULL,
    importance smallint DEFAULT 3 NOT NULL,
    origin character varying(16) DEFAULT 'extracted' NOT NULL,
    status character varying(16) DEFAULT 'active' NOT NULL,
    source_session_id bigint,
    source_message_id bigint,
    valid_from timestamptz DEFAULT now() NOT NULL,
    invalid_at timestamptz,
    expires_at timestamptz,
    superseded_by bigint,
    last_used_at timestamptz,
    use_count integer DEFAULT 0 NOT NULL,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    replaces_id bigint,
    CONSTRAINT pk_memory_items PRIMARY KEY (id)
);

CREATE INDEX idx_memory_items_key
    ON public.memory_items (tenant_id, subject_id, normalized_key);
CREATE INDEX idx_memory_items_scope
    ON public.memory_items (tenant_id, subject_id, status);
CREATE INDEX idx_memory_replaces
    ON public.memory_items (tenant_id, subject_id, replaces_id, status);

-- ── 记忆向量（一条条目一行） ─────────────────────────────────────────────
CREATE TABLE public.memory_item_embeddings (
    item_id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    subject_id character varying(512) NOT NULL,
    model_id bigint,
    dims integer DEFAULT 0 NOT NULL,
    vector bytea,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    embedding halfvec,
    CONSTRAINT pk_memory_item_embeddings PRIMARY KEY (item_id)
);

CREATE INDEX idx_mem_emb_scope
    ON public.memory_item_embeddings (tenant_id, subject_id);
CREATE INDEX idx_mem_emb_search
    ON public.memory_item_embeddings (tenant_id, subject_id, model_id, dims);

-- ── 记忆-文档亲和 ────────────────────────────────────────────────────────
CREATE TABLE public.memory_doc_affinity (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    subject_id character varying(512) NOT NULL,
    knowledge_id bigint NOT NULL,
    knowledge_base_id bigint,
    title character varying(512) DEFAULT '' NOT NULL,
    hits integer DEFAULT 0 NOT NULL,
    last_used_at timestamptz,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    CONSTRAINT pk_memory_doc_affinity PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_memory_doc_affinity_scope
    ON public.memory_doc_affinity (tenant_id, subject_id, knowledge_id);

-- ── 记忆墓碑 ──────────────────────────────────────────────────────────────
CREATE TABLE public.memory_tombstones (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    subject_id character varying(512) NOT NULL,
    topic character varying(255) DEFAULT '' NOT NULL,
    fingerprint character varying(64) NOT NULL,
    source_message_id bigint,
    created_at timestamptz DEFAULT now(),
    CONSTRAINT pk_memory_tombstones PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_memory_tombstones_fingerprint
    ON public.memory_tombstones (tenant_id, subject_id, fingerprint);
CREATE INDEX idx_memory_tombstones_scope
    ON public.memory_tombstones (tenant_id, subject_id);

-- ── 记忆主题统计 ──────────────────────────────────────────────────────────
CREATE TABLE public.memory_topic_stats (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    subject_id character varying(512) NOT NULL,
    normalized_key character varying(255) NOT NULL,
    topic character varying(255) DEFAULT '' NOT NULL,
    hits integer DEFAULT 0 NOT NULL,
    last_seen_at timestamptz,
    promoted_at timestamptz,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    aliases jsonb DEFAULT '[]'::jsonb NOT NULL,
    CONSTRAINT pk_memory_topic_stats PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_memory_topic_stats_scope
    ON public.memory_topic_stats (tenant_id, subject_id, normalized_key);

-- ── 记忆抽取进度（复合主键；游标是消息 ID） ─────────────────────────────
CREATE TABLE public.memory_extraction_sessions (
    tenant_id bigint NOT NULL,
    subject_id character varying(512) NOT NULL,
    session_id bigint NOT NULL,
    revision bigint DEFAULT 0 NOT NULL,
    cursor_at timestamptz,
    cursor_id bigint,
    pending boolean DEFAULT false NOT NULL,
    failure_count integer DEFAULT 0 NOT NULL,
    failure_code character varying(64) DEFAULT '' NOT NULL,
    failed_from_at timestamptz,
    failed_from_id bigint,
    failed_to_at timestamptz,
    failed_to_id bigint,
    failed_at timestamptz,
    updated_at timestamptz NOT NULL,
    CONSTRAINT pk_memory_extraction_sessions PRIMARY KEY (tenant_id, subject_id, session_id)
);

CREATE INDEX idx_memory_extraction_pending
    ON public.memory_extraction_sessions
       (tenant_id, subject_id, pending, updated_at, session_id);

-- ── 用户收藏（复合主键；user_id 是公共主体键） ──────────────────────────
CREATE TABLE public.user_kb_pins (
    tenant_id bigint NOT NULL,
    user_id character varying(36) NOT NULL,
    knowledge_base_id bigint NOT NULL,
    pinned_at timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_user_kb_pins PRIMARY KEY (tenant_id, user_id, knowledge_base_id)
);

CREATE INDEX idx_user_kb_pins_user_tenant_pinned_at
    ON public.user_kb_pins (tenant_id, user_id, pinned_at DESC);

CREATE TABLE public.user_resource_favorites (
    user_id character varying(36) NOT NULL,
    tenant_id bigint NOT NULL,
    resource_type character varying(16) NOT NULL,
    resource_id bigint NOT NULL,
    created_at timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_user_resource_favorites
        PRIMARY KEY (user_id, tenant_id, resource_type, resource_id)
);

CREATE INDEX idx_user_resource_favorites_tenant_id
    ON public.user_resource_favorites (tenant_id);
CREATE INDEX idx_user_resource_favorites_user_tenant_type_created_at
    ON public.user_resource_favorites (user_id, tenant_id, resource_type, created_at DESC);

-- ── 任务待办 / 死信（payload 里的 ID 仍为字符串） ───────────────────────
CREATE TABLE public.task_pending_ops (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    task_type character varying(64) NOT NULL,
    scope character varying(32) NOT NULL,
    scope_id character varying(64) NOT NULL,
    op character varying(32) NOT NULL,
    dedup_key character varying(128) DEFAULT '' NOT NULL,
    payload jsonb DEFAULT '{}'::jsonb NOT NULL,
    fail_count integer DEFAULT 0 NOT NULL,
    enqueued_at timestamptz DEFAULT now() NOT NULL,
    claimed_at timestamptz,
    CONSTRAINT pk_task_pending_ops PRIMARY KEY (id)
);

CREATE INDEX idx_task_pending_ops_tenant ON public.task_pending_ops (tenant_id);
CREATE INDEX idx_task_pending_ops_scope
    ON public.task_pending_ops (task_type, scope, scope_id, id);

CREATE TABLE public.task_dead_letters (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    task_type character varying(64) NOT NULL,
    scope character varying(32) NOT NULL,
    scope_id character varying(64) NOT NULL,
    related_id character varying(64) DEFAULT '' NOT NULL,
    payload jsonb NOT NULL,
    last_error text DEFAULT '' NOT NULL,
    fail_count integer NOT NULL,
    failed_at timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_task_dead_letters PRIMARY KEY (id)
);

CREATE INDEX idx_task_dead_letters_tenant
    ON public.task_dead_letters (tenant_id, failed_at DESC);
CREATE INDEX idx_task_dead_letters_task_type
    ON public.task_dead_letters (task_type, failed_at DESC);
CREATE INDEX idx_task_dead_letters_scope
    ON public.task_dead_letters (scope, scope_id, failed_at DESC);