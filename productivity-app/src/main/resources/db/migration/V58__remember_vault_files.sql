create table remember_vault_files (
    id uuid primary key,
    entry_id uuid not null references remember_vault_entries(id) on delete cascade,
    meta_iv varchar(32) not null,
    meta_ct text not null,
    file_iv varchar(32) not null,
    size_bytes bigint not null check (size_bytes >= 0),
    content bytea not null,
    created_at timestamp not null default current_timestamp
);

create index if not exists idx_remember_vault_files_entry on remember_vault_files(entry_id, created_at desc);
