-- =============================================================================
-- 00_extensions.sql —— 新 V1 的扩展基线
-- =============================================================================
-- 新库不再需要 uuid-ossp：代理键由应用侧雪花算法（MyBatis-Plus ASSIGN_ID）生成。
-- 部署镜像自带 vector / pgroonga / pg_trgm 的二进制，这里只声明依赖。
CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pgroonga;
CREATE EXTENSION IF NOT EXISTS pg_trgm;