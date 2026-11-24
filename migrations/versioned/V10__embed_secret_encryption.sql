-- embed 渠道三列密钥（sso_secret / sso_secret_prev / webhook_secret）改经 CryptoService
-- （AES-256-GCM，enc:v1: 前缀）加密存储：密文显著长于明文，三列放宽为 text。
-- 代码侧同时收紧旧密钥的存活口径：sso_secret_prev 没有明确到期时刻即不可用（不再"无期限 = 长期有效"），
-- 这里给存量行按 updated_at + 24h 回填，保持"轮换后一天过渡"的原意。
ALTER TABLE public.embed_channels
    ALTER COLUMN sso_secret TYPE text,
    ALTER COLUMN sso_secret_prev TYPE text,
    ALTER COLUMN webhook_secret TYPE text;

UPDATE public.embed_channels
   SET sso_secret_prev_expires_at = updated_at + interval '24 hours'
 WHERE sso_secret_prev IS NOT NULL AND sso_secret_prev_expires_at IS NULL;
