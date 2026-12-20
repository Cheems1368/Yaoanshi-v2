-- Read only. Times are UTC. Review candidates against plan events before any correction.
SELECT tenant_id, patient_id, COUNT(*) AS active_count, GROUP_CONCAT(id ORDER BY id) AS plan_ids
FROM medication_plan
WHERE deleted = 0 AND status = 'ACTIVE'
GROUP BY tenant_id, patient_id HAVING COUNT(*) > 1;

SELECT t.tenant_id, t.patient_id, t.plan_id, t.id AS task_id, t.scheduled_at, t.notification_status
FROM medication_dose_task t
JOIN medication_plan p ON p.tenant_id = t.tenant_id AND p.id = t.plan_id
WHERE p.deleted = 0 AND p.status = 'REPLACED' AND t.deleted = 0
  AND t.status = 'PENDING' AND t.scheduled_at >= UTC_TIMESTAMP();

SELECT t.tenant_id, t.patient_id, t.plan_id, t.id AS deleted_task_id, r.id AS checkin_id
FROM medication_checkin_record r
JOIN medication_dose_task t ON t.tenant_id = r.tenant_id AND t.id = r.dose_task_id
WHERE r.deleted = 0 AND r.is_effective = 1 AND t.deleted = 1;

SELECT tenant_id, patient_id, plan_id, plan_item_id, scheduled_at, COUNT(*) AS copies,
       SUM(deleted = 0) AS visible_count
FROM medication_dose_task
GROUP BY tenant_id, patient_id, plan_id, plan_item_id, scheduled_at HAVING COUNT(*) > 1;

SELECT t.tenant_id, t.patient_id, t.plan_id, t.id AS task_id, t.scheduled_at, p.effective_from, p.effective_to
FROM medication_dose_task t
JOIN medication_plan p ON p.tenant_id = t.tenant_id AND p.id = t.plan_id
WHERE p.deleted = 0 AND t.deleted = 0
  AND (t.scheduled_at < p.effective_from OR t.scheduled_at > p.effective_to
       OR (p.status = 'REPLACED' AND t.scheduled_at = p.effective_to));
