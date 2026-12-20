package com.medicine.repository.notification;

import com.medicine.domain.notification.FamilyReminderCandidate;
import org.apache.ibatis.annotations.*;
import java.util.List;

@Mapper
public interface FamilyReminderMapper {
    @Select("""
            SELECT t.id AS task_id, t.patient_id, b.id AS binding_id, b.family_account_id AS account_id
            FROM medication_dose_task t
            JOIN patient_family_binding b ON b.tenant_id = t.tenant_id AND b.patient_id = t.patient_id AND b.status = 'ACTIVE' AND b.deleted = 0
            JOIN app_account a ON a.tenant_id = b.tenant_id AND a.id = b.family_account_id AND a.status = 'ACTIVE' AND a.deleted = 0
            WHERE t.tenant_id = 1 AND t.deleted = 0 AND t.status = 'PENDING'
              AND t.scheduled_at <= DATE_SUB(UTC_TIMESTAMP(), INTERVAL 30 MINUTE)
              AND t.scheduled_at > DATE_SUB(UTC_TIMESTAMP(), INTERVAL 24 HOUR)
              AND NOT EXISTS (SELECT 1 FROM family_dose_reminder r
                WHERE r.tenant_id = t.tenant_id AND r.binding_id = b.id AND r.dose_task_id = t.id)
            ORDER BY t.id, b.id LIMIT 200
            """)
    List<FamilyReminderCandidate> due();

    @Insert("""
            INSERT IGNORE INTO family_dose_reminder (tenant_id, binding_id, dose_task_id, created_at)
            VALUES (1, #{bindingId}, #{taskId}, UTC_TIMESTAMP())
            """)
    int reserve(@Param("bindingId") Long bindingId, @Param("taskId") Long taskId);
}
