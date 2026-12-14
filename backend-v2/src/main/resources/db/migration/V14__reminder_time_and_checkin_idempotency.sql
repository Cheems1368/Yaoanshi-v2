ALTER TABLE medication_checkin_record
    ADD COLUMN client_request_id VARCHAR(36) NULL,
    ADD UNIQUE KEY uk_checkin_client_request (tenant_id, operator_id, client_request_id);

-- Preserve a recoverable snapshot before correcting the legacy wall-clock task times.
CREATE TABLE medication_task_time_v14_backup AS
SELECT id, tenant_id, scheduled_at, locked_after, update_time, updater
FROM medication_dose_task
WHERE deleted = b'0' AND status = 'PENDING'
  AND task_date >= DATE(DATE_ADD(UTC_TIMESTAMP(), INTERVAL 8 HOUR));

UPDATE medication_dose_task t
INNER JOIN medication_task_time_v14_backup b ON b.id = t.id AND b.tenant_id = t.tenant_id
SET t.scheduled_at = DATE_SUB(b.scheduled_at, INTERVAL 8 HOUR),
    t.locked_after = DATE_ADD(DATE_SUB(b.scheduled_at, INTERVAL 8 HOUR), INTERVAL 24 HOUR),
    t.update_time = UTC_TIMESTAMP(), t.updater = 'v14-reminder-time';
