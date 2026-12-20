package com.medicine.repository.identity;

import com.medicine.api.dto.identity.CareOperatorDTO;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface CareOperationMapper {
    @Insert("""
            INSERT INTO patient_care_operation (tenant_id, patient_id, resource_type, resource_id,
                operator_type, operator_account_id, binding_id, operator_name, operator_relationship, created_at)
            VALUES (#{tenantId}, #{patientId}, #{type}, #{resourceId}, #{actor.operatorType},
                #{actor.accountId}, #{actor.bindingId}, #{actor.name}, #{actor.relationship}, #{actor.recordedAt})
            """)
    int insert(@Param("tenantId") Long tenantId, @Param("patientId") Long patientId,
            @Param("type") String type, @Param("resourceId") Long resourceId, @Param("actor") CareOperatorDTO actor);

    @Select("""
            SELECT operator_type, operator_account_id AS account_id, binding_id, operator_name AS name,
                   operator_relationship AS relationship, created_at AS recorded_at
            FROM patient_care_operation WHERE tenant_id = #{tenantId} AND resource_type = #{type}
                AND resource_id = #{resourceId} ORDER BY id DESC LIMIT 1
            """)
    CareOperatorDTO latest(@Param("tenantId") Long tenantId, @Param("type") String type, @Param("resourceId") Long resourceId);
}
