package com.medicine.repository.notification;

import com.medicine.domain.notification.NotificationLog;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface NotificationLogMapper {

    @Select("""
            SELECT COALESCE(MAX(id), 0) FROM notification_log
            WHERE tenant_id = #{tenantId} AND deleted = 0 AND target_type = 'PHARMACIST'
              AND (target_id = #{pharmacistId} OR target_id = 0)
            """)
    long inboxAnchor(@Param("tenantId") Long tenantId, @Param("pharmacistId") Long pharmacistId);

    @Select("""
            SELECT * FROM notification_log
            WHERE tenant_id = #{tenantId} AND deleted = 0 AND target_type = 'PHARMACIST'
              AND (target_id = #{pharmacistId} OR target_id = 0) AND id > #{afterId}
              AND business_type IN ('HELP_ORDER_SUBMITTED', 'NEW_MEDICATION_REVIEW', 'HELP_ORDER_PATIENT_REPLY', 'HELP_ORDER_DOCTOR_DECISION')
            ORDER BY id ASC LIMIT 101
            """)
    List<NotificationLog> inbox(@Param("tenantId") Long tenantId, @Param("pharmacistId") Long pharmacistId,
                                @Param("afterId") long afterId);

    @Insert("""
            INSERT INTO notification_log (
                target_type, target_id, channel, business_type, business_id, scheduled_at, sent_at, delivery_status, failure_code, failure_reason, payload_json,
                creator, create_time, updater, update_time, deleted, tenant_id
            ) VALUES (
                #{targetType}, #{targetId}, #{channel}, #{businessType}, #{businessId}, #{scheduledAt}, #{sentAt}, #{deliveryStatus}, #{failureCode}, #{failureReason}, #{payloadJson},
                #{creator}, #{createTime}, #{updater}, #{updateTime}, #{deleted}, #{tenantId}
            )
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(NotificationLog log);

    @Select("""
            SELECT id, target_type, target_id, channel, business_type, business_id, scheduled_at, sent_at, delivery_status, failure_code, failure_reason, payload_json,
                   creator, create_time, updater, update_time, deleted, tenant_id
            FROM notification_log
            WHERE tenant_id = #{tenantId} AND id = #{id} AND deleted = 0
            LIMIT 1
            """)
    NotificationLog selectById(@Param("tenantId") Long tenantId, @Param("id") Long id);

    @Select("""
            <script>
            SELECT id, target_type, target_id, channel, business_type, business_id, scheduled_at, sent_at, delivery_status, failure_code, failure_reason, payload_json,
                   creator, create_time, updater, update_time, deleted, tenant_id
            FROM notification_log
            WHERE tenant_id = #{tenantId} AND deleted = 0
            <if test="businessType != null and businessType != ''">
              AND business_type = #{businessType}
            </if>
            <if test="deliveryStatus != null and deliveryStatus != ''">
              AND delivery_status = #{deliveryStatus}
            </if>
            ORDER BY create_time DESC, id DESC
            LIMIT #{offset}, #{pageSize}
            </script>
            """)
    List<NotificationLog> search(
            @Param("tenantId") Long tenantId,
            @Param("businessType") String businessType,
            @Param("deliveryStatus") String deliveryStatus,
            @Param("offset") int offset,
            @Param("pageSize") int pageSize
    );

    @Select("""
            <script>
            SELECT COUNT(1)
            FROM notification_log
            WHERE tenant_id = #{tenantId} AND deleted = 0
            <if test="businessType != null and businessType != ''">
              AND business_type = #{businessType}
            </if>
            <if test="deliveryStatus != null and deliveryStatus != ''">
              AND delivery_status = #{deliveryStatus}
            </if>
            </script>
            """)
    long count(
            @Param("tenantId") Long tenantId,
            @Param("businessType") String businessType,
            @Param("deliveryStatus") String deliveryStatus
    );

    @Update("""
            UPDATE notification_log
            SET channel = #{channel},
                sent_at = #{sentAt},
                delivery_status = #{deliveryStatus},
                failure_code = #{failureCode},
                failure_reason = #{failureReason},
                updater = #{updater},
                update_time = #{updateTime}
            WHERE tenant_id = #{tenantId} AND id = #{id} AND deleted = 0
            """)
    int updateDelivery(NotificationLog log);

    String APP_VISIBLE = """
            n.tenant_id = #{tenantId} AND n.deleted = 0 AND (
              (n.target_type = 'APP_ACCOUNT' AND n.target_id = #{accountId}
                AND (n.business_type != 'MEDICATION_FAMILY_REMINDER' OR EXISTS (
                  SELECT 1 FROM patient_family_binding b JOIN medication_dose_task t ON t.patient_id = b.patient_id AND t.tenant_id = b.tenant_id
                  WHERE b.tenant_id = n.tenant_id AND b.family_account_id = #{accountId} AND b.status = 'ACTIVE' AND b.deleted = 0
                    AND b.id = CAST(JSON_UNQUOTE(JSON_EXTRACT(n.payload_json, '$.bindingId')) AS UNSIGNED)
                    AND t.id = n.business_id AND t.status = 'PENDING' AND t.deleted = 0)))
              OR (n.target_type = 'PATIENT' AND n.target_id IN (
                SELECT p.id FROM patient p WHERE p.tenant_id = #{tenantId} AND p.app_account_id = #{accountId} AND p.deleted = 0
                UNION SELECT b.patient_id FROM patient_family_binding b WHERE b.tenant_id = #{tenantId}
                  AND b.family_account_id = #{accountId} AND b.status = 'ACTIVE' AND b.deleted = 0)))
            """;

    @Select("SELECT COALESCE(MAX(n.id), 0) FROM notification_log n WHERE " + APP_VISIBLE)
    long appAnchor(@Param("tenantId") Long tenantId, @Param("accountId") Long accountId);

    @Select("SELECT n.* FROM notification_log n WHERE " + APP_VISIBLE + " AND n.id > #{afterId} ORDER BY n.id ASC LIMIT 101")
    List<NotificationLog> appInbox(@Param("tenantId") Long tenantId, @Param("accountId") Long accountId, @Param("afterId") long afterId);
}
