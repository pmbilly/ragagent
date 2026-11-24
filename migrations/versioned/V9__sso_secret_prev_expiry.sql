-- SSO 密钥轮换的过渡窗口：旧密钥只在一个明确的时间窗内可验签，到期自动失效。
-- 需要立刻切断时由管理面显式吊销（清空 sso_secret_prev 与本列）。
ALTER TABLE public.embed_channels
    ADD COLUMN sso_secret_prev_expires_at timestamp with time zone;
