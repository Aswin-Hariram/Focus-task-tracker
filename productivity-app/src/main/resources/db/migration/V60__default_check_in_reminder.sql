alter table workspace_settings alter column check_in_reminder set default '09:00';

update workspace_settings
set check_in_reminder = '09:00'
where check_in_reminder = '';
