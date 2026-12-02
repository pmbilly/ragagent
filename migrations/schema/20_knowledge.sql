-- =============================================================================
-- 20_knowledge.sql —— 知识域：知识库、文档、分块、修订、向量、标签、
-- 处理 span、资源、临时文档、Wiki。
-- 代理键统一 bigint；对象引用统一 bigint；时间统一 timestamptz。
-- =============================================================================

SET search_path = public, pg_catalog;

CREATE SEQUENCE public.chunks_seq_id_seq AS bigint
    START WITH 1 INCREMENT BY 1 NO MINVALUE NO MAXVALUE CACHE 1;
CREATE SEQUENCE public.knowledge_tags_seq_id_seq AS bigint
    START WITH 1 INCREMENT BY 1 NO MINVALUE NO MAXVALUE CACHE 1;

-- ── 知识库 ────────────────────────────────────────────────────────────────
CREATE TABLE public.knowledge_bases (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    tenant_id bigint NOT NULL,
    chunking_config jsonb DEFAULT '{"chunkSize": 512, "chunkOverlap": 50, "splitMarkers": ["\n\n", "\n", "。"], "keepSeparator": true}'::jsonb NOT NULL,
    image_processing_config jsonb DEFAULT '{"modelId": "", "enableMultimodal": false}'::jsonb NOT NULL,
    embedding_model_id bigint NOT NULL,
    summary_model_id bigint NOT NULL,
    storage_config jsonb DEFAULT '{}'::jsonb NOT NULL,
    vlm_config jsonb DEFAULT '{}'::jsonb NOT NULL,
    extract_config jsonb,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    is_temporary boolean DEFAULT false NOT NULL,
    type character varying(32) DEFAULT 'document' NOT NULL,
    faq_config jsonb,
    question_generation_config jsonb,
    storage_provider_config jsonb,
    is_pinned boolean DEFAULT false NOT NULL,
    pinned_at timestamptz,
    asr_config jsonb,
    vector_store_id bigint,
    wiki_config jsonb,
    indexing_strategy jsonb,
    creator_id bigint,
    storage_backend_id bigint,
    auto_tag_config jsonb,
    CONSTRAINT pk_knowledge_bases PRIMARY KEY (id)
);

CREATE INDEX idx_knowledge_bases_tenant_id ON public.knowledge_bases (tenant_id);
CREATE INDEX idx_knowledge_bases_tenant_creator
    ON public.knowledge_bases (tenant_id, creator_id);
CREATE INDEX idx_knowledge_bases_tenant_vector_store
    ON public.knowledge_bases (tenant_id, vector_store_id);
CREATE INDEX idx_knowledge_bases_storage_backend
    ON public.knowledge_bases (tenant_id, storage_backend_id);

-- ── 文档 ──────────────────────────────────────────────────────────────────
CREATE TABLE public.knowledges (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    knowledge_base_id bigint NOT NULL,
    type character varying(50) NOT NULL,
    title character varying(255) NOT NULL,
    description text,
    source character varying(2048) NOT NULL,
    parse_status character varying(50) DEFAULT 'unprocessed' NOT NULL,
    enable_status character varying(50) DEFAULT 'enabled' NOT NULL,
    embedding_model_id bigint,
    file_name character varying(255),
    file_type character varying(50),
    file_size bigint,
    file_path text,
    file_hash character varying(64),
    storage_size bigint DEFAULT 0 NOT NULL,
    metadata jsonb,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    processed_at timestamptz,
    error_message text,
    deleted_at timestamptz,
    summary_status character varying(32) DEFAULT 'none',
    last_faq_import_result json,
    channel character varying(50) DEFAULT 'web' NOT NULL,
    pending_subtasks_count integer DEFAULT 0 NOT NULL,
    custom_metadata jsonb DEFAULT '{}'::jsonb NOT NULL,
    folder_path character varying(1024) DEFAULT '' NOT NULL,
    parse_attempt bigint DEFAULT 0 NOT NULL,
    CONSTRAINT pk_knowledges PRIMARY KEY (id)
);

