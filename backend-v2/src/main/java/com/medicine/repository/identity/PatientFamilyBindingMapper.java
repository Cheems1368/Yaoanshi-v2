package com.medicine.repository.identity;

import com.medicine.domain.identity.PatientFamilyBinding;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
public interface PatientFamilyBindingMapper {

    @Select("""
            SELECT id, patient_id, family_account_id, family_display_name, invited_at, expires_at, relationship_type, status, authorized_at, unbound_at, unbound_reason,
                   creator, create_time, updater, update_time, deleted, tenant_id
            FROM patient_family_binding
            WHERE tenant_id = #{tenantId} AND patient_id = #{patientId} AND status = 'ACTIVE' AND deleted = 0
            ORDER BY authorized_at DESC
            """)
    List<PatientFamilyBinding> selectActiveByPatientId(@Param("tenantId") Long tenantId, @Param("patientId") Long patientId);

    @Select("""
            SELECT id, patient_id, family_account_id, family_display_name, invited_at, expires_at, relationship_type, status, authorized_at, unbound_at, unbound_reason,
                   creator, create_time, updater, update_time, deleted, tenant_id
            FROM patient_family_binding
            WHERE tenant_id = #{tenantId} AND family_account_id = #{familyAccountId} AND status = 'ACTIVE' AND deleted = 0
            ORDER BY authorized_at DESC
            """)
    List<PatientFamilyBinding> selectActiveByFamilyAccountId(@Param("tenantId") Long tenantId, @Param("familyAccountId") Long familyAccountId);

    @Select("""
            SELECT id, patient_id, family_account_id, family_display_name, invited_at, expires_at, relationship_type, status, authorized_at, unbound_at, unbound_reason,
                   creator, create_time, updater, update_time, deleted, tenant_id
            FROM patient_family_binding
            WHERE tenant_id = #{tenantId} AND id = #{id} AND deleted = 0
            LIMIT 1
            """)
    PatientFamilyBinding selectByIdAndTenant(@Param("tenantId") Long tenantId, @Param("id") Long id);

    @Select("""
            SELECT COUNT(1)
            FROM patient_family_binding
            WHERE tenant_id = #{tenantId} AND patient_id = #{patientId} AND status = 'ACTIVE' AND deleted = 0
            """)
    int countActiveByPatientId(@Param("tenantId") Long tenantId, @Param("patientId") Long patientId);

    @Select("""
            SELECT id, patient_id, family_account_id, family_display_name, invited_at, expires_at, relationship_type, status, authorized_at, unbound_at, unbound_reason,
                   creator, create_time, updater, update_time, deleted, tenant_id
            FROM patient_family_binding
            WHERE tenant_id = #{tenantId}
              AND patient_id = #{patientId}
              AND family_account_id = #{familyAccountId}
              AND status = 'ACTIVE'
              AND deleted = 0
            LIMIT 1
            """)
    PatientFamilyBinding selectActiveBinding(
            @Param("tenantId") Long tenantId,
            @Param("patientId") Long patientId,
            @Param("familyAccountId") Long familyAccountId
    );

    @Insert("""
            INSERT INTO patient_family_binding (
                patient_id, family_account_id, family_display_name, invited_at, expires_at, relationship_type, status, authorized_at, unbound_at, unbound_reason,
                creator, create_time, updater, update_time, deleted, tenant_id
            ) VALUES (
                #{patientId}, #{familyAccountId}, #{familyDisplayName}, #{invitedAt}, #{expiresAt}, #{relationshipType}, #{status}, #{authorizedAt}, #{unboundAt}, #{unboundReason},
                #{creator}, #{createTime}, #{updater}, #{updateTime}, #{deleted}, #{tenantId}
            )
            """)
    @Options(useGeneratedKeys = true, keyProperty = "id")
    int insert(PatientFamilyBinding binding);

    @Update("""
            UPDATE patient_family_binding
            SET status = #{status},
                family_display_name = #{familyDisplayName},
                relationship_type = #{relationshipType},
                authorized_at = #{authorizedAt},
                unbound_at = #{unboundAt},
                unbound_reason = #{unboundReason},
                updater = #{updater},
                update_time = #{updateTime}
            WHERE tenant_id = #{tenantId} AND id = #{id} AND deleted = 0
            """)
    int updateStatus(PatientFamilyBinding binding);

    // Serialize short identity changes across create/accept/bind to avoid role and capacity races.
    @Select("SELECT tenant_id FROM family_binding_guard WHERE tenant_id = #{tenantId} FOR UPDATE")
    Long lockChanges(@Param("tenantId") Long tenantId);

    @Update("""
            UPDATE patient_family_binding SET status = 'EXPIRED', update_time = UTC_TIMESTAMP(), updater = 'family-expiry'
            WHERE tenant_id = #{tenantId} AND status = 'PENDING' AND expires_at <= UTC_TIMESTAMP() AND deleted = 0
            """)
    int expireInvitations(@Param("tenantId") Long tenantId);

    @Select("""
            SELECT * FROM patient_family_binding
            WHERE tenant_id = #{tenantId} AND patient_id = #{patientId} AND deleted = 0
              AND (status = 'ACTIVE' OR (status = 'PENDING' AND expires_at > UTC_TIMESTAMP()))
            ORDER BY id DESC
            """)
    List<PatientFamilyBinding> selectOpenByPatientId(@Param("tenantId") Long tenantId, @Param("patientId") Long patientId);

    @Select("""
            SELECT * FROM patient_family_binding
            WHERE tenant_id = #{tenantId} AND family_account_id = #{accountId} AND status = 'PENDING'
              AND expires_at > UTC_TIMESTAMP() AND deleted = 0 ORDER BY id DESC
            """)
    List<PatientFamilyBinding> selectInvitations(@Param("tenantId") Long tenantId, @Param("accountId") Long accountId);

    @Update("""
            UPDATE patient_family_binding SET status = 'SUPERSEDED', update_time = UTC_TIMESTAMP(), updater = 'family-accept'
            WHERE tenant_id = #{tenantId} AND family_account_id = #{accountId} AND status = 'PENDING' AND deleted = 0
            """)
    int supersedeInvitations(@Param("tenantId") Long tenantId, @Param("accountId") Long accountId);

    @Select("""
            SELECT * FROM patient_family_binding WHERE tenant_id = #{tenantId} AND family_account_id = #{accountId}
                AND status = 'ACTIVE' AND deleted = 0 LOCK IN SHARE MODE
            """)
    List<PatientFamilyBinding> selectActiveForCare(@Param("tenantId") Long tenantId, @Param("accountId") Long accountId);

    @Select("""
            SELECT p.app_account_id FROM patient p JOIN app_account a ON a.tenant_id = p.tenant_id AND a.id = p.app_account_id
            WHERE p.tenant_id = #{tenantId} AND p.id = #{patientId} AND p.deleted = 0 AND a.status = 'ACTIVE' AND a.deleted = 0
            UNION
            SELECT b.family_account_id FROM patient_family_binding b JOIN app_account a ON a.tenant_id = b.tenant_id AND a.id = b.family_account_id
            JOIN patient p ON p.tenant_id = b.tenant_id AND p.id = b.patient_id AND p.deleted = 0
            WHERE b.tenant_id = #{tenantId} AND b.patient_id = #{patientId} AND b.status = 'ACTIVE' AND b.deleted = 0
              AND a.status = 'ACTIVE' AND a.deleted = 0
            """)
    List<Long> notificationRecipients(@Param("tenantId") Long tenantId, @Param("patientId") Long patientId);
}
