insert into task_activity (task_id, task_name, category_id, category_name, category_color,
                           action, status, occurred_at)
select t.id, t.name, c.id, c.name, c.color, 'STATUS_CHANGED', 'IN_PROGRESS',
       coalesce(started_at_creation.occurred_at,
                case when first_exit.occurred_at is not null
                     then greatest(t.created_at, first_exit.occurred_at - interval '0.000001' second) end,
                t.updated_at, t.created_at)
from tasks t
join categories c on c.id = t.category_id
left join (
    select task_id, min(occurred_at) as occurred_at
    from task_activity
    where action = 'CREATED' and status = 'IN_PROGRESS'
    group by task_id
) started_at_creation on started_at_creation.task_id = t.id
left join (
    select task_id, min(occurred_at) as occurred_at
    from task_activity
    where action in ('STATUS_CHANGED', 'COMPLETED') and previous_status = 'IN_PROGRESS'
    group by task_id
) first_exit on first_exit.task_id = t.id
where (started_at_creation.task_id is not null or first_exit.task_id is not null or t.status = 'IN_PROGRESS')
  and not exists (
      select 1 from task_activity a
      where a.task_id = t.id and a.action = 'STATUS_CHANGED' and a.status = 'IN_PROGRESS'
  );
