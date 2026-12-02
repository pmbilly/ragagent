# ragagent 服务端镜像（组合根模块 = backend/app）。
# 构建：docker build -t ragagent-server .
# 运行：环境变量见 .env.example（DB_*/REDIS_*/SYSTEM_AES_KEY/DOCREADER_ADDR）。
#
# 多阶段：
#   1. maven+JDK21 构建 app.jar（含 proto 生成、migrations 同步）
#   2. JRE 21 运行时
# 前端是独立的 nginx 容器（frontend/Dockerfile），与本镜像仅通过 HTTP/SSE 通信。
#
# 镜像构建已进入 CI 的 `docker` job（.github/workflows/ci.yml），模块路径腐化会被当场逮住。

FROM maven:3.9-eclipse-temurin-21 AS builder
WORKDIR /build

# 先拷贝全部 pom（含根 pom），最大化层缓存
COPY pom.xml ./
COPY backend/framework/pom.xml ./backend/framework/
COPY backend/model-runtime/pom.xml ./backend/model-runtime/
COPY backend/retrieval-engine/pom.xml ./backend/retrieval-engine/
COPY backend/agent-engine/pom.xml ./backend/agent-engine/
COPY backend/app/pom.xml ./backend/app/
# proto 源目录是生成代码的唯一来源（framework 的 OTLP、app 的 docreader）——漏拷即编译失败
COPY otlp-proto ./otlp-proto
COPY docreader ./docreader
COPY migrations ./migrations
# 后端模块整目录拷贝（含 backend/config 的 checkstyle 配置）
COPY backend ./backend

# 产物名随 Maven 坐标（app-0.0.1-SNAPSHOT.jar）；repackage 会留下 .jar.original，不能误取。
# cache mount 让重复构建复用 ~/.m2（BuildKit）。
# -DskipTests：镜像构建不跑测试（闸门在 CI 的 backend job）。
# spotless ratchet 自 seed tag 需 .git 上下文，而 .dockerignore 排除了 .git ⇒ 显式跳过。
# exec 守卫（scripts/run-guards.sh，绑在 process-test-classes）同理不进镜像：builder 里没有 python3，
# 且守卫要扫工作树与 git 基线；它们在 CI 的 guards/backend job 跑，镜像只验「能打包」。
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -DskipTests -Dspotless.check.skip=true -Dexec.skip=true package \
    && cp backend/app/target/app-0.0.1-SNAPSHOT.jar /app.jar \
    && test -s /app.jar

FROM eclipse-temurin:21-jre

# CI / 本地构建可注入镜像身份；未传则保持 unknown，不伪造版本号。
ARG VERSION=unknown
ARG BUILD_TIME=
ENV RAGAGENT_SYSTEM_VERSION=$VERSION \
    RAGAGENT_SYSTEM_BUILD_TIME=$BUILD_TIME

WORKDIR /app

# 健康检查要发 HTTP（探 TCP 端口在 Spring 上下文起来之前就会通过，等于没检）。
# 镜像基于 Ubuntu，装 curl 是最小代价；/health 无需认证（common/web/HealthController）。
RUN apt-get update -qq \
    && apt-get install -y -qq --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

# 非 root 运行（-m 建 home，避免依赖 HOME 的子进程异常）
RUN useradd -m -s /bin/bash --uid 1001 ragagent

COPY --from=builder /app.jar app.jar

# Flyway 迁移：application.yml 声明 `filesystem:./build/generated-migrations`，那是**相对工作目录**
# 的路径 ⇒ 镜像里必须落到 /app/build/generated-migrations。原 Dockerfile 没拷 ⇒ 全新容器启动即无 schema
# （Flyway 静默落到空的 classpath 位置，不报错、直到第一条查询才炸）。
COPY --from=builder /build/migrations/versioned ./build/generated-migrations/

# 本地文件持久目录（非 root 可写）；生产用 -v 挂到这里
RUN mkdir -p /app/data/files && chown -R ragagent:ragagent /app/data

USER ragagent

# 环境变量：DB_*/REDIS_*/SYSTEM_AES_KEY/DOCREADER_ADDR/STREAM_MANAGER_TYPE/
# RETRIEVE_DRIVER/BUILTIN_MODELS_CONFIG —— 见 .env.example
ENV DB_HOST=localhost \
    DB_PORT=5432 \
    DB_NAME=RagAgent \
    REDIS_HOST=localhost \
    REDIS_PORT=6379 \
    DOCREADER_ADDR=localhost:50051 \
    LOCAL_STORAGE_BASE_DIR=/app/data/files

EXPOSE 8080
# 健康检查打 /health（与 k8s 探针、docker healthcheck 同端点）。
# 注意它只证明 Spring 上下文已就绪，不证明数据库连通 —— 存活与就绪是两件事，此处只做存活。
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=5 \
    CMD curl -fsS "http://127.0.0.1:${SERVER_PORT:-8080}/health" || exit 1

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
