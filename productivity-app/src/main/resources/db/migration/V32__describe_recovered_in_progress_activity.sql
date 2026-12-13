-- Describe recovered starts using the task title and the work recorded at that time.
update task_activity
set note = 'Started work on ' || task_name || '.'
    || coalesce((
        select chr(10) || chr(10) || nullif(trim(s.note), '')
        from task_time_logs s
        where s.task_id = task_activity.task_id and s.started_at = task_activity.occurred_at
        order by s.id
        fetch first 1 row only
    ), '')
where action = 'STATUS_CHANGED'
  and status = 'IN_PROGRESS'
  and previous_status is null
  and note is null
  and occurred_at = (
      select min(s.started_at)
      from task_time_logs s
      join tasks t on t.id = s.task_id
      where s.task_id = task_activity.task_id and s.started_at >= t.created_at
        and (t.completed_at is null or s.started_at < t.completed_at)
  );
