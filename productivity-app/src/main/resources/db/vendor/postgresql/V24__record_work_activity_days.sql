create function remember_work_activity_day() returns trigger language plpgsql as $$
begin
    if current_setting('focus.skip_task_activity', true) = 'true' then
        return null;
    end if;

    if tg_op = 'UPDATE' and tg_table_name = 'tasks' then
        if row(new.name, new.description, new.planned_date, new.deadline, new.status, new.priority,
               new.category_id, new.completion_note, new.iteration, new.board_position)
           is not distinct from
           row(old.name, old.description, old.planned_date, old.deadline, old.status, old.priority,
               old.category_id, old.completion_note, old.iteration, old.board_position) then
            return null;
        end if;
    end if;

    insert into work_activity_days(work_date)
    values (case when tg_op = 'INSERT' then new.created_at::date else new.updated_at::date end)
    on conflict do nothing;
    return null;
end
$$;

create trigger remember_task_work after insert or update on tasks
    for each row execute function remember_work_activity_day();
create trigger remember_progress_work after insert or update on progress_updates
    for each row execute function remember_work_activity_day();
create trigger remember_attachment_work after insert or update on attachments
    for each row execute function remember_work_activity_day();
create trigger remember_link_work after insert or update on reference_links
    for each row execute function remember_work_activity_day();
create trigger remember_session_work after insert or update on task_time_logs
    for each row execute function remember_work_activity_day();
create trigger remember_new_iteration_note after insert on task_iterations
    for each row when (new.completion_note is not null)
    execute function remember_work_activity_day();
create trigger remember_iteration_note after update of completion_note on task_iterations
    for each row when (old.completion_note is distinct from new.completion_note)
    execute function remember_work_activity_day();

insert into work_activity_days(work_date)
select distinct work_date from work_activity_dates
on conflict do nothing;
