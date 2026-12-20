package com.medicine.service.auth;

import com.medicine.api.dto.auth.BindPatientRequest;
import com.medicine.api.dto.identity.AppFamilyBindingDTO;
import com.medicine.api.dto.identity.AppPatientSummaryDTO;
import com.medicine.api.dto.identity.CreateFamilyBindingRequest;
import com.medicine.api.dto.identity.AcceptFamilyInvitationRequest;
import com.medicine.common.exception.BusinessException;
import com.medicine.domain.identity.AppAccount;
import com.medicine.domain.identity.Patient;
import com.medicine.domain.identity.PatientFamilyBinding;
import com.medicine.repository.identity.AppAccountMapper;
import com.medicine.repository.identity.PatientFamilyBindingMapper;
import com.medicine.repository.identity.PatientMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AppPatientServiceTest {
    @Mock private org.springframework.context.ApplicationEventPublisher events;

    @Mock
    private PatientMapper patientMapper;

    @Mock
    private AppAccountMapper appAccountMapper;

    @Mock
    private PatientFamilyBindingMapper patientFamilyBindingMapper;

    @InjectMocks
    private AppPatientService appPatientService;

    @Test
    void shouldInsertPatientBindingWhenNoExistingRecord() {
        AppAccount appAccount = appAccount(1001L, "13800138000");
        when(appAccountMapper.selectActiveByMobile(1L, "13800138000")).thenReturn(appAccount);
        when(patientMapper.selectByAppAccountId(1L, 1001L)).thenReturn(null);
        when(patientMapper.selectByHospitalPatientId(1L, "HZY-1001")).thenReturn(null);
        when(patientMapper.selectByMobileAndHospitalPatientId(1L, "13800138000", "HZY-1001")).thenReturn(null);
        doAnswer(invocation -> {
            Patient patient = invocation.getArgument(0);
            patient.setId(3001L);
            return 1;
        }).when(patientMapper).insert(any(Patient.class));

        AppPatientSummaryDTO result = appPatientService.bindPatient("13800138000", bindRequest("HZY-1001"));

        assertThat(result.getId()).isEqualTo(3001L);
        assertThat(result.isBound()).isFalse();
        assertThat(result.getBindingStatus()).isEqualTo("PENDING");
        assertThat(result.getBoundAt()).isNull();
        verify(patientMapper).insert(any(Patient.class));
        var ordering = org.mockito.Mockito.inOrder(patientFamilyBindingMapper, appAccountMapper);
        ordering.verify(patientFamilyBindingMapper).lockChanges(1L);
        ordering.verify(appAccountMapper).selectActiveByMobile(1L, "13800138000");
    }

    @Test
    void shouldDenyMedicalAccessUntilPharmacistConfirmsBinding() {
        AppAccount account = appAccount(1001L, "13800138000");
        Patient patient = new Patient();
        patient.setId(3001L);
        patient.setBindingStatus("PENDING");
        when(appAccountMapper.selectActiveByMobile(1L, "13800138000")).thenReturn(account);
        when(patientMapper.selectByAppAccountId(1L, 1001L)).thenReturn(patient);

        assertThatThrownBy(() -> appPatientService.requireAccessContext("13800138000"))
                .isInstanceOf(BusinessException.class)
                .hasMessage("PATIENT_BIND_REQUIRES_PHARMACIST_CONFIRM");
    }

    @Test
    void shouldPreserveExistingConfirmedBindingOnResubmission() {
        AppAccount account = appAccount(1001L, "13800138000");
        Patient patient = new Patient();
        patient.setId(3001L);
        patient.setAppAccountId(1001L);
        patient.setHospitalPatientId("HZY-1001");
        patient.setMobile("13800138000");
        patient.setBindingStatus("BOUND");
        LocalDateTime confirmedAt = LocalDateTime.of(2026, 3, 6, 9, 30);
        patient.setBoundAt(confirmedAt);
        when(appAccountMapper.selectActiveByMobile(1L, "13800138000")).thenReturn(account);
        when(patientMapper.selectByAppAccountId(1L, 1001L)).thenReturn(patient);
        when(patientMapper.selectByHospitalPatientId(1L, "HZY-1001")).thenReturn(patient);
        when(patientMapper.selectByMobileAndHospitalPatientId(1L, "13800138000", "HZY-1001")).thenReturn(patient);
        org.mockito.Mockito.lenient().when(patientMapper.lockByIdAndTenant(1L, 3001L)).thenReturn(patient);

        AppPatientSummaryDTO result = appPatientService.bindPatient("13800138000", bindRequest("HZY-1001"));

        assertThat(result.isBound()).isTrue();
        assertThat(patient.getBoundAt()).isEqualTo(confirmedAt);
    }

    @Test
    void shouldRejectBindingWhenHospitalIdAlreadyOwnedByAnotherAccount() {
        AppAccount currentAccount = appAccount(1001L, "13800138000");
        Patient duplicatePatient = new Patient();
        duplicatePatient.setId(3002L);
        duplicatePatient.setAppAccountId(2002L);
        duplicatePatient.setHospitalPatientId("HZY-1001");
        duplicatePatient.setMobile("13900139000");

        when(appAccountMapper.selectActiveByMobile(1L, "13800138000")).thenReturn(currentAccount);
        when(patientMapper.selectByAppAccountId(1L, 1001L)).thenReturn(null);
        when(patientMapper.selectByHospitalPatientId(1L, "HZY-1001")).thenReturn(duplicatePatient);

        assertThatThrownBy(() -> appPatientService.bindPatient("13800138000", bindRequest("HZY-1001")))
                .isInstanceOf(BusinessException.class)
                .hasMessage("PATIENT_BIND_REQUIRES_PHARMACIST_CONFIRM");

        verify(patientMapper, never()).insert(any(Patient.class));
    }

    @Test
    void shouldReadCurrentPatientAndFamilyBindingsFromPersistence() {
        AppAccount appAccount = appAccount(1001L, "13800138000");
        Patient patient = new Patient();
        patient.setId(3001L);
        patient.setAppAccountId(1001L);
        patient.setHospitalPatientId("HZY-1001");
        patient.setMobile("13800138000");
        patient.setName("Test Patient");
        patient.setBindingStatus("BOUND");
        patient.setBoundAt(LocalDateTime.of(2026, 3, 6, 9, 30));

        PatientFamilyBinding binding = new PatientFamilyBinding();
        binding.setId(4001L);
        binding.setPatientId(3001L);
        binding.setFamilyAccountId(5001L);
        binding.setRelationshipType("spouse");
        binding.setStatus("ACTIVE");
        binding.setAuthorizedAt(LocalDateTime.of(2026, 3, 6, 10, 0));

        when(appAccountMapper.selectActiveByMobile(1L, "13800138000")).thenReturn(appAccount);
        when(patientMapper.selectByAppAccountId(1L, 1001L)).thenReturn(patient);
        when(patientFamilyBindingMapper.selectOpenByPatientId(1L, 3001L)).thenReturn(List.of(binding));

        AppPatientSummaryDTO currentPatient = appPatientService.getCurrentPatient("13800138000");
        List<AppFamilyBindingDTO> familyBindings = appPatientService.getFamilyBindings("13800138000");

        assertThat(currentPatient.getHospitalPatientId()).isEqualTo("HZY-1001");
        assertThat(currentPatient.isBound()).isEqualTo(true);
        assertThat(familyBindings).hasSize(1);
        assertThat(familyBindings.get(0).getFamilyAccountId()).isEqualTo(5001L);
    }

    private AppAccount appAccount(Long id, String mobile) {
        AppAccount appAccount = new AppAccount();
        appAccount.setId(id);
        appAccount.setMobile(mobile);
        appAccount.setStatus("ACTIVE");
        return appAccount;
    }

    private BindPatientRequest bindRequest(String hospitalPatientId) {
        BindPatientRequest request = new BindPatientRequest();
        request.setMobile("13800138000");
        request.setHospitalPatientId(hospitalPatientId);
        request.setName("Test Patient");
        return request;
    }

    @Test
    void invitationMustNotGrantCareAccessOrChangeAnExistingAccountIdentity() {
        AppAccount owner = appAccount(1001L, "13800138000");
        owner.setAccountType("PATIENT");
        Patient patient = new Patient();
        patient.setId(3001L);
        AppAccount family = appAccount(5001L, "13900139000");
        family.setAccountType("PATIENT");
        when(appAccountMapper.selectActiveByMobile(1L, owner.getMobile())).thenReturn(owner);
        when(patientMapper.selectByAppAccountId(1L, owner.getId())).thenReturn(patient);
        when(appAccountMapper.selectActiveByMobile(1L, family.getMobile())).thenReturn(family);
        CreateFamilyBindingRequest request = new CreateFamilyBindingRequest();
        request.setFamilyMobile(family.getMobile());
        request.setFamilyDisplayName("张敏");
        request.setRelationshipType("女儿");

        AppFamilyBindingDTO invitation = appPatientService.createFamilyBinding(owner.getMobile(), request);

        assertThat(invitation.getStatus()).isEqualTo("PENDING");
        assertThat(family.getAccountType()).isEqualTo("PATIENT");
        verify(appAccountMapper, never()).updateLoginInfo(any());
    }

    @Test
    void acceptingAnInvitationConfirmsNamesAndClosesOtherInvitations() {
        AppAccount family = appAccount(5001L, "13900139000");
        family.setAccountType("PATIENT");
        PatientFamilyBinding invitation = invitation(5001L);
        Patient patient = new Patient();
        patient.setId(3001L);
        patient.setBindingStatus("BOUND");
        when(appAccountMapper.selectActiveByMobile(1L, family.getMobile())).thenReturn(family);
        when(patientFamilyBindingMapper.selectByIdAndTenant(1L, 4001L)).thenReturn(invitation);
        when(patientMapper.selectByIdAndTenant(1L, 3001L)).thenReturn(patient);
        AcceptFamilyInvitationRequest request = new AcceptFamilyInvitationRequest();
        request.setFamilyDisplayName("张敏");
        request.setRelationshipType("女儿");

        AppFamilyBindingDTO result = appPatientService.acceptInvitation(family.getMobile(), 4001L, request);

        assertThat(result.getStatus()).isEqualTo("ACTIVE");
        assertThat(result.getFamilyDisplayName()).isEqualTo("张敏");
        assertThat(family.getAccountType()).isEqualTo("FAMILY");
        verify(patientFamilyBindingMapper).supersedeInvitations(1L, 5001L);
    }

    @Test
    void expiredOrForeignInvitationCannotBeAccepted() {
        AppAccount family = appAccount(5001L, "13900139000");
        when(appAccountMapper.selectActiveByMobile(1L, family.getMobile())).thenReturn(family);
        PatientFamilyBinding invitation = invitation(5001L);
        invitation.setExpiresAt(LocalDateTime.now().minusDays(1));
        when(patientFamilyBindingMapper.selectByIdAndTenant(1L, 4001L)).thenReturn(invitation);
        assertThatThrownBy(() -> appPatientService.acceptInvitation(family.getMobile(), 4001L, new AcceptFamilyInvitationRequest()))
                .hasMessage("FAMILY_INVITATION_EXPIRED_OR_CLOSED");
        invitation.setFamilyAccountId(6001L);
        assertThatThrownBy(() -> appPatientService.acceptInvitation(family.getMobile(), 4001L, new AcceptFamilyInvitationRequest()))
                .hasMessage("FAMILY_INVITATION_NOT_FOUND");
        verify(patientFamilyBindingMapper, never()).updateStatus(any());
    }

    @Test
    void aPatientAccountCannotBeConvertedByAcceptingAnInvitation() {
        AppAccount family = appAccount(5001L, "13900139000");
        when(appAccountMapper.selectActiveByMobile(1L, family.getMobile())).thenReturn(family);
        when(patientFamilyBindingMapper.selectByIdAndTenant(1L, 4001L)).thenReturn(invitation(5001L));
        when(patientMapper.selectByAppAccountId(1L, 5001L)).thenReturn(new Patient());
        assertThatThrownBy(() -> appPatientService.acceptInvitation(family.getMobile(), 4001L, new AcceptFamilyInvitationRequest()))
                .hasMessage("FAMILY_HAS_PATIENT_PROFILE");
        verify(appAccountMapper, never()).updateLoginInfo(any());
    }

    @Test
    void familyCanLeaveButCannotRemoveAnotherCaregiver() {
        AppAccount family = appAccount(5001L, "13900139000");
        family.setAccountType("FAMILY");
        PatientFamilyBinding binding = invitation(5001L);
        binding.setStatus("ACTIVE");
        when(appAccountMapper.selectActiveByMobile(1L, family.getMobile())).thenReturn(family);
        when(patientFamilyBindingMapper.selectByIdAndTenant(1L, 4001L)).thenReturn(binding);
        assertThat(appPatientService.unbindFamilyBinding(family.getMobile(), 4001L)).isTrue();
        assertThat(binding.getStatus()).isEqualTo("UNBOUND");
        binding.setFamilyAccountId(6001L);
        binding.setStatus("ACTIVE");
        assertThatThrownBy(() -> appPatientService.unbindFamilyBinding(family.getMobile(), 4001L))
                .hasMessage("FAMILY_MANAGEMENT_FORBIDDEN");
    }

    @Test
    void pendingInvitationConsumesCapacity() {
        AppAccount owner = appAccount(1001L, "13800138000");
        owner.setAccountType("PATIENT");
        Patient patient = new Patient();
        patient.setId(3001L);
        when(appAccountMapper.selectActiveByMobile(1L, owner.getMobile())).thenReturn(owner);
        when(patientMapper.selectByAppAccountId(1L, 1001L)).thenReturn(patient);
        when(patientFamilyBindingMapper.selectOpenByPatientId(1L, 3001L))
                .thenReturn(List.of(invitation(5001L), invitation(6001L)));
        CreateFamilyBindingRequest request = new CreateFamilyBindingRequest();
        request.setFamilyMobile("13700137000");
        request.setFamilyDisplayName("张敏");
        request.setRelationshipType("女儿");
        assertThatThrownBy(() -> appPatientService.createFamilyBinding(owner.getMobile(), request))
                .hasMessage("FAMILY_BINDING_LIMIT_REACHED");
        verify(patientFamilyBindingMapper, never()).insert(any());
    }

    @Test
    void unboundAndAmbiguousFamilyAccountsCannotAccessPatientData() {
        AppAccount family = appAccount(5001L, "13900139000");
        family.setAccountType("FAMILY");
        when(appAccountMapper.selectActiveByMobile(1L, family.getMobile())).thenReturn(family);
        assertThatThrownBy(() -> appPatientService.requireAccessContext(family.getMobile()))
                .hasMessage("PATIENT_ACCESS_REVOKED");
        when(patientFamilyBindingMapper.selectActiveByFamilyAccountId(1L, 5001L))
                .thenReturn(List.of(invitation(5001L), invitation(5001L)));
        assertThatThrownBy(() -> appPatientService.requireAccessContext(family.getMobile()))
                .hasMessage("PATIENT_ACCESS_REVOKED");
    }

    private PatientFamilyBinding invitation(Long accountId) {
        PatientFamilyBinding binding = new PatientFamilyBinding();
        binding.setId(4001L);
        binding.setPatientId(3001L);
        binding.setFamilyAccountId(accountId);
        binding.setStatus("PENDING");
        binding.setFamilyDisplayName("张敏");
        binding.setRelationshipType("女儿");
        binding.setExpiresAt(LocalDateTime.now(java.time.ZoneOffset.UTC).plusDays(7));
        return binding;
    }
}
