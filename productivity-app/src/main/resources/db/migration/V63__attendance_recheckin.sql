alter table daily_work_log add column if not exists worked_ms bigint not null default 0;
alter table daily_work_log add column if not exists checkout_snoozed_on date;

update daily_work_log
set worked_ms = greatest(0, checked_out_at_ms - checked_in_at_ms)
where checked_in_at_ms is not null
  and checked_out_at_ms is not null
  and worked_ms = 0;
