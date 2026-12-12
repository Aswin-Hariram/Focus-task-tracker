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

