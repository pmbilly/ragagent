-- 挂件渠道的客户登录模式：anonymous（仅访客）/ upgradeable（访客可升级为客户）/ required（必须登录）。
-- sso_secret 与 sso_secret_prev 是宿主后端签发客户身份的密钥：两列并存以支持轮换（新密钥生效后旧密钥仍可验签一轮）。
-- 存量渠道一律 anonymous，行为与当前一致。

ALTER TABLE public.embed_channels
    ADD COLUMN IF NOT EXISTS auth_mode character varying(16) DEFAULT 'anonymous'::character varying NOT NULL;

ALTER TABLE public.embed_channels
    ADD COLUMN IF NOT EXISTS sso_secret character varying(128);

ALTER TABLE public.embed_channels
    ADD COLUMN IF NOT EXISTS sso_secret_prev character varying(128);
