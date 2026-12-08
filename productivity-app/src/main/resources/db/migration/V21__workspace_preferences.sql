alter table workspace_settings add column theme_preference varchar(16) not null default 'auto';
alter table workspace_settings add column sidebar_collapsed boolean not null default false;
alter table workspace_settings add column ui_preferences text not null default '{}';
