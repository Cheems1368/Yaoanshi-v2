-- Fail before changing existing relationships; never choose or delete a legacy binding.
CREATE TEMPORARY TABLE family_binding_preflight (
    violations INT NOT NULL,
    CONSTRAINT family_binding_requires_manual_reconciliation CHECK (violations = 0)
);
INSERT INTO family_binding_preflight
SELECT COUNT(*) FROM (
    SELECT tenant_id, family_account_id FROM patient_family_binding
    WHERE status = 'ACTIVE' AND deleted = 0
    GROUP BY tenant_id, family_account_id HAVING COUNT(*) > 1
    UNION ALL
    SELECT tenant_id, patient_id FROM patient_family_binding
    WHERE status = 'ACTIVE' AND deleted = 0
    GROUP BY tenant_id, patient_id HAVING COUNT(*) > 2
    UNION ALL
    SELECT b.tenant_id, b.family_account_id FROM patient_family_binding b
    JOIN patient p ON p.tenant_id = b.tenant_id AND p.app_account_id = b.family_account_id AND p.deleted = 0
    WHERE b.status = 'ACTIVE' AND b.deleted = 0
) conflicts;
DROP TEMPORARY TABLE family_binding_preflight;

CREATE TABLE family_binding_guard (
    tenant_id BIGINT NOT NULL PRIMARY KEY
);
INSERT INTO family_binding_guard (tenant_id) VALUES (1);

ALTER TABLE patient_family_binding
    MODIFY authorized_at DATETIME NULL,
    ADD family_display_name VARCHAR(64) NULL,
    ADD invited_at DATETIME NULL,
    ADD expires_at DATETIME NULL,
    ADD active_family_account_id BIGINT GENERATED ALWAYS AS
        (CASE WHEN status = 'ACTIVE' AND deleted = 0 THEN family_account_id ELSE NULL END) STORED,
    ADD UNIQUE KEY uk_family_single_active (tenant_id, active_family_account_id),
    ADD KEY idx_family_invitation (tenant_id, family_account_id, status, expires_at);

CREATE TABLE patient_care_operation (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    patient_id BIGINT NOT NULL,
    resource_type VARCHAR(32) NOT NULL,
    resource_id BIGINT NOT NULL,
    operator_type VARCHAR(20) NOT NULL,
    operator_account_id BIGINT NOT NULL,
    binding_id BIGINT NULL,
    operator_name VARCHAR(64) NULL,
    operator_relationship VARCHAR(20) NULL,
    created_at DATETIME NOT NULL,
    KEY idx_care_resource (tenant_id, resource_type, resource_id, id),
    KEY idx_care_patient (tenant_id, patient_id, id)
);

CREATE TABLE family_dose_reminder (
    tenant_id BIGINT NOT NULL,
    binding_id BIGINT NOT NULL,
    dose_task_id BIGINT NOT NULL,
    created_at DATETIME NOT NULL,
    PRIMARY KEY (tenant_id, binding_id, dose_task_id)
);
