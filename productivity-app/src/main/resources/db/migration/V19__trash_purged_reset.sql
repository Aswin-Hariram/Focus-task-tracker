alter table workspace_settings
    add column purged_reset_after_id bigint not null default 0;
