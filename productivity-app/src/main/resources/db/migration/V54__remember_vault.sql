create table remember_vault_config (
    id integer primary key check (id = 1),
    salt varchar(64) not null,
    iterations integer not null check (iterations >= 100000 and iterations <= 2000000),
    verifier_iv varchar(32) not null,
    verifier_ct text not null,
    updated_at timestamp not null default current_timestamp
);

create table remember_vault_entries (
    id uuid primary key,
    iv varchar(32) not null,
    ciphertext text not null,
    revision bigint not null default 0,
    created_at timestamp not null default current_timestamp,
    updated_at timestamp not null default current_timestamp
);

create index if not exists idx_remember_vault_entries_updated on remember_vault_entries(updated_at desc);
