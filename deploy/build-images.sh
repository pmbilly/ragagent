#!/usr/bin/env bash
# 构建 ragagent 生产镜像（linux/amd64），供 `docker load` 到服务器使用。
#
#   VERSION=01b9820 ./deploy/build-images.sh            # 全量：后端 jar + 前端 dist + 三个镜像
#   ./deploy/build-images.sh --save                     # 额外导出 deploy/.build/images.tar.gz
#   ./deploy/build-images.sh --skip-frontend            # 重建后端与数据库镜像（jar 有改动时）
#
# 本机是 arm64、目标是 amd64：Maven 与 Vite 都在本机原生跑，镜像里只做 COPY，
# 避免在容器内模拟 x86 编译。
set -euo pipefail

ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
BUILD="$ROOT/deploy/.build"
PLATFORM=${PLATFORM:-linux/amd64}
# 版本口径：显式 VERSION > 本机 .env 的 APP_VERSION（与页面展示同源）> git 短 sha。
ENV_APP_VERSION=""
if [ -f "$ROOT/.env" ]; then
  ENV_APP_VERSION=$(grep -m1 '^APP_VERSION=' "$ROOT/.env" | cut -d= -f2- | tr -d '\r' | sed 's/[[:space:]]*$//')
fi
VERSION=${VERSION:-${ENV_APP_VERSION:-$(git -C "$ROOT" rev-parse --short HEAD)}}
# 构建时间随镜像烘焙：页面「版本信息」显示的是这枚镜像的构建时间，不是容器启动时间。
BUILD_TIME=${BUILD_TIME:-$(date -u +%Y-%m-%dT%H:%M:%SZ)}

JAVA_HOME=${JAVA_HOME:-/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home}
NODE_BIN=${NODE_BIN:-/opt/homebrew/opt/node@22/bin}
export JAVA_HOME
export PATH="$NODE_BIN:$JAVA_HOME/bin:/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin"

save=0
skip_backend=0
skip_frontend=0
for arg in "$@"; do
  case "$arg" in
    --save) save=1 ;;
    --skip-backend) skip_backend=1 ;;
    --skip-frontend) skip_frontend=1 ;;
    *) echo "未知参数: $arg" >&2; exit 2 ;;
  esac
done

stage_backend() {
  echo "== 后端：Maven 打包（跳过测试与 spotless 检查，闸门在 CI） =="
  mvn -B -q -f "$ROOT/pom.xml" -DskipTests -Dspotless.check.skip=true clean package
  rm -rf "$BUILD/app"
  mkdir -p "$BUILD/app"
  cp "$ROOT/backend/app/target/app-0.0.1-SNAPSHOT.jar" "$BUILD/app/app.jar"
  cp -R "$ROOT/migrations/versioned" "$BUILD/app/generated-migrations"
}

stage_frontend() {
  echo "== 前端：Vite 构建 =="
  if [ ! -d "$ROOT/frontend/node_modules" ]; then
    ( cd "$ROOT/frontend" && pnpm install --frozen-lockfile )
  fi
  ( cd "$ROOT/frontend" && VITE_IS_DOCKER=true VITE_FRONTEND_VERSION="$VERSION" VITE_FRONTEND_COMMIT="$VERSION" pnpm run build )
  rm -rf "$BUILD/ui"
  mkdir -p "$BUILD/ui"
  cp -R "$ROOT/frontend/dist" "$BUILD/ui/dist"
  # 预压缩静态资源：配合容器 nginx 的 gzip_static，命中 .gz 就直接发送，
  # 省掉每次请求现压的 CPU（2 核机器上 1 MB 的包现压要几十毫秒，还会拖 TTFB）。
  if command -v gzip >/dev/null 2>&1; then
    find "$BUILD/ui/dist" -type f \( -name '*.js' -o -name '*.css' -o -name '*.html' \) -size +1k \
      -exec sh -c 'gzip -9 -c "$1" > "$1.gz"' _ {} \;
    echo "== 预压缩完成：$(find "$BUILD/ui/dist" -name '*.gz' | wc -l | tr -d ' ') 个 .gz =="
  fi
  cp "$ROOT/frontend/nginx.conf" "$ROOT/frontend/nginx-api-proxy.conf" \
     "$ROOT/frontend/nginx-http.conf" "$ROOT/frontend/docker-entrypoint.sh" "$BUILD/ui/"
}

[ "$skip_backend" -eq 1 ] || stage_backend
[ "$skip_frontend" -eq 1 ] || stage_frontend

echo "== 镜像：ragagent/postgres:17-pgvector-pgroonga ($PLATFORM) =="
PLATFORM="$PLATFORM" bash "$ROOT/deploy/db/build.sh"

if [ "$skip_backend" -eq 0 ]; then
  echo "== 镜像：ragagent-server:$VERSION ($PLATFORM) =="
  docker buildx build --platform "$PLATFORM" --load \
    --build-arg VERSION="$VERSION" --build-arg BUILD_TIME="$BUILD_TIME" \
    -f "$ROOT/deploy/Dockerfile.app" -t "ragagent-server:$VERSION" "$BUILD/app"
fi
if [ "$skip_frontend" -eq 0 ]; then
  echo "== 镜像：ragagent-ui:$VERSION ($PLATFORM) =="
  docker buildx build --platform "$PLATFORM" --load \
    -f "$ROOT/deploy/Dockerfile.ui" -t "ragagent-ui:$VERSION" "$BUILD/ui"
fi

docker images --format '{{.Repository}}:{{.Tag}}\t{{.Size}}' | grep -E "ragagent-(server|ui):$VERSION" || true

if [ "$save" -eq 1 ]; then
  echo "== 导出 $BUILD/images.tar.gz =="
  docker save $(for t in ragagent-server ragagent-ui; do
      docker image inspect "$t:$VERSION" >/dev/null 2>&1 && echo "$t:$VERSION"
    done) ragagent/postgres:17-pgvector-pgroonga | gzip -1 > "$BUILD/images.tar.gz"
  ls -lh "$BUILD/images.tar.gz"
fi
