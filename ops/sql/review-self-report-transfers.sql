-- V17+ read-only review. A missing historical source needs manual verification.
WITH review AS (
    SELECT s.tenant_id, s.id AS report_id, s.transferred_plan_item_id, p.id AS plan_id,
           CASE
               WHEN s.status <> 'TRANSFERRED' THEN 'UNEXPECTED_TARGET'
               WHEN i.id IS NULL OR p.id IS NULL THEN 'MISSING_TARGET'
               WHEN p.patient_id <> s.patient_id THEN 'PATIENT_MISMATCH'
               WHEN p.status = 'DRAFT' THEN 'DRAFT_TARGET'
               WHEN BINARY TRIM(i.drug_name) <> BINARY TRIM(s.drug_name) THEN 'DRUG_MISMATCH'
               WHEN i.source_self_reported_medication_id IS NULL THEN 'UNVERIFIED_LEGACY_SOURCE'
               WHEN i.source_self_reported_medication_id <> s.id THEN 'SOURCE_MISMATCH'
           END AS reason
    FROM self_reported_medication s
    LEFT JOIN medication_plan_item i
        ON i.id = s.transferred_plan_item_id AND i.tenant_id = s.tenant_id AND i.deleted = 0
    LEFT JOIN medication_plan p
        ON p.id = i.plan_id AND p.tenant_id = s.tenant_id AND p.deleted = 0
    WHERE s.deleted = 0 AND (s.status = 'TRANSFERRED' OR s.transferred_plan_item_id IS NOT NULL)
)
SELECT tenant_id, report_id, transferred_plan_item_id, plan_id, reason
FROM review WHERE reason IS NOT NULL
ORDER BY tenant_id, report_id;
