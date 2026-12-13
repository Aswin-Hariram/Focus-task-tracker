-- A recorded work session establishes that the task was In Progress by its start.
insert into task_activity (task_id, task_name, category_id, category_name, category_color,
                           action, status, occurred_at)
select t.id, t.name, c.id, c.name, c.color, 'STATUS_CHANGED', 'IN_PROGRESS', min(s.started_at)
from tasks t
join categories c on c.id = t.category_id
join task_time_logs s on s.task_id = t.id
where s.started_at >= t.created_at
  and (t.completed_at is null or s.started_at < t.completed_at)
  and not exists (
      select 1 from task_activity a
      where a.task_id = t.id and a.action = 'STATUS_CHANGED' and a.status = 'IN_PROGRESS'
  )
group by t.id, t.name, c.id, c.name, c.color;
