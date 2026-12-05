-- 访客级限流：在 per-IP 与渠道全局之外按访客/客户独立计数（同 IP 多访客互不挤占，
-- 单访客刷量不再只靠渠道全局兜底）。登录客户使用 customer 桶，匿名使用 visitor 桶。
ALTER TABLE public.embed_channels ADD COLUMN visitor_rate_limit_per_minute integer DEFAULT 20 NOT NULL;
ALTER TABLE public.embed_channels ADD COLUMN visitor_rate_limit_per_day integer DEFAULT 1000 NOT NULL;