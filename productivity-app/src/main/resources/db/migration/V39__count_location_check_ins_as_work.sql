create or replace view work_activity_dates as
    select work_date from daily_work_log where active or reason = 'WORK' or location is not null
    union all select cast(occurred_at as date) from task_activity where action in ('CREATED', 'UPDATED', 'STATUS_CHANGED', 'COMPLETED', 'SESSION')
    union all select cast(created_at as date) from tasks
    union all select cast(created_at as date) from progress_updates
    union all select cast(updated_at as date) from progress_updates
    union all select cast(created_at as date) from attachments
    union all select cast(created_at as date) from reference_links
    union all select cast(created_at as date) from task_time_logs
    union all select cast(updated_at as date) from task_time_logs;
