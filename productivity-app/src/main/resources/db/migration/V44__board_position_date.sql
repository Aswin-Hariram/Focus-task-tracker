alter table tasks add column board_position_date date;
update tasks set board_position_date = planned_date where board_position is not null;
