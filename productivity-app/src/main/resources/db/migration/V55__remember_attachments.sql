create table remember_attachments (
    id uuid primary key,
    item_id uuid not null references remember_items(id) on delete cascade,
    file_name varchar(255) not null,
    content_type varchar(120) not null,
    size_bytes bigint not null check (size_bytes >= 0),
    content bytea not null,
    created_at timestamp not null default current_timestamp
);

create index if not exists idx_remember_attachments_item on remember_attachments(item_id, created_at desc);