CREATE INDEX idx_knowledges_base_id ON public.knowledges (knowledge_base_id);
CREATE INDEX idx_knowledges_tenant_id ON public.knowledges (tenant_id);
CREATE INDEX idx_knowledges_parse_status ON public.knowledges (parse_status);
CREATE INDEX idx_knowledges_enable_status ON public.knowledges (enable_status);
CREATE INDEX idx_knowledges_summary_status ON public.knowledges (summary_status);
CREATE INDEX idx_knowledges_folder_path
    ON public.knowledges (tenant_id, knowledge_base_id, folder_path);
CREATE INDEX idx_knowledges_kb_metadata_external_id
    ON public.knowledges (knowledge_base_id, ((metadata ->> 'external_id')::text) text_pattern_ops)
    WHERE deleted_at IS NULL;

-- ── 分块 ──────────────────────────────────────────────────────────────────
CREATE TABLE public.chunks (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    knowledge_base_id bigint NOT NULL,
    knowledge_id bigint NOT NULL,
    content text NOT NULL,
    chunk_index integer NOT NULL,
    is_enabled boolean DEFAULT true NOT NULL,
    start_at integer NOT NULL,
    end_at integer NOT NULL,
    pre_chunk_id bigint,
    next_chunk_id bigint,
    chunk_type character varying(20) DEFAULT 'text' NOT NULL,
    parent_chunk_id bigint,
    image_info text,
    relation_chunks jsonb,
    indirect_relation_chunks jsonb,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    metadata jsonb,
    tag_id bigint,
    status integer DEFAULT 0 NOT NULL,
    content_hash character varying(64),
    flags integer DEFAULT 1 NOT NULL,
    seq_id bigint DEFAULT nextval('public.chunks_seq_id_seq'::regclass) NOT NULL,
    video_info text,
    source_content text DEFAULT '' NOT NULL,
    content_revision integer DEFAULT 0 NOT NULL,
    index_status character varying(16) DEFAULT 'ready' NOT NULL,
    last_editor_id bigint,
    context_header text DEFAULT '' NOT NULL,
    CONSTRAINT pk_chunks PRIMARY KEY (id)
);

CREATE INDEX idx_chunks_tenant_kg ON public.chunks (tenant_id, knowledge_id);
CREATE INDEX idx_chunks_kb_tenant ON public.chunks (knowledge_base_id, tenant_id);
CREATE INDEX idx_chunks_knowledge_enabled
    ON public.chunks (knowledge_id, is_enabled, deleted_at);
CREATE INDEX idx_chunks_parent_id ON public.chunks (parent_chunk_id);
CREATE INDEX idx_chunks_tag ON public.chunks (tag_id);
CREATE INDEX idx_chunks_content_hash ON public.chunks (content_hash);
CREATE INDEX idx_chunks_chunk_type ON public.chunks (chunk_type);
CREATE UNIQUE INDEX uq_chunks_seq_id_active ON public.chunks (seq_id)
    WHERE deleted_at IS NULL;

