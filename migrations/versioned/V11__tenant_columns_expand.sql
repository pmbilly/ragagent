-- 5 张无租户列的表补齐直接列（expand）：加列 + 权威父行回填 + 索引。
-- 列保持可空；NOT NULL 由 enforce 批次执行。系统未上线，同批已改所有写入路径，
-- 不引入短期兼容触发器。
-- 回填发现孤儿行 / 父子租户冲突时中止（不猜测归属、不归到 0 号租户）。

ALTER TABLE public.embeddings ADD COLUMN IF NOT EXISTS tenant_id bigint;
ALTER TABLE public.messages ADD COLUMN IF NOT EXISTS tenant_id bigint;
ALTER TABLE public.knowledge_processing_spans ADD COLUMN IF NOT EXISTS tenant_id bigint;
ALTER TABLE public.knowledge_tag_relations ADD COLUMN IF NOT EXISTS tenant_id bigint;
ALTER TABLE public.resource_access_grants ADD COLUMN IF NOT EXISTS tenant_id bigint;

-- embeddings 大表按 ctid 每批 10000 行回填（不回写整表；orphan 行留待下方检查报错）。
DO $$
DECLARE affected bigint;
BEGIN
    LOOP
        WITH batch AS (
            SELECT ctid FROM public.embeddings WHERE tenant_id IS NULL LIMIT 10000
        )
        UPDATE public.embeddings e
           SET tenant_id = kb.tenant_id
          FROM public.knowledge_bases kb, batch b
         WHERE e.ctid = b.ctid
           AND e.knowledge_base_id = kb.id;
        GET DIAGNOSTICS affected = ROW_COUNT;
        EXIT WHEN affected = 0;
    END LOOP;
END $$;

UPDATE public.messages m
   SET tenant_id = s.tenant_id
  FROM public.sessions s
 WHERE m.tenant_id IS NULL AND m.session_id = s.id;

UPDATE public.knowledge_processing_spans sp
   SET tenant_id = k.tenant_id
  FROM public.knowledges k
 WHERE sp.tenant_id IS NULL AND sp.knowledge_id = k.id;

UPDATE public.knowledge_tag_relations r
   SET tenant_id = k.tenant_id
  FROM public.knowledges k
 WHERE r.tenant_id IS NULL AND r.knowledge_id = k.id;

UPDATE public.resource_access_grants g
   SET tenant_id = r.tenant_id
  FROM public.resources r
 WHERE g.tenant_id IS NULL AND g.resource_id = r.id;

-- 回填后一致性检查：任一非零即中止，输出表名与行数。
DO $$
DECLARE n bigint;
BEGIN
    SELECT count(*) INTO n FROM public.embeddings WHERE tenant_id IS NULL;
    IF n > 0 THEN
        RAISE EXCEPTION 'embeddings 回填后仍有 % 行无租户归属（knowledge_base_id 无对应父行）；中止 enforce 准备，请先核对孤儿清单', n;
    END IF;

    SELECT count(*) INTO n FROM public.messages WHERE tenant_id IS NULL;
    IF n > 0 THEN
        RAISE EXCEPTION 'messages 回填后仍有 % 行无租户归属（session_id 无对应父行）', n;
    END IF;

    SELECT count(*) INTO n FROM public.knowledge_processing_spans WHERE tenant_id IS NULL;
    IF n > 0 THEN
        RAISE EXCEPTION 'knowledge_processing_spans 回填后仍有 % 行无租户归属（knowledge_id 无对应父行）', n;
    END IF;

    SELECT count(*) INTO n FROM public.knowledge_tag_relations WHERE tenant_id IS NULL;
    IF n > 0 THEN
        RAISE EXCEPTION 'knowledge_tag_relations 回填后仍有 % 行无租户归属（knowledge_id 无对应父行）', n;
    END IF;

    SELECT count(*) INTO n
      FROM public.knowledge_tag_relations r
      JOIN public.knowledge_tags t ON t.id = r.tag_id
     WHERE t.tenant_id IS DISTINCT FROM r.tenant_id;
    IF n > 0 THEN
        RAISE EXCEPTION 'knowledge_tag_relations 有 % 行父子租户冲突（knowledge 与 tag 不属于同一租户）', n;
    END IF;

    SELECT count(*) INTO n FROM public.resource_access_grants WHERE tenant_id IS NULL;
    IF n > 0 THEN
        RAISE EXCEPTION 'resource_access_grants 回填后仍有 % 行无租户归属（resource_id 无对应父行）', n;
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_embeddings_tenant_kb
    ON public.embeddings (tenant_id, knowledge_base_id);
CREATE INDEX IF NOT EXISTS idx_messages_tenant_session_created
    ON public.messages (tenant_id, session_id, created_at);
CREATE INDEX IF NOT EXISTS idx_kpspan_tenant_knowledge_attempt
    ON public.knowledge_processing_spans (tenant_id, knowledge_id, attempt);
CREATE INDEX IF NOT EXISTS idx_ktr_tenant_knowledge
    ON public.knowledge_tag_relations (tenant_id, knowledge_id);
CREATE INDEX IF NOT EXISTS idx_ktr_tenant_tag
    ON public.knowledge_tag_relations (tenant_id, tag_id);
CREATE INDEX IF NOT EXISTS idx_resource_access_grants_tenant_resource
    ON public.resource_access_grants (tenant_id, resource_id);
