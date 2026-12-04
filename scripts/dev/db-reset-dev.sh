#!/usr/bin/env bash
# 清空本地 dev 数据卷并重建 postgres / redis。仅用于本地开发；生产禁止使用。
# 新 V1 是破坏性基线重建：旧 dev 卷的 Flyway 历史与表结构都不再匹配。
set -euo pipefail
cd "$(dirname "$0")/../.." || exit 1

cat <<'EOF'
⚠️ 这会删除 docker compose 的全部数据卷（Postgres/Redis 本地数据）。
   生产/预发环境禁止使用；有需要保留的数据请先 pg_dump。
EOF

read -r -p "确认继续？输入 yes： " answer
if [ "$answer" != "yes" ]; then
    echo "已取消。"
    exit 1
fi

docker compose down -v
docker compose up -d postgres redis

printf '等待 PostgreSQL 就绪'
for _ in $(seq 1 60); do
    if docker compose exec -T postgres pg_isready -U postgres -d RagAgent >/dev/null 2>&1; then
        printf '\n✓ PostgreSQL 已就绪（首次启动由应用执行新 V1）\n'
        exit 0
    fi
    printf '.'
    sleep 1
done
printf '\n✗ PostgreSQL 60 秒内未就绪，请查看 docker compose logs postgres\n'
exit 1