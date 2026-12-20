alter table tasks add column archived_from_task_id bigint;
create index idx_tasks_archived_from_task on tasks(archived_from_task_id);
