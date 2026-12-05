-- 会话令牌迁 Sa-Token（access/refresh 双逻辑，Redis DAO）：旧 auth_tokens 表退役。
-- 撤销/登出/改密/成员移除由 Sa-Token 会话与 DAO 吊销标记承担，不再需要落库令牌行。
DROP TABLE IF EXISTS public.auth_tokens;