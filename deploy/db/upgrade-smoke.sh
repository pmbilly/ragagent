#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
NEW_IMAGE="${1:-ragagent/postgres:17-pgvector-pgroonga}"
OLD_REF="${2:?usage: bash deploy/db/upgrade-smoke.sh [new-image] <old-git-ref>}"
OLD_IMAGE="paradedb/paradedb:v0.22.2-pg17"
FLYWAY_IMAGE="${FLYWAY_IMAGE:-flyway/flyway:10.10.0}"
TMP="$(mktemp -d "${ROOT}/.pgroonga-upgrade.XXXXXX")"
NAME="ragagent-pgroonga-upgrade-$$"
VOLUME="ragagent-pgroonga-upgrade-$$"
PASSWORD="upgrade-only"
DB_PORT=""

cleanup() {
  docker rm -f "${NAME}" >/dev/null 2>&1 || true
  docker volume rm -f "${VOLUME}" >/dev/null 2>&1 || true
  rm -rf "${TMP}"
}
trap cleanup EXIT

wait_ready() {
  for _ in $(seq 1 90); do
    if docker exec "${NAME}" pg_isready -h 127.0.0.1 -U postgres -d RagAgent >/dev/null 2>&1; then
      return 0
    fi
    if ! docker container inspect "${NAME}" >/dev/null 2>&1; then
      return 1
    fi
    sleep 1
  done
  return 1
}

run_sql() {
  docker exec -i "${NAME}" psql -U postgres -d RagAgent -v ON_ERROR_STOP=1
}

start_database() {
  local image="$1"
  docker run -d --name "${NAME}" \
    -e POSTGRES_PASSWORD="${PASSWORD}" \
    -e POSTGRES_DB=RagAgent \
    -p 127.0.0.1::5432 \
    -v "${VOLUME}:/var/lib/postgresql/data" \
    "${image}" >/dev/null
  if ! wait_ready; then
    docker logs "${NAME}" >&2 || true
    exit 1
  fi
  local binding
  binding="$(docker port "${NAME}" 5432/tcp)"
  DB_PORT="${binding##*:}"
}

run_flyway() {
  local migrations="$1"
  local command="$2"
  docker run --rm --add-host=host.docker.internal:host-gateway \
    -v "${migrations}:/flyway/sql" \
    "${FLYWAY_IMAGE}" \
    -url="jdbc:postgresql://host.docker.internal:${DB_PORT}/RagAgent" \
    -user=postgres -password="${PASSWORD}" \
    -locations=filesystem:/flyway/sql "${command}"
}

mkdir -p "${TMP}/old"
git -C "${ROOT}" archive "${OLD_REF}" migrations/versioned | tar -x -C "${TMP}/old"
docker volume create "${VOLUME}" >/dev/null
start_database "${OLD_IMAGE}"
# 旧迁移必须由 Flyway 执行，才能覆盖真实历史表与 V1 校验和升级。
run_flyway "${TMP}/old/migrations/versioned" migrate

run_sql <<'SQL'
DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'pg_search') THEN
    RAISE EXCEPTION 'Old installation does not contain pg_search';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_indexes WHERE indexname = 'embeddings_search_idx') THEN
    RAISE EXCEPTION 'Old ParadeDB index is missing';
  END IF;
END $$;

INSERT INTO tenants (id, name, business) VALUES (910003, 'upgrade', 'test');
INSERT INTO knowledge_bases (id, name, tenant_id, embedding_model_id, summary_model_id)
VALUES ('kb-upgrade', 'upgrade', 910003, 'm', 'm');
INSERT INTO embeddings (source_id, source_type, chunk_id, knowledge_id, knowledge_base_id,
                        content, dimension, is_enabled, tenant_id)
VALUES ('th', 0, 'th', 'kn-th', 'kb-upgrade',
        'ระบบรองรับการคืนเงินให้ลูกค้า', 0, TRUE, 910003),
       ('fr', 0, 'fr', 'kn-fr', 'kb-upgrade',
        'Le service français expose les paramètres du compte.', 0, TRUE, 910003);
SQL
run_sql < "${ROOT}/deploy/db/prepare-paradedb-upgrade.sql"

docker stop "${NAME}" >/dev/null
docker rm "${NAME}" >/dev/null
start_database "${NEW_IMAGE}"
# V1 的新装基线有意改变；repair 只校正迁移元数据，随后由 Flyway 真正执行 V13。
run_flyway "${ROOT}/migrations/versioned" repair
run_flyway "${ROOT}/migrations/versioned" migrate

run_sql <<'SQL'
DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'pgroonga') THEN
    RAISE EXCEPTION 'pgroonga was not installed';
  END IF;
  IF EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'pg_search') THEN
    RAISE EXCEPTION 'pg_search still exists';
  END IF;
  IF EXISTS (SELECT 1 FROM pg_indexes WHERE indexname = 'embeddings_search_idx') THEN
    RAISE EXCEPTION 'Old ParadeDB index still exists';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_indexes WHERE indexname = 'embeddings_content_pgroonga'
                 AND indexdef LIKE '%unify_latin_alphabet_with%') THEN
    RAISE EXCEPTION 'New PGroonga accent-folding index is missing';
  END IF;
  IF NOT EXISTS (SELECT 1 FROM flyway_schema_history WHERE version = '13' AND success) THEN
    RAISE EXCEPTION 'V13 was not applied by Flyway';
  END IF;
  IF (SELECT string_agg(chunk_id, ',' ORDER BY chunk_id) FROM embeddings
      WHERE content &@~ 'คืนเงิน') <> 'th' THEN
    RAISE EXCEPTION 'Pre-upgrade Thai row was not preserved and indexed';
  END IF;
  IF (SELECT string_agg(chunk_id, ',' ORDER BY chunk_id) FROM embeddings
      WHERE content &@~ 'francais') <> 'fr' THEN
    RAISE EXCEPTION 'Pre-upgrade French row was not preserved and accent-fold indexed';
  END IF;
  IF (SELECT string_agg(chunk_id, ',' ORDER BY chunk_id) FROM embeddings
      WHERE content &@~ 'parametres') <> 'fr' THEN
    RAISE EXCEPTION 'Pre-upgrade French parametres row was not accent-fold indexed';
  END IF;
  IF (SELECT content FROM embeddings WHERE chunk_id = 'fr')
     <> 'Le service français expose les paramètres du compte.' THEN
    RAISE EXCEPTION 'Upgrade modified source content';
  END IF;
END $$;
SQL

echo "UPGRADE PASS"
