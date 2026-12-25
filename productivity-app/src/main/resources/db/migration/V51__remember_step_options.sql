alter table remember_blocks add column optional_step boolean not null default false;
alter table remember_blocks add column required_step_id uuid;
alter table procedure_runs add column skipped_steps varchar(18500) not null default '';
