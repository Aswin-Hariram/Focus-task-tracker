alter table task_time_logs add column progress_update_id bigint unique
    references progress_updates(id) on delete set null;
