create table remember_collections (
    name varchar(80) primary key
);

create table remember_items (
    id uuid primary key,
    title varchar(160) not null,
    description varchar(3000) not null default '',
    collection varchar(80) references remember_collections(name),
    tags varchar(500) not null default '',
    state varchar(12) not null default 'active' check (state in ('active', 'archived', 'trash')),
    pinned boolean not null default false,
    source_task_id bigint,
    revision bigint not null default 0,
    created_at timestamp not null default current_timestamp,
    updated_at timestamp not null default current_timestamp
);

create table remember_blocks (
    id uuid not null,
    item_id uuid not null references remember_items(id) on delete cascade,
    parent_block_id uuid,
    type varchar(20) not null,
    title varchar(160) not null default '',
    body text not null,
    sort_order integer not null check (sort_order >= 0),
    primary key (item_id, id),
    foreign key (item_id, parent_block_id) references remember_blocks(item_id, id) on delete cascade
);

insert into remember_items (id, title, source_task_id, created_at, updated_at)
select cast('00000001-0000-0' || substr(lpad(cast(t.id as varchar), 19, '0'), 1, 3) || '-'
            || substr(lpad(cast(t.id as varchar), 19, '0'), 4, 4) || '-'
            || substr(lpad(cast(t.id as varchar), 19, '0'), 8, 12) as uuid),
       t.name, t.id, min(p.created_at), max(p.updated_at)
from progress_updates p join tasks t on t.id = p.task_id
where trim(coalesce(p.reminder, '')) <> ''
group by t.id, t.name;

insert into remember_blocks (id, item_id, type, title, body, sort_order)
select cast('00000002-0000-0' || substr(lpad(cast(p.id as varchar), 19, '0'), 1, 3) || '-'
            || substr(lpad(cast(p.id as varchar), 19, '0'), 4, 4) || '-'
            || substr(lpad(cast(p.id as varchar), 19, '0'), 8, 12) as uuid),
       i.id, 'text', 'Imported task reminder', p.reminder,
       row_number() over (partition by p.task_id order by p.recorded_at, p.id) - 1
from progress_updates p join remember_items i on p.task_id = i.source_task_id
where trim(coalesce(p.reminder, '')) <> '';
