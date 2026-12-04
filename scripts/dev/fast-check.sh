#!/usr/bin/env bash
# 日常快检：单元 + 架构 + 守卫；跳过 @SpringBootTest / @Tag("slow")。
# 全量门（PR/发布）：mvn -B clean verify，不带 -Pfast。
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../.."

if [ -z "${JAVA_HOME:-}" ] && [ -d /opt/homebrew/opt/openjdk@21 ]; then
  export JAVA_HOME="/opt/homebrew/opt/openjdk@21"
  export PATH="${JAVA_HOME}/bin:${PATH}"
fi

mvn -B -Pfast -pl backend/app -am test
echo "✓ fast check passed; before PR/release run: mvn -B clean verify"
