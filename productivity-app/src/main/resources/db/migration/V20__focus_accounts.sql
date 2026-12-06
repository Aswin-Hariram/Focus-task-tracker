create table focus_accounts (
    id uuid primary key,
    email varchar(254) not null unique,
    full_name varchar(120) not null,
    salt varchar(32) not null,
    password_hash varchar(64) not null
);
