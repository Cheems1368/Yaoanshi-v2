CREATE TEMPORARY TABLE checkin_request_preflight (
    violations INT NOT NULL,
    CONSTRAINT checkin_request_requires_manual_reconciliation CHECK (violations = 0)
);
INSERT INTO checkin_request_preflight
SELECT COUNT(*) FROM (
    SELECT tenant_id, operator_id, client_request_id
    FROM medication_checkin_record
    WHERE client_request_id IS NOT NULL AND operator_id IS NOT NULL
    GROUP BY tenant_id, operator_id, client_request_id HAVING COUNT(*) > 1
) duplicates;
DROP TEMPORARY TABLE checkin_request_preflight;

-- V14 on main already stores UTC task times and a 64-character request ID.
ALTER TABLE medication_checkin_record
    DROP INDEX uk_checkin_client_request,
    ADD UNIQUE KEY uk_checkin_client_request (tenant_id, operator_id, client_request_id);
