# PostgreSQL 17 + pgvector + PGroonga，供 dev、CI 与 Testcontainers 共用。
# pgvector 来自 PGDG 源；PGroonga 来自 packages.groonga.org。
FROM postgres:17-trixie

RUN apt-get update \
 && apt-get install -y --no-install-recommends ca-certificates lsb-release wget \
 && wget -q https://packages.groonga.org/debian/groonga-apt-source-latest-$(lsb_release --codename --short).deb \
 && apt-get install -y --no-install-recommends ./groonga-apt-source-latest-$(lsb_release --codename --short).deb \
 && rm -f ./groonga-apt-source-latest-*.deb \
 && apt-get update \
 && apt-get install -y --no-install-recommends \
        postgresql-17-pgvector \
        postgresql-17-pgdg-pgroonga \
 && rm -rf /var/lib/apt/lists/*

COPY init/ /docker-entrypoint-initdb.d/

ARG BUILD_DATE=unknown
LABEL org.opencontainers.image.title="ragagent-postgres" \
      org.opencontainers.image.description="PostgreSQL 17 with pgvector and PGroonga" \
      org.opencontainers.image.created="${BUILD_DATE}"
