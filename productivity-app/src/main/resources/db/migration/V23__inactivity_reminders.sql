alter table workspace_settings add column inactivity_reminders boolean not null default true;
alter table workspace_settings add column working_days integer not null default 31 check (working_days between 0 and 127);
alter table workspace_settings add column inactivity_snoozed_on date;

create table work_activity_days (
    work_date date primary key
);

create table work_day_reasons (
    work_date date primary key,
    reason varchar(24) not null check (reason in
        ('LEAVE', 'WEEKEND', 'PUBLIC_HOLIDAY', 'SICK', 'TRAVEL', 'BREAK', 'OFFLINE', 'OTHER'))
);

create table work_holidays (
    work_date date primary key
);

create view work_activity_dates as
    select work_date from work_activity_days
    union all select cast(occurred_at as date) from task_activity where action in ('CREATED', 'UPDATED', 'STATUS_CHANGED', 'COMPLETED', 'SESSION')
    union all select cast(created_at as date) from tasks
    union all select cast(created_at as date) from progress_updates
    union all select cast(updated_at as date) from progress_updates
    union all select cast(created_at as date) from attachments
    union all select cast(created_at as date) from reference_links
    union all select cast(created_at as date) from task_time_logs
    union all select cast(updated_at as date) from task_time_logs;
