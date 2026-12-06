-- outbox 领取租约：relay 用 SKIP LOCKED 原子领取，领取时写 dispatched_at；
-- 超过租约仍未收口（sent）的行视为中继崩溃，由回收扫描退回 pending 重投。
-- 没有这一列时，崩溃在 enqueue 与 markSent 之间的行会永久停在 dispatched。
ALTER TABLE public.job_outbox ADD COLUMN dispatched_at timestamptz;

-- 回收扫描只关心 dispatched 且未收口的行，部分索引避免全表扫描。
CREATE INDEX idx_job_outbox_leased ON public.job_outbox (dispatched_at)
    WHERE status = 'dispatched';
