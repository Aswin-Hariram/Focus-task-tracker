alter table work_holidays add column optional boolean not null default false;
alter table work_holidays add column reason varchar(200) not null default '';
