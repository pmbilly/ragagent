#!/usr/bin/env bash
set -euo pipefail

IMAGE="${1:-ragagent/postgres:17-pgvector-pgroonga}"
NAME="ragagent-db-smoke-$$"
PASSWORD="smoke-only"

cleanup() {
  docker rm -f "${NAME}" >/dev/null 2>&1 || true
}
trap cleanup EXIT

docker run --rm -d --name "${NAME}" \
  -e POSTGRES_PASSWORD="${PASSWORD}" \
  -e POSTGRES_DB=ragagent_smoke \
  "${IMAGE}" >/dev/null

for _ in $(seq 1 60); do
  if docker exec "${NAME}" pg_isready -h 127.0.0.1 -U postgres -d ragagent_smoke >/dev/null 2>&1; then
    break
  fi
  sleep 1
done

docker exec -i "${NAME}" psql -U postgres -d ragagent_smoke -v ON_ERROR_STOP=1 <<'SQL'
SELECT extname FROM pg_extension
 WHERE extname IN ('vector', 'pgroonga', 'pg_trgm', 'uuid-ossp')
 ORDER BY extname;

DO $$
DECLARE
  ext_count integer;
BEGIN
  SELECT count(*) INTO ext_count FROM pg_extension
   WHERE extname IN ('vector', 'pgroonga', 'pg_trgm', 'uuid-ossp');
  IF ext_count <> 4 THEN
    RAISE EXCEPTION 'expected four extensions, got %', ext_count;
  END IF;
END $$;

CREATE TABLE search_smoke (id bigint PRIMARY KEY, content text, embedding vector(3));
CREATE INDEX search_smoke_pgroonga ON search_smoke
  USING pgroonga (content pgroonga_text_full_text_search_ops_v2)
  WITH (tokenizer = 'TokenBigramSplitSymbolAlphaDigit',
        normalizers = 'NormalizerNFKC("unify_latin_alphabet_with", true)');
INSERT INTO search_smoke VALUES
  (1, 'ระบบรองรับการคืนเงินให้ลูกค้า', '[1,0,0]'),
  (2, 'ＡＢＣ１２３', '[0.9,0,0]'),
  (3, 'français paramètres', '[0.8,0,0]'),
  (4, 'configurações', '[0.7,0,0]'),
  (5, 'contraseña configuración', '[0.6,0,0]'),
  (6, 'Café', '[0.5,0,0]'),
  (7, U&'Cafe\0301', '[0.4,0,0]'),
  (8, 'Возврат средств', '[0.3,0,0]'),
  (9, '中文关键词召回', '[0.2,0,0]'),
  (10, '(PostgreSQL+Groonga)', '[0.1,0,0]'),
  (11, 'bruit', '[0,0,0]');

DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM search_smoke WHERE content &@~ 'คืนเงิน') THEN
    RAISE EXCEPTION 'Thai substring was not found';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM search_smoke WHERE content &@~ 'ABC123') THEN
    RAISE EXCEPTION 'NFKC width normalization was not applied';
  END IF;
  IF (SELECT string_agg(id::text, ',' ORDER BY id) FROM search_smoke
      WHERE content &@~ 'cafe') <> '6,7' THEN
    RAISE EXCEPTION 'Precomposed/decomposed accent folding or negative filtering failed';
  END IF;
  IF (SELECT string_agg(id::text, ',' ORDER BY id) FROM search_smoke
      WHERE content &@~ 'francais') <> '3' THEN
    RAISE EXCEPTION 'French accent folding was not applied';
  END IF;
  IF (SELECT string_agg(id::text, ',' ORDER BY id) FROM search_smoke
      WHERE content &@~ 'parametres') <> '3' THEN
    RAISE EXCEPTION 'French parametres folding was not applied';
  END IF;
  IF (SELECT string_agg(id::text, ',' ORDER BY id) FROM search_smoke
      WHERE content &@~ 'configuracoes') <> '4' THEN
    RAISE EXCEPTION 'Portuguese accent folding was not applied';
  END IF;
  IF (SELECT string_agg(id::text, ',' ORDER BY id) FROM search_smoke
      WHERE content &@~ 'contrasena') <> '5' THEN
    RAISE EXCEPTION 'Spanish contrasena folding was not applied';
  END IF;
  IF (SELECT string_agg(id::text, ',' ORDER BY id) FROM search_smoke
      WHERE content &@~ 'configuracion') <> '5' THEN
    RAISE EXCEPTION 'Spanish configuracion folding was not applied';
  END IF;
  IF (SELECT string_agg(id::text, ',' ORDER BY id) FROM search_smoke
      WHERE content &@~ 'возврат') <> '8' THEN
    RAISE EXCEPTION 'Russian recall regressed';
  END IF;
  IF (SELECT string_agg(id::text, ',' ORDER BY id) FROM search_smoke
      WHERE content &@~ '关键词') <> '9' THEN
    RAISE EXCEPTION 'Chinese recall regressed';
  END IF;
  IF (SELECT string_agg(id::text, ',' ORDER BY id) FROM search_smoke
      WHERE content &@~ '(PostgreSQL+Groonga)') <> '10' THEN
    RAISE EXCEPTION 'Literal punctuation recall regressed';
  END IF;
  IF EXISTS (SELECT 1 FROM search_smoke WHERE content &@~ 'absentxyz') THEN
    RAISE EXCEPTION 'Absent query returned a row';
  END IF;
  IF (SELECT content FROM search_smoke WHERE id = 7) <> U&'Cafe\0301' THEN
    RAISE EXCEPTION 'Source content was modified';
  END IF;
END $$;

SELECT id FROM search_smoke ORDER BY embedding <=> '[1,0,0]'::vector(3) LIMIT 1;
SELECT pgroonga_score(tableoid, ctid) > 0 AS scored
  FROM search_smoke WHERE content &@~ 'คืนเงิน';
SQL

echo "SMOKE PASS"
