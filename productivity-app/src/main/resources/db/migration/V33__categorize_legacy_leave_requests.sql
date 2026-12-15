update leave_requests
set request_type = 'LEAVE', category = 'ANNUAL'
where category is null and (request_type = 'LEAVE' or status = 'LEAVE');

update daily_work_log
set leave_category = 'ANNUAL'
where leave_category is null
  and location is null
  and reason = 'LEAVE'
  and leave_request_id in (
      select id from leave_requests
      where request_type = 'LEAVE' and category = 'ANNUAL' and status = 'LEAVE'
  );
