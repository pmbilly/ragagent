-- 默认关键词检索从 ParadeDB BM25 切换为 PGroonga。
-- ParadeDB 存量库须先在旧镜像执行 deploy/db/prepare-paradedb-upgrade.sql，再启动新镜像；
-- 启动应用前按 deploy/db/README.md 执行一次 Flyway repair，校正有意更新的 V1 历史校验和。
-- 全新库的 V1 已包含相同索引；IF NOT EXISTS 让本迁移在两条路径上都可执行。
CREATE EXTENSION IF NOT EXISTS pgroonga;

DROP INDEX IF EXISTS public.embeddings_search_idx;
CREATE INDEX IF NOT EXISTS embeddings_content_pgroonga ON public.embeddings
    USING pgroonga (content public.pgroonga_text_full_text_search_ops_v2)
    WITH (tokenizer = 'TokenBigramSplitSymbolAlphaDigit',
          normalizers = 'NormalizerNFKC("unify_latin_alphabet_with", true)');

DROP EXTENSION IF EXISTS pg_search;
