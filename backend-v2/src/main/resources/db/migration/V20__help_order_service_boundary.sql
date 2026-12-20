ALTER TABLE help_order
    ADD COLUMN submitted_outside_service_hours BIT(1) NULL,
    ADD COLUMN pharmacist_response_due_at DATETIME NULL,
    ADD COLUMN pharmacist_first_responded_at DATETIME NULL,
    ADD COLUMN doctor_response_due_at DATETIME NULL,
    ADD COLUMN doctor_first_responded_at DATETIME NULL,
    ADD COLUMN resolution_note TEXT NULL;

UPDATE help_order
SET priority = 'URGENT'
WHERE deleted = b'0' AND requires_offline_emergency = b'1' AND priority <> 'URGENT';

-- ASSIGNED and the legacy first_responded_at can include a claim with no answer.
UPDATE help_order ho
JOIN (
    SELECT tenant_id, help_order_id,
           MIN(CASE WHEN operator_type = 'PHARMACIST' AND event_type IN
               ('PHARMACIST_REPLY', 'ESCALATED_TO_DOCTOR', 'CLOSED', 'REJECTED')
               AND (event_type <> 'CLOSED' OR NULLIF(TRIM(content), '') IS NOT NULL)
               THEN create_time END) AS pharmacist_at,
           MIN(CASE WHEN operator_type = 'DOCTOR' AND event_type IN
               ('DOCTOR_REPLY', 'DOCTOR_DECISION', 'CLOSED', 'REJECTED')
               AND (event_type <> 'CLOSED' OR NULLIF(TRIM(content), '') IS NOT NULL)
               THEN create_time END) AS doctor_at
    FROM help_order_event
    WHERE deleted = b'0' AND operator_id > 0
    GROUP BY tenant_id, help_order_id
) history ON history.tenant_id = ho.tenant_id AND history.help_order_id = ho.id
SET ho.pharmacist_first_responded_at = IF(history.pharmacist_at >= ho.create_time, history.pharmacist_at, NULL),
    ho.doctor_first_responded_at = IF(history.doctor_at >= ho.create_time, history.doctor_at, NULL)
WHERE ho.deleted = b'0' AND ho.requires_offline_emergency = b'0';

-- Copy only a professional conclusion recorded in the event log.
UPDATE help_order ho
JOIN (
    SELECT tenant_id, help_order_id, MAX(id) AS event_id
    FROM help_order_event
    WHERE deleted = b'0' AND to_status = 'CLOSED' AND operator_id > 0
      AND ((event_type = 'CLOSED' AND operator_type IN ('PHARMACIST', 'DOCTOR'))
           OR (event_type = 'DOCTOR_DECISION' AND operator_type = 'DOCTOR'))
    GROUP BY tenant_id, help_order_id
) latest ON latest.tenant_id = ho.tenant_id AND latest.help_order_id = ho.id
JOIN help_order_event event ON event.id = latest.event_id
SET ho.resolution_note = NULLIF(TRIM(event.content), '')
WHERE ho.deleted = b'0' AND ho.requires_offline_emergency = b'0' AND ho.status = 'CLOSED';
