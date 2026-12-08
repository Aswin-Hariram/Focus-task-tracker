alter table workspace_settings
    add column max_upload_bytes bigint not null default -1;
