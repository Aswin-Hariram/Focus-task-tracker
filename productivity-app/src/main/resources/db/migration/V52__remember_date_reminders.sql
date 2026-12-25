alter table remember_blocks add column remind_at timestamp with time zone;
create index idx_remember_due_dates on remember_blocks(remind_at);
