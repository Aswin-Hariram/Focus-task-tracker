create table procedure_runs (
    id uuid primary key,
    item_id uuid not null references remember_items(id) on delete cascade,
    procedure_id uuid not null,
    snapshot text not null,
    completed_steps integer not null default 0 check (completed_steps >= 0),
    notes varchar(3000) not null default '',
    revision bigint not null default 0,
    started_at timestamp not null default current_timestamp,
    finished_at timestamp
);

create index idx_procedure_runs_item on procedure_runs(item_id, procedure_id, started_at);
