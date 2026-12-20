package com.medicine.service.app;

import com.medicine.api.dto.identity.CareOperatorDTO;
import com.medicine.repository.identity.CareOperationMapper;
import com.medicine.service.auth.AppPatientService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

@Service
public class CareOperationService {
    private final CareOperationMapper mapper;

    public CareOperationService(CareOperationMapper mapper) { this.mapper = mapper; }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(AppPatientService.AccessContext context, String resourceType, Long resourceId) {
        CareOperatorDTO actor = new CareOperatorDTO();
        actor.setAccountId(context.appAccount().getId());
        actor.setOperatorType(context.operatorType());
        actor.setName(context.patient().getName());
        if (context.binding() != null) {
            actor.setBindingId(context.binding().getId());
            actor.setName(context.binding().getFamilyDisplayName());
            actor.setRelationship(context.binding().getRelationshipType());
        }
        actor.setRecordedAt(LocalDateTime.now(ZoneOffset.UTC));
        mapper.insert(1L, context.patient().getId(), resourceType, resourceId, actor);
    }

    public CareOperatorDTO latest(String resourceType, Long resourceId) {
        return mapper.latest(1L, resourceType, resourceId);
    }
}
