ALTER TABLE medication_plan_item
    ADD COLUMN source_self_reported_medication_id BIGINT NULL,
    ADD UNIQUE KEY uk_plan_report_source (tenant_id, plan_id, source_self_reported_medication_id);
