create table remember_item_tasks (
    item_id uuid not null references remember_items(id) on delete cascade,
    task_id bigint not null,
    sort_order integer not null default 0 check (sort_order >= 0),
    primary key (item_id, task_id)
);

create index if not exists idx_remember_item_tasks_task on remember_item_tasks(task_id);

insert into remember_item_tasks (item_id, task_id, sort_order)
select id, source_task_id, 0
from remember_items
where source_task_id is not null
on conflict do nothing;
