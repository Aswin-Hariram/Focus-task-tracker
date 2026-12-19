alter table daily_work_log add column classification_reason varchar(24)
    constraint daily_work_log_classification_reason_check check (classification_reason in
        ('WORK', 'LEAVE', 'WEEKEND', 'PUBLIC_HOLIDAY', 'SICK', 'TRAVEL', 'BREAK', 'OFFLINE', 'OTHER'));
update daily_work_log set classification_reason = reason where reason is not null;
alter table daily_work_log drop column reason;
alter table daily_work_log rename column classification_reason to reason;

create or replace view work_activity_dates as
    select work_date from daily_work_log where active or reason = 'WORK'
    union all select cast(occurred_at as date) from task_activity where action in ('CREATED', 'UPDATED', 'STATUS_CHANGED', 'COMPLETED', 'SESSION')
    union all select cast(created_at as date) from tasks
    union all select cast(created_at as date) from progress_updates
    union all select cast(updated_at as date) from progress_updates
    union all select cast(created_at as date) from attachments
    union all select cast(created_at as date) from reference_links
    union all select cast(created_at as date) from task_time_logs
    union all select cast(updated_at as date) from task_time_logs;
