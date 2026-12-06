-- 平台风控改为全平台一份配置：租户级覆盖列不再使用。
ALTER TABLE public.tenants DROP COLUMN IF EXISTS risk_control_config;
