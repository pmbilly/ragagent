-- customers.quota 是未执行的配额占位（无任何限制消费点，存量全为 {}）；
-- 前端已移除配额编辑，后端同步删除死列。
ALTER TABLE public.customers DROP COLUMN IF EXISTS quota;
