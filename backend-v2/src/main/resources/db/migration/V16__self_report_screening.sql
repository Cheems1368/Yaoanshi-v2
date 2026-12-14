ALTER TABLE help_order
    ADD COLUMN screening_status VARCHAR(24),
    ADD COLUMN screening_risk_level VARCHAR(12),
    ADD COLUMN screening_checked_at DATETIME,
    ADD COLUMN screening_result_json JSON,
    ADD COLUMN screening_failure_code VARCHAR(40),
    ADD COLUMN confirmation_hash CHAR(64),
    ADD UNIQUE KEY uk_help_order_confirmation (tenant_id, confirmation_hash);

UPDATE help_order
SET screening_status = 'PENDING_RECHECK', screening_failure_code = 'LEGACY_UNVERIFIED'
WHERE category = 'NEW_MEDICATION_REVIEW' AND deleted = 0
  AND status IN ('SUBMITTED', 'PHARMACIST_IN_PROGRESS');
