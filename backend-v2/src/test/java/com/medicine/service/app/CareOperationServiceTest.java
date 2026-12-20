package com.medicine.service.app;

import com.medicine.api.dto.identity.CareOperatorDTO;
import com.medicine.domain.identity.AppAccount;
import com.medicine.domain.identity.Patient;
import com.medicine.domain.identity.PatientFamilyBinding;
import com.medicine.repository.identity.CareOperationMapper;
import com.medicine.service.auth.AppPatientService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CareOperationServiceTest {
    @Test
    void keepsTheActorAtOperationTimeWithoutIdentityMaterial() {
        CareOperationMapper mapper = mock(CareOperationMapper.class);
        CareOperationService service = new CareOperationService(mapper);
        AppAccount account = new AppAccount(); account.setId(51L);
        Patient patient = new Patient(); patient.setId(31L); patient.setName("患者");
        PatientFamilyBinding binding = new PatientFamilyBinding();
        binding.setId(41L); binding.setFamilyDisplayName("张敏"); binding.setRelationshipType("女儿");
        service.record(new AppPatientService.AccessContext(account, patient, "FAMILY", binding), "PROFILE", 31L);
        binding.setFamilyDisplayName("后来更名"); binding.setStatus("UNBOUND");
        ArgumentCaptor<CareOperatorDTO> actor = ArgumentCaptor.forClass(CareOperatorDTO.class);
        verify(mapper).insert(eq(1L), eq(31L), eq("PROFILE"), eq(31L), actor.capture());
        assertThat(actor.getValue().getName()).isEqualTo("张敏");
        assertThat(actor.getValue().getRelationship()).isEqualTo("女儿");
        assertThat(actor.getValue().getBindingId()).isEqualTo(41L);
        assertThat(actor.getValue().getAccountId()).isEqualTo(51L);
    }

    @Test
    void preservesMissingHistoricalOperatorAsMissing() {
        CareOperationMapper mapper = mock(CareOperationMapper.class);
        assertThat(new CareOperationService(mapper).latest("CHECKIN", 1L)).isNull();
    }
}
