-- V2：resource_bindings.owner_id 从 varchar(64) 收窄为 bigint。
--
-- 依据（2026-12-03 拍板）：owner_type 只会是 knowledge / message，二者主键均为 bigint，
-- 不存在外部主体 owner；V1 曾在「多态归属」例外清单里保留字符串，本迁移收窄为 bigint，
-- 让 join 不再依赖 CAST。分域源 migrations/schema/40_mcp_datasource_storage.sql 暂不改
-- （改源会重算 V1 checksum，存量库无法通过 Flyway 校验）；下次基线重建时折叠。
--
-- 预检：任何非数字 owner_id 都让迁移失败（Flyway 事务内回滚），避免静默丢值。
DO $$
DECLARE
    bad_count bigint;
BEGIN
    SELECT count(*) INTO bad_count
      FROM public.resource_bindings
     WHERE owner_id !~ '^[0-9]+$';
    IF bad_count > 0 THEN
        RAISE EXCEPTION 'resource_bindings.owner_id 含 % 个非数字值，无法转换为 bigint', bad_count;
    END IF;
END $$;

ALTER TABLE public.resource_bindings
    ALTER COLUMN owner_id TYPE bigint USING owner_id::bigint;