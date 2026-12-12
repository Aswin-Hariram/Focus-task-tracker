-- Account schemas previously discovered only the shared migrations.
create or replace function remember_work_activity_day() returns trigger language plpgsql as $$
begin
    if current_setting('focus.skip_task_activity', true) = 'true' then
        return null;
    end if;

    if tg_op = 'UPDATE' and tg_table_name = 'tasks' then
        if row(new.name, new.description, new.planned_date, new.deadline, new.status, new.priority,
               new.category_id, new.completion_note, new.iteration, new.board_position,
               case when new.timer_status = 'RUNNING' then new.timer_started_at end)
           is not distinct from
           row(old.name, old.description, old.planned_date, old.deadline, old.status, old.priority,
               old.category_id, old.completion_note, old.iteration, old.board_position,
               case when new.timer_status = 'RUNNING' and old.timer_status = 'RUNNING' then old.timer_started_at end) then
            return null;
        end if;
    end if;

    insert into daily_work_log(work_date, active, activity_revision)
    values (case when tg_op = 'INSERT' then new.created_at::date else new.updated_at::date end, true, 1)
    on conflict (work_date) do update
        set active = true, activity_revision = daily_work_log.activity_revision + 1
        where daily_work_log.location is null or not daily_work_log.active;
    return null;
end
$$;

create or replace trigger remember_task_work after insert or update on tasks
    for each row execute function remember_work_activity_day();
create or replace trigger remember_progress_work after insert or update on progress_updates
    for each row execute function remember_work_activity_day();
create or replace trigger remember_attachment_work after insert or update on attachments
    for each row execute function remember_work_activity_day();
create or replace trigger remember_link_work after insert or update on reference_links
    for each row execute function remember_work_activity_day();
create or replace trigger remember_session_work after insert or update on task_time_logs
    for each row execute function remember_work_activity_day();
create or replace trigger remember_new_iteration_note after insert on task_iterations
    for each row when (new.completion_note is not null)
    execute function remember_work_activity_day();
create or replace trigger remember_iteration_note after update of completion_note on task_iterations
    for each row when (old.completion_note is distinct from new.completion_note)
    execute function remember_work_activity_day();

insert into daily_work_log(work_date, active)
select distinct work_date, true from work_activity_dates
on conflict (work_date) do update set active = true where not daily_work_log.active;
