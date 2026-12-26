alter table remember_vault_entries add column if not exists pinned boolean not null default false;
create index if not exists idx_remember_vault_entries_pinned on remember_vault_entries(pinned, updated_at desc);
