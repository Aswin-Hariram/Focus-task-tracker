alter table tasks add column starred boolean not null default false;
alter table tasks add column starred_at timestamp;
create index idx_task_starred on tasks(starred, starred_at);