-- ── 分块修订 ──────────────────────────────────────────────────────────────
CREATE TABLE public.chunk_revisions (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    knowledge_base_id bigint NOT NULL,
    knowledge_id bigint NOT NULL,
    chunk_id bigint NOT NULL,
    revision integer NOT NULL,
    content text DEFAULT '' NOT NULL,
    is_enabled boolean DEFAULT true NOT NULL,
    editor_id bigint,
    edit_source character varying(16) DEFAULT 'user' NOT NULL,
    edited_at timestamptz DEFAULT now() NOT NULL,
    created_at timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_chunk_revisions PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_chunk_revisions_chunk_revision
    ON public.chunk_revisions (chunk_id, revision);
CREATE INDEX idx_chunk_revisions_tenant_chunk
    ON public.chunk_revisions (tenant_id, chunk_id);

-- ── 向量 ──────────────────────────────────────────────────────────────────
CREATE TABLE public.embeddings (
    id bigint NOT NULL,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    source_id character varying(64) NOT NULL,
    source_type integer NOT NULL,
    chunk_id bigint,
    knowledge_id bigint,
    knowledge_base_id bigint,
    content text,
    dimension integer NOT NULL,
    embedding halfvec,
    is_enabled boolean DEFAULT true,
    tag_id bigint,
    tenant_id bigint NOT NULL,
    CONSTRAINT pk_embeddings PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_embeddings_source ON public.embeddings (source_id, source_type);
CREATE INDEX idx_embeddings_tenant_kb ON public.embeddings (tenant_id, knowledge_base_id);
CREATE INDEX idx_embeddings_knowledge_base_id ON public.embeddings (knowledge_base_id);
CREATE INDEX idx_embeddings_tag_id ON public.embeddings (tag_id);
CREATE INDEX idx_embeddings_is_enabled ON public.embeddings (is_enabled);
CREATE INDEX embeddings_embedding_idx_798
    ON public.embeddings USING hnsw (((embedding)::halfvec(798)) halfvec_cosine_ops)
    WITH (m = '16', ef_construction = '64') WHERE (dimension = 798);
CREATE INDEX embeddings_embedding_idx_1024
    ON public.embeddings USING hnsw (((embedding)::halfvec(1024)) halfvec_cosine_ops)
    WITH (m = '16', ef_construction = '64') WHERE (dimension = 1024);
CREATE INDEX embeddings_embedding_idx_3584
    ON public.embeddings USING hnsw (((embedding)::halfvec(3584)) halfvec_cosine_ops)
    WITH (m = '16', ef_construction = '64') WHERE (dimension = 3584);
CREATE INDEX embeddings_content_pgroonga ON public.embeddings
    USING pgroonga (content public.pgroonga_text_full_text_search_ops_v2)
    WITH (tokenizer = 'TokenBigramSplitSymbolAlphaDigit',
          normalizers = 'NormalizerNFKC("unify_latin_alphabet_with", true)');

-- ── 标签与关联 ────────────────────────────────────────────────────────────
CREATE TABLE public.knowledge_tags (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    knowledge_base_id bigint NOT NULL,
    name character varying(128) NOT NULL,
    color character varying(32),
    sort_order integer DEFAULT 0 NOT NULL,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    seq_id bigint DEFAULT nextval('public.knowledge_tags_seq_id_seq'::regclass) NOT NULL,
    CONSTRAINT pk_knowledge_tags PRIMARY KEY (id)
);

CREATE INDEX idx_knowledge_tags_kb ON public.knowledge_tags (tenant_id, knowledge_base_id);
CREATE UNIQUE INDEX uq_knowledge_tags_kb_name_active
    ON public.knowledge_tags (tenant_id, knowledge_base_id, name) WHERE deleted_at IS NULL;
CREATE UNIQUE INDEX uq_knowledge_tags_seq_id_active
    ON public.knowledge_tags (seq_id) WHERE deleted_at IS NULL;

CREATE TABLE public.knowledge_tag_relations (
    knowledge_id bigint NOT NULL,
    tag_id bigint NOT NULL,
    created_at timestamptz DEFAULT now(),
    tenant_id bigint NOT NULL,
    CONSTRAINT pk_knowledge_tag_relations PRIMARY KEY (knowledge_id, tag_id)
);

CREATE INDEX idx_ktr_knowledge ON public.knowledge_tag_relations (knowledge_id);
CREATE INDEX idx_ktr_tag ON public.knowledge_tag_relations (tag_id);
CREATE INDEX idx_ktr_tenant_knowledge ON public.knowledge_tag_relations (tenant_id, knowledge_id);
CREATE INDEX idx_ktr_tenant_tag ON public.knowledge_tag_relations (tenant_id, tag_id);

-- ── 处理 span（外部追踪标识保持字符串） ──────────────────────────────────
CREATE TABLE public.knowledge_processing_spans (
    id bigint NOT NULL,
    knowledge_id bigint NOT NULL,
    attempt integer DEFAULT 1 NOT NULL,
    span_id character varying(64) NOT NULL,
    parent_span_id character varying(64),
    name character varying(255) NOT NULL,
    kind character varying(16) NOT NULL,
    status character varying(16) NOT NULL,
    input jsonb,
    output jsonb,
    metadata jsonb,
    error_code character varying(64),
    error_message text,
    error_detail text,
    started_at timestamptz,
    finished_at timestamptz,
    duration_ms bigint,
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    tenant_id bigint NOT NULL,
    CONSTRAINT pk_knowledge_processing_spans PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_knowledge_processing_spans_attempt_span
    ON public.knowledge_processing_spans (knowledge_id, attempt, span_id);
CREATE INDEX idx_kpspan_knowledge_attempt
    ON public.knowledge_processing_spans (knowledge_id, attempt);
CREATE INDEX idx_kpspan_tenant_knowledge_attempt
    ON public.knowledge_processing_spans (tenant_id, knowledge_id, attempt);
CREATE INDEX idx_kpspan_status_started
    ON public.knowledge_processing_spans (status, started_at);
CREATE INDEX idx_kpspan_parent
    ON public.knowledge_processing_spans (parent_span_id) WHERE parent_span_id IS NOT NULL;

-- ── 资源（对象存储抽象） ─────────────────────────────────────────────────
CREATE TABLE public.resources (
    id bigint NOT NULL,
    handle character varying(22) NOT NULL,
    tenant_id bigint NOT NULL,
    storage_backend_id bigint,
    provider character varying(32) NOT NULL,
    physical_path text NOT NULL,
    location_hash character varying(64) NOT NULL,
    kind character varying(32) DEFAULT 'file' NOT NULL,
    mime_type character varying(255) DEFAULT '' NOT NULL,
    original_name character varying(1024) DEFAULT '' NOT NULL,
    size bigint DEFAULT 0 NOT NULL,
    content_hash character varying(64) DEFAULT '' NOT NULL,
    lifecycle character varying(16) DEFAULT 'persistent' NOT NULL,
    expires_at timestamptz,
    state character varying(16) DEFAULT 'active' NOT NULL,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    CONSTRAINT pk_resources PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_resources_handle_active ON public.resources (handle)
    WHERE deleted_at IS NULL;
CREATE UNIQUE INDEX uq_resources_tenant_location_active
    ON public.resources (tenant_id, location_hash) WHERE deleted_at IS NULL;
CREATE INDEX idx_resources_tenant ON public.resources (tenant_id);
CREATE INDEX idx_resources_backend ON public.resources (storage_backend_id);

CREATE TABLE public.resource_bindings (
    id bigint NOT NULL,
    resource_id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    owner_type character varying(32) NOT NULL,
    owner_id character varying(64) NOT NULL,
    relation character varying(32) DEFAULT 'attachment' NOT NULL,
    created_at timestamptz DEFAULT now(),
    CONSTRAINT pk_resource_bindings PRIMARY KEY (id),
    CONSTRAINT fk_resource_bindings_resource FOREIGN KEY (resource_id)
        REFERENCES public.resources (id) ON DELETE CASCADE
);

CREATE UNIQUE INDEX uq_resource_bindings_owner_relation
    ON public.resource_bindings (resource_id, owner_type, owner_id, relation);
CREATE INDEX idx_resource_bindings_owner
    ON public.resource_bindings (tenant_id, owner_type, owner_id);

CREATE TABLE public.resource_access_grants (
    id bigint NOT NULL,
    token_hash character varying(64) NOT NULL,
    resource_id bigint NOT NULL,
    access_scope character varying(16) DEFAULT 'read' NOT NULL,
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz,
    created_at timestamptz DEFAULT now(),
    tenant_id bigint NOT NULL,
    CONSTRAINT pk_resource_access_grants PRIMARY KEY (id),
    CONSTRAINT uq_resource_access_grants_token_hash UNIQUE (token_hash),
    CONSTRAINT fk_resource_access_grants_resource FOREIGN KEY (resource_id)
        REFERENCES public.resources (id) ON DELETE CASCADE
);

CREATE INDEX idx_resource_access_grants_resource
    ON public.resource_access_grants (resource_id);
CREATE INDEX idx_resource_access_grants_tenant_resource
    ON public.resource_access_grants (tenant_id, resource_id);
CREATE INDEX idx_resource_access_grants_expires
    ON public.resource_access_grants (expires_at);

-- ── 临时文档（会话上传） ─────────────────────────────────────────────────
CREATE TABLE public.temporary_documents (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    session_id bigint NOT NULL,
    resource_ref text NOT NULL,
    file_name character varying(1024) NOT NULL,
    file_type character varying(32) NOT NULL,
    mime_type character varying(255) DEFAULT '' NOT NULL,
    file_size bigint NOT NULL,
    status character varying(16) DEFAULT 'uploaded' NOT NULL,
    content text DEFAULT '' NOT NULL,
    chunks jsonb DEFAULT '[]'::jsonb NOT NULL,
    image_refs jsonb DEFAULT '[]'::jsonb NOT NULL,
    metadata jsonb DEFAULT '{}'::jsonb NOT NULL,
    processing_options jsonb DEFAULT '{}'::jsonb NOT NULL,
    token_count integer DEFAULT 0 NOT NULL,
    chunk_count integer DEFAULT 0 NOT NULL,
    error_message text DEFAULT '' NOT NULL,
    expires_at timestamptz NOT NULL,
    started_at timestamptz,
    ready_at timestamptz,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    CONSTRAINT pk_temporary_documents PRIMARY KEY (id)
);

CREATE INDEX idx_temporary_documents_scope
    ON public.temporary_documents (tenant_id, session_id);
CREATE INDEX idx_temporary_documents_status ON public.temporary_documents (status);
CREATE INDEX idx_temporary_documents_expires ON public.temporary_documents (expires_at);

-- ── Wiki ──────────────────────────────────────────────────────────────────
-- folder_id / parent_id 用 0 表示“根/无文件夹”，沿用旧 schema 的空串哨兵语义。
CREATE TABLE public.wiki_folders (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    knowledge_base_id bigint NOT NULL,
    parent_id bigint DEFAULT 0 NOT NULL,
    name character varying(255) NOT NULL,
    path character varying(1024) DEFAULT '' NOT NULL,
    depth integer DEFAULT 0 NOT NULL,
    sort_order integer DEFAULT 0 NOT NULL,
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    deleted_at timestamptz,
    CONSTRAINT pk_wiki_folders PRIMARY KEY (id)
);

CREATE INDEX idx_wiki_folders_parent
    ON public.wiki_folders (knowledge_base_id, parent_id);
CREATE UNIQUE INDEX uq_wiki_folders_parent_name_active
    ON public.wiki_folders (knowledge_base_id, parent_id, name) WHERE deleted_at IS NULL;
CREATE INDEX idx_wiki_folders_deleted_at ON public.wiki_folders (deleted_at);

CREATE TABLE public.wiki_pages (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    knowledge_base_id bigint NOT NULL,
    slug character varying(255) NOT NULL,
    title character varying(512) DEFAULT '' NOT NULL,
    page_type character varying(32) DEFAULT 'summary' NOT NULL,
    status character varying(32) DEFAULT 'published' NOT NULL,
    content text DEFAULT '' NOT NULL,
    summary text DEFAULT '' NOT NULL,
    parent_slug character varying(255) DEFAULT '' NOT NULL,
    folder_id bigint DEFAULT 0 NOT NULL,
    category_path jsonb DEFAULT '[]'::jsonb,
    wiki_path character varying(1024) DEFAULT '' NOT NULL,
    depth integer DEFAULT 0 NOT NULL,
    sort_order integer DEFAULT 0 NOT NULL,
    source_refs jsonb DEFAULT '[]'::jsonb,
    chunk_refs jsonb DEFAULT '[]'::jsonb,
    in_links jsonb DEFAULT '[]'::jsonb,
    out_links jsonb DEFAULT '[]'::jsonb,
    page_metadata jsonb DEFAULT '{}'::jsonb,
    aliases jsonb DEFAULT '[]'::jsonb,
    version integer DEFAULT 1 NOT NULL,
    created_at timestamptz DEFAULT now() NOT NULL,
    updated_at timestamptz DEFAULT now() NOT NULL,
    deleted_at timestamptz,
    last_edit_source character varying(16) DEFAULT '' NOT NULL,
    last_editor_id bigint,
    CONSTRAINT pk_wiki_pages PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_wiki_pages_kb_slug_active
    ON public.wiki_pages (knowledge_base_id, slug) WHERE deleted_at IS NULL;
CREATE INDEX idx_wiki_pages_folder ON public.wiki_pages (knowledge_base_id, folder_id);
CREATE INDEX idx_wiki_pages_folder_id ON public.wiki_pages (folder_id);
CREATE INDEX idx_wiki_pages_kb_id ON public.wiki_pages (knowledge_base_id);
CREATE INDEX idx_wiki_pages_page_type ON public.wiki_pages (knowledge_base_id, page_type);
CREATE INDEX idx_wiki_pages_parent_slug ON public.wiki_pages (knowledge_base_id, parent_slug);
CREATE INDEX idx_wiki_pages_tenant_id ON public.wiki_pages (tenant_id);
CREATE INDEX idx_wiki_pages_tree
    ON public.wiki_pages (knowledge_base_id, page_type, wiki_path, sort_order, title);
CREATE INDEX idx_wiki_pages_fulltext ON public.wiki_pages
    USING gin (to_tsvector('simple', (COALESCE(title, '')::text || ' ' || COALESCE(content, ''::text))));
CREATE INDEX idx_wiki_pages_title_trgm ON public.wiki_pages
    USING gin (lower(title::text) gin_trgm_ops);
CREATE INDEX idx_wiki_pages_source_refs
    ON public.wiki_pages USING gin (source_refs jsonb_path_ops);
CREATE INDEX idx_wiki_pages_source_refs_text ON public.wiki_pages
    USING gin (to_tsvector('simple', source_refs::text));
CREATE INDEX idx_wiki_pages_deleted_at ON public.wiki_pages (deleted_at);

CREATE TABLE public.wiki_page_revisions (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    knowledge_base_id bigint NOT NULL,
    page_id bigint NOT NULL,
    slug character varying(255) NOT NULL,
    version integer NOT NULL,
    title character varying(512) DEFAULT '' NOT NULL,
    page_type character varying(32) DEFAULT 'summary' NOT NULL,
    status character varying(32) DEFAULT 'published' NOT NULL,
    content text DEFAULT '' NOT NULL,
    summary text DEFAULT '' NOT NULL,
    aliases jsonb DEFAULT '[]'::jsonb,
    edit_source character varying(16) DEFAULT '' NOT NULL,
    editor_id bigint,
    edited_at timestamptz DEFAULT now() NOT NULL,
    created_at timestamptz DEFAULT now() NOT NULL,
    CONSTRAINT pk_wiki_page_revisions PRIMARY KEY (id)
);

CREATE UNIQUE INDEX uq_wiki_page_revisions_page_version
    ON public.wiki_page_revisions (page_id, version);
CREATE INDEX idx_wiki_page_revisions_kb_slug
    ON public.wiki_page_revisions (knowledge_base_id, slug);

CREATE TABLE public.wiki_page_issues (
    id bigint NOT NULL,
    tenant_id bigint NOT NULL,
    knowledge_base_id bigint NOT NULL,
    slug character varying(255) NOT NULL,
    issue_type character varying(50) NOT NULL,
    description text NOT NULL,
    suspected_knowledge_ids jsonb,
    status character varying(20) DEFAULT 'pending' NOT NULL,
    reported_by character varying(100) NOT NULL,
    created_at timestamptz DEFAULT now(),
    updated_at timestamptz DEFAULT now(),
    deleted_at timestamptz,
    CONSTRAINT pk_wiki_page_issues PRIMARY KEY (id)
);

CREATE INDEX idx_wiki_page_issues_knowledge_base_id
    ON public.wiki_page_issues (knowledge_base_id);
CREATE INDEX idx_wiki_page_issues_slug ON public.wiki_page_issues (slug);
CREATE INDEX idx_wiki_page_issues_status ON public.wiki_page_issues (status);
CREATE INDEX idx_wiki_page_issues_tenant_id ON public.wiki_page_issues (tenant_id);