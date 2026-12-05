#!/usr/bin/env bash
# 停掉 java-server-up.sh 起的后端。
#
# 用法：
#   scripts/dev/java-server-down.sh            # 或 --stop（参数被忽略，兼容文档里的旧写法）
#
# 为什么需要它：HANDOFF §8 与 README 约定 `scripts/*-down.sh --stop`，
# 文件缺失时该命令静默失败（`bash: no such file`），端口会被旧进程占用；
# 端口被占用会让 `java-server-up.sh` 起不来，就绪探测还可能打到旧进程上
# 并打印 "ready" ✗，陈旧 jar 的全端点 500 因而被掩盖。
# up 脚本自挡端口占用；本脚本负责停服。
#
# 实现取"按端口找进程树"：监听该端口的 JVM 就是要停的那个，
# 与它是 `java -jar` 还是 `mvn spring-boot:run` 起的无关。
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=dev-env.sh
source "${SCRIPT_DIR}/dev-env.sh"

pids_on_port() {
    lsof -ti :"${JAVA_PORT}" 2>/dev/null || true
}

PIDS="$(pids_on_port)"
if [ -z "${PIDS}" ]; then
    echo "==> 端口 ${JAVA_PORT} 空闲，无需停服"
    exit 0
fi

echo "==> 停止 :${JAVA_PORT} 上的进程：$(echo "${PIDS}" | tr '\n' ' ')"
echo "${PIDS}" | xargs kill 2>/dev/null || true

for _ in $(seq 1 15); do
    sleep 1
    if [ -z "$(pids_on_port)" ]; then
        echo "==> 已优雅停止"
        exit 0
    fi
done

echo "==> 优雅停止超时，改为强制 kill"
pids_on_port | xargs kill -9 2>/dev/null || true
sleep 1
if [ -z "$(pids_on_port)" ]; then
    echo "==> 已强制停止"
else
    echo "✗ 端口 ${JAVA_PORT} 仍被占用：$(pids_on_port | tr '\n' ' ')"
    exit 1
fi
