alter table task_activity add column board_effective_at timestamp;
alter table task_activity add column board_planned_date date;
alter table task_activity add column board_deadline date;
alter table task_activity add column board_priority varchar(20);
create index idx_task_activity_board_effective on task_activity(task_id, board_effective_at);
