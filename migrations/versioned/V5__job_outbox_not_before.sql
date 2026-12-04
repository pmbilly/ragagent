-- outbox 延迟投递：relay 只取已到期行；延迟由写入端与业务同事务落定。
ALTER TABLE public.job_outbox ADD COLUMN not_before timestamptz;
UPDATE public.job_outbox SET not_before = created_at WHERE not_before IS NULL;
ALTER TABLE public.job_outbox ADD COLUMN max_retries integer NOT NULL DEFAULT 3;
CREATE UNIQUE INDEX uq_job_outbox_pending_dedupe ON public.job_outbox (dedupe_key)
    WHERE dedupe_key IS NOT NULL AND status IN ('pending', 'dispatched');
