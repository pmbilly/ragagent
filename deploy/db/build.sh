#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")"

TAG="${TAG:-17-pgvector-pgroonga}"
REPO="${REPO:-ragagent/postgres}"
PLATFORM="${PLATFORM:-linux/amd64}"
PUSH=0
if [[ "${1:-}" == "--push" ]]; then
  PUSH=1
elif [[ $# -gt 0 ]]; then
  echo "未知参数：${1}（仅支持 --push）" >&2
  exit 2
fi

docker buildx build --platform "${PLATFORM}" --load \
  --build-arg "BUILD_DATE=$(date -u +%Y-%m-%dT%H:%M:%SZ)" \
  --build-arg "HTTP_PROXY=${HTTP_PROXY:-}" \
  --build-arg "HTTPS_PROXY=${HTTPS_PROXY:-}" \
  -t "${REPO}:${TAG}" .

if [[ "${PUSH}" -eq 1 ]]; then
  docker push "${REPO}:${TAG}"
fi
