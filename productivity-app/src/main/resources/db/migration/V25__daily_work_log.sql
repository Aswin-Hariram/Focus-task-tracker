create table daily_work_log (
    work_date date primary key,
    active boolean not null default false,
    activity_revision bigint not null default 0,
    prompted_revision bigint not null default 0,
    reason varchar(24) check (reason in
        ('LEAVE', 'WEEKEND', 'PUBLIC_HOLIDAY', 'SICK', 'TRAVEL', 'BREAK', 'OFFLINE', 'OTHER')),
    location varchar(16) check (location in ('OFFICE', 'WFH_OFFERED', 'WFH_TAKEN', 'OTHERS')),
    note varchar(200) not null default ''
);

insert into daily_work_log(work_date, active, reason)
select work_date, work_date in (select work_date from work_activity_dates), reason
from (
    select work_date, reason from work_day_reasons
    union all
    select distinct work_date, cast(null as varchar(24)) from work_activity_dates
    where work_date not in (select work_date from work_day_reasons)
) records;

drop view work_activity_dates;
drop table work_day_reasons;
drop table work_activity_days;

create view work_activity_dates as
    select work_date from daily_work_log where active
    union all select cast(occurred_at as date) from task_activity where action in ('CREATED', 'UPDATED', 'STATUS_CHANGED', 'COMPLETED', 'SESSION')
    union all select cast(created_at as date) from tasks
    union all select cast(created_at as date) from progress_updates
    union all select cast(updated_at as date) from progress_updates
    union all select cast(created_at as date) from attachments
    union all select cast(created_at as date) from reference_links
    union all select cast(created_at as date) from task_time_logs
    union all select cast(updated_at as date) from task_time_logs;
