package com.medicine.service.auth;

import com.medicine.api.dto.auth.BindPatientRequest;
import com.medicine.api.dto.identity.AcceptFamilyInvitationRequest;
import org.springframework.transaction.annotation.Transactional;
import com.medicine.api.dto.identity.AppFamilyBindingDTO;
import com.medicine.api.dto.identity.AppPatientSummaryDTO;
import com.medicine.api.dto.identity.CreateFamilyBindingRequest;
import com.medicine.common.exception.BusinessException;
import com.medicine.common.exception.ErrorCode;
import com.medicine.domain.identity.AppAccount;
import com.medicine.domain.identity.Patient;
import com.medicine.domain.identity.PatientFamilyBinding;
import com.medicine.repository.identity.AppAccountMapper;
import com.medicine.repository.identity.PatientFamilyBindingMapper;
import com.medicine.repository.identity.PatientMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

@Service
public class AppPatientService {

    private static final long DEFAULT_TENANT_ID = 1L;

    private final org.springframework.context.ApplicationEventPublisher events;
    private final PatientMapper patientMapper;
    private final AppAccountMapper appAccountMapper;
    private final PatientFamilyBindingMapper patientFamilyBindingMapper;

    public AppPatientService(
            org.springframework.context.ApplicationEventPublisher events,
            PatientMapper patientMapper,
            AppAccountMapper appAccountMapper,
            PatientFamilyBindingMapper patientFamilyBindingMapper
    ) {
        this.events = events;
        this.patientMapper = patientMapper;
        this.appAccountMapper = appAccountMapper;
        this.patientFamilyBindingMapper = patientFamilyBindingMapper;
    }

    @Transactional
    public AppPatientSummaryDTO bindPatient(String subject, BindPatientRequest request) {
        String mobile = normalize(request.getMobile());
        String hospitalPatientId = normalize(request.getHospitalPatientId());
        String name = normalize(request.getName());

        if (!StringUtils.hasText(subject) || !StringUtils.hasText(mobile) || !StringUtils.hasText(hospitalPatientId) || !StringUtils.hasText(name)) {
            throw new BusinessException(400, "BAD_REQUEST");
        }

        if (!subject.equals(mobile)) {
            throw new BusinessException(400, "BAD_REQUEST");
        }

        patientFamilyBindingMapper.lockChanges(DEFAULT_TENANT_ID);
        // Acquire the guard before the first consistent read (MySQL repeatable-read).
        AppAccount appAccount = requireAppAccount(subject);
        if ("FAMILY".equalsIgnoreCase(appAccount.getAccountType())) {
            throw new BusinessException(403, "FAMILY_CANNOT_BIND_SELF");
        }
        Patient currentPatient = patientMapper.selectByAppAccountId(DEFAULT_TENANT_ID, appAccount.getId());
        if (currentPatient != null && !hospitalPatientId.equals(currentPatient.getHospitalPatientId())) {
            throw new BusinessException(ErrorCode.PATIENT_BIND_CONFLICT.getCode(), ErrorCode.PATIENT_BIND_CONFLICT.getMessage());
        }

        Patient duplicateHospitalPatient = patientMapper.selectByHospitalPatientId(DEFAULT_TENANT_ID, hospitalPatientId);
        if (duplicateHospitalPatient != null
                && duplicateHospitalPatient.getAppAccountId() != null
                && !appAccount.getId().equals(duplicateHospitalPatient.getAppAccountId())
                && !mobile.equals(duplicateHospitalPatient.getMobile())) {
            throw new BusinessException(
                    ErrorCode.PATIENT_BIND_REQUIRES_PHARMACIST_CONFIRM.getCode(),
                    ErrorCode.PATIENT_BIND_REQUIRES_PHARMACIST_CONFIRM.getMessage()
            );
        }

        Patient patient = patientMapper.selectByMobileAndHospitalPatientId(DEFAULT_TENANT_ID, mobile, hospitalPatientId);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (patient == null) {
            patient = new Patient();
            patient.setAppAccountId(appAccount.getId());
            patient.setHospitalPatientId(hospitalPatientId);
            patient.setMobile(mobile);
            patient.setName(name);
            patient.setBindingStatus("PENDING");
            applyAuditFields(patient, "app-patient");
            patientMapper.insert(patient);
        } else {
            patient = patientMapper.lockByIdAndTenant(DEFAULT_TENANT_ID, patient.getId());
            patient.setAppAccountId(appAccount.getId());
            patient.setMobile(mobile);
            patient.setName(name);
            patient.setUpdater("app-patient");
            patient.setUpdateTime(now);
            patientMapper.updateBinding(patient);
        }

        return toPatientSummary(patient);
    }

    public AppPatientSummaryDTO getCurrentPatient(String subject) {
        AppAccount appAccount = appAccountMapper.selectActiveByMobile(DEFAULT_TENANT_ID, subject);
        if (appAccount == null) {
            return null;
        }

        Patient patient = resolvePatientForAccount(appAccount);
        if (patient == null) {
            return null;
        }

        return toPatientSummary(patient);
    }

    public List<AppFamilyBindingDTO> getFamilyBindings(String subject) {
        AppAccount account = requireAppAccount(subject);
        if ("FAMILY".equalsIgnoreCase(account.getAccountType())) {
            return patientFamilyBindingMapper.selectActiveByFamilyAccountId(DEFAULT_TENANT_ID, account.getId())
                    .stream().map(this::toFamilyBindingSummary).toList();
        }
        Patient patient = patientMapper.selectByAppAccountId(DEFAULT_TENANT_ID, account.getId());
        if (patient == null) return List.of();
        return patientFamilyBindingMapper.selectOpenByPatientId(DEFAULT_TENANT_ID, patient.getId())
                .stream().map(this::toFamilyBindingSummary).toList();
    }

    public List<AppFamilyBindingDTO> getInvitations(String subject) {
        AppAccount account = requireAppAccount(subject);
        return patientFamilyBindingMapper.selectInvitations(DEFAULT_TENANT_ID, account.getId())
                .stream().map(this::toFamilyBindingSummary).toList();
    }

    @Transactional
    public AppFamilyBindingDTO createFamilyBinding(String subject, CreateFamilyBindingRequest request) {
        patientFamilyBindingMapper.lockChanges(DEFAULT_TENANT_ID);
        patientFamilyBindingMapper.expireInvitations(DEFAULT_TENANT_ID);
        AppAccount owner = requireAppAccount(subject);
        if (!"PATIENT".equalsIgnoreCase(owner.getAccountType())) throw new BusinessException(403, "FAMILY_MANAGEMENT_FORBIDDEN");
        Patient patient = requireOwnedPatient(owner);
        String mobile = normalize(request.getFamilyMobile());
        String name = requiredText(request.getFamilyDisplayName(), 64);
        String relationship = requiredText(request.getRelationshipType(), 20);
        if (!isValidMobile(mobile) || mobile.equals(subject)) throw new BusinessException(400, "FAMILY_MOBILE_INVALID");
        AppAccount family = appAccountMapper.selectActiveByMobile(DEFAULT_TENANT_ID, mobile);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (family != null) {
            if (patientMapper.selectByAppAccountId(DEFAULT_TENANT_ID, family.getId()) != null) {
                throw new BusinessException(409, "FAMILY_HAS_PATIENT_PROFILE");
            }
            if (!patientFamilyBindingMapper.selectActiveByFamilyAccountId(DEFAULT_TENANT_ID, family.getId()).isEmpty()) {
                throw new BusinessException(409, "FAMILY_ALREADY_CARING");
            }
        }
        List<PatientFamilyBinding> open = patientFamilyBindingMapper.selectOpenByPatientId(DEFAULT_TENANT_ID, patient.getId());
        if (family != null) {
            Long familyId = family.getId();
            if (open.stream().anyMatch(b -> familyId.equals(b.getFamilyAccountId()))) {
                throw new BusinessException(409, "FAMILY_INVITATION_EXISTS");
            }
        }
        if (open.size() >= 2) throw new BusinessException(409, "FAMILY_BINDING_LIMIT_REACHED");
        if (family == null) {
            family = new AppAccount();
            family.setMobile(mobile);
            family.setAccountType("PATIENT");
            family.setStatus("ACTIVE");
            family.setDisplayName(name);
            applyAuditFields(family, "family-invitation");
            appAccountMapper.insert(family);
        }
        PatientFamilyBinding invitation = new PatientFamilyBinding();
        invitation.setPatientId(patient.getId());
        invitation.setFamilyAccountId(family.getId());
        invitation.setFamilyDisplayName(name);
        invitation.setRelationshipType(relationship);
        invitation.setStatus("PENDING");
        invitation.setInvitedAt(now);
        invitation.setExpiresAt(now.plusDays(7));
        applyAuditFields(invitation, "account:" + owner.getId());
        patientFamilyBindingMapper.insert(invitation);
        events.publishEvent(new com.medicine.service.notification.CareContextChanged(invitation.getFamilyAccountId(), invitation.getId(), "FAMILY_INVITATION"));
        return toFamilyBindingSummary(invitation);
    }

    @Transactional
    public AppFamilyBindingDTO acceptInvitation(String subject, Long id, AcceptFamilyInvitationRequest request) {
        patientFamilyBindingMapper.lockChanges(DEFAULT_TENANT_ID);
        AppAccount account = requireAppAccount(subject);
        PatientFamilyBinding invitation = requireInvitation(account, id);
        if (patientMapper.selectByAppAccountId(DEFAULT_TENANT_ID, account.getId()) != null) {
            throw new BusinessException(409, "FAMILY_HAS_PATIENT_PROFILE");
        }
        if (!patientFamilyBindingMapper.selectActiveByFamilyAccountId(DEFAULT_TENANT_ID, account.getId()).isEmpty()) {
            throw new BusinessException(409, "FAMILY_ALREADY_CARING");
        }
        Patient patient = patientMapper.selectByIdAndTenant(DEFAULT_TENANT_ID, invitation.getPatientId());
        if (patient == null || !"BOUND".equals(patient.getBindingStatus())) throw new BusinessException(409, "PATIENT_NOT_BOUND");
        List<PatientFamilyBinding> open = patientFamilyBindingMapper.selectOpenByPatientId(DEFAULT_TENANT_ID, patient.getId());
        if (open.size() > 2) throw new BusinessException(409, "FAMILY_BINDING_LIMIT_REACHED");
        invitation.setFamilyDisplayName(requiredText(request.getFamilyDisplayName(), 64));
        invitation.setRelationshipType(requiredText(request.getRelationshipType(), 20));
        invitation.setStatus("ACTIVE");
        invitation.setAuthorizedAt(LocalDateTime.now(ZoneOffset.UTC));
        invitation.setUpdater("account:" + account.getId());
        invitation.setUpdateTime(invitation.getAuthorizedAt());
        patientFamilyBindingMapper.updateStatus(invitation);
        patientFamilyBindingMapper.supersedeInvitations(DEFAULT_TENANT_ID, account.getId());
        account.setAccountType("FAMILY");
        account.setDisplayName(invitation.getFamilyDisplayName());
        account.setUpdater("account:" + account.getId());
        account.setUpdateTime(invitation.getAuthorizedAt());
        appAccountMapper.updateLoginInfo(account);
        events.publishEvent(new com.medicine.service.notification.CareContextChanged(account.getId(), id, "CARE_CONTEXT_CHANGED"));
        if (patient.getAppAccountId() != null) events.publishEvent(new com.medicine.service.notification.CareContextChanged(patient.getAppAccountId(), id, "CARE_CONTEXT_CHANGED"));
        return toFamilyBindingSummary(invitation);
    }

    @Transactional
    public boolean rejectInvitation(String subject, Long id) {
        patientFamilyBindingMapper.lockChanges(DEFAULT_TENANT_ID);
        AppAccount account = requireAppAccount(subject);
        PatientFamilyBinding invitation = requireInvitation(account, id);
        closeBinding(invitation, "REJECTED", "family_reject", account.getId());
        return true;
    }

    private PatientFamilyBinding requireInvitation(AppAccount account, Long id) {
        PatientFamilyBinding invitation = patientFamilyBindingMapper.selectByIdAndTenant(DEFAULT_TENANT_ID, id);
        if (invitation == null || !account.getId().equals(invitation.getFamilyAccountId())) {
            throw new BusinessException(404, "FAMILY_INVITATION_NOT_FOUND");
        }
        if (!"PENDING".equals(invitation.getStatus()) || invitation.getExpiresAt() == null
                || !invitation.getExpiresAt().isAfter(LocalDateTime.now(ZoneOffset.UTC))) {
            throw new BusinessException(409, "FAMILY_INVITATION_EXPIRED_OR_CLOSED");
        }
        return invitation;
    }

    @Transactional
    public boolean unbindFamilyBinding(String subject, Long bindingId) {
        patientFamilyBindingMapper.lockChanges(DEFAULT_TENANT_ID);
        AppAccount account = requireAppAccount(subject);
        PatientFamilyBinding binding = patientFamilyBindingMapper.selectByIdAndTenant(DEFAULT_TENANT_ID, bindingId);
        if (binding == null || !("ACTIVE".equals(binding.getStatus()) || "PENDING".equals(binding.getStatus()))) {
            throw new BusinessException(404, "FAMILY_BINDING_NOT_FOUND");
        }
        boolean self = "ACTIVE".equals(binding.getStatus()) && account.getId().equals(binding.getFamilyAccountId());
        if (!self) {
            if (!"PATIENT".equalsIgnoreCase(account.getAccountType())) throw new BusinessException(403, "FAMILY_MANAGEMENT_FORBIDDEN");
            Patient patient = requireOwnedPatient(account);
            if (!patient.getId().equals(binding.getPatientId())) throw new BusinessException(404, "FAMILY_BINDING_NOT_FOUND");
        }
        closeBinding(binding, "ACTIVE".equals(binding.getStatus()) ? "UNBOUND" : "CANCELLED",
                self ? "family_unbind" : "patient_unbind", account.getId());
        return true;
    }

    private void closeBinding(PatientFamilyBinding binding, String status, String reason, Long accountId) {
        binding.setStatus(status);
        binding.setUnboundAt(LocalDateTime.now(ZoneOffset.UTC));
        binding.setUnboundReason(reason);
        binding.setUpdater("account:" + accountId);
        binding.setUpdateTime(binding.getUnboundAt());
        patientFamilyBindingMapper.updateStatus(binding);
        events.publishEvent(new com.medicine.service.notification.CareContextChanged(binding.getFamilyAccountId(), binding.getId(), "CARE_CONTEXT_CHANGED"));
        Patient patient = patientMapper.selectByIdAndTenant(DEFAULT_TENANT_ID, binding.getPatientId());
        if (patient != null && patient.getAppAccountId() != null) {
            events.publishEvent(new com.medicine.service.notification.CareContextChanged(patient.getAppAccountId(), binding.getId(), "CARE_CONTEXT_CHANGED"));
        }
    }

    private String requiredText(String value, int maximum) {
        String text = normalize(value);
        if (text.isEmpty() || text.length() > maximum) throw new BusinessException(400, "FAMILY_NAME_OR_RELATIONSHIP_INVALID");
        return text;
    }

    public AccessContext requireAccessContext(String subject) {
        AppAccount appAccount = requireAppAccount(subject);
        Patient patient = resolvePatientForAccount(appAccount);
        if (patient == null) {
            throw new BusinessException(403, "PATIENT_ACCESS_REVOKED");
        }
        if ("PENDING".equals(patient.getBindingStatus())) {
            throw new BusinessException(ErrorCode.PATIENT_BIND_REQUIRES_PHARMACIST_CONFIRM.getCode(),
                    ErrorCode.PATIENT_BIND_REQUIRES_PHARMACIST_CONFIRM.getMessage());
        }
        String operatorType = "FAMILY".equalsIgnoreCase(appAccount.getAccountType()) ? "FAMILY" : "PATIENT";
        PatientFamilyBinding binding = null;
        if ("FAMILY".equals(operatorType)) {
            List<PatientFamilyBinding> bindings = org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
                    ? patientFamilyBindingMapper.selectActiveForCare(DEFAULT_TENANT_ID, appAccount.getId())
                    : patientFamilyBindingMapper.selectActiveByFamilyAccountId(DEFAULT_TENANT_ID, appAccount.getId());
            if (bindings.size() != 1 || !patient.getId().equals(bindings.get(0).getPatientId())) {
                throw new BusinessException(403, "PATIENT_ACCESS_REVOKED");
            }
            binding = bindings.get(0);
        }
        return new AccessContext(appAccount, patient, operatorType, binding);
    }

    public AppAccount requireAppAccount(String subject) {
        AppAccount appAccount = appAccountMapper.selectActiveByMobile(DEFAULT_TENANT_ID, subject);
        if (appAccount == null || !"ACTIVE".equals(appAccount.getStatus())) {
            throw new BusinessException(401, "UNAUTHORIZED");
        }
        return appAccount;
    }

    private AppPatientSummaryDTO toPatientSummary(Patient patient) {
        AppPatientSummaryDTO dto = new AppPatientSummaryDTO();
        dto.setId(patient.getId());
        dto.setName(patient.getName());
        dto.setMobile(patient.getMobile());
        dto.setHospitalPatientId(patient.getHospitalPatientId());
        dto.setBindingStatus(patient.getBindingStatus());
        dto.setBound("BOUND".equals(patient.getBindingStatus()));
        dto.setBoundAt(patient.getBoundAt() == null ? null : patient.getBoundAt().toInstant(ZoneOffset.UTC).toString());
        return dto;
    }

    private AppFamilyBindingDTO toFamilyBindingSummary(PatientFamilyBinding binding) {
        AppFamilyBindingDTO dto = new AppFamilyBindingDTO();
        dto.setId(binding.getId());
        dto.setFamilyAccountId(binding.getFamilyAccountId());
        dto.setPatientId(binding.getPatientId());
        Patient patient = patientMapper.selectByIdAndTenant(DEFAULT_TENANT_ID, binding.getPatientId());
        dto.setPatientName(patient == null ? null : patient.getName());
        dto.setFamilyDisplayName(binding.getFamilyDisplayName());
        AppAccount family = appAccountMapper.selectByIdAndTenant(DEFAULT_TENANT_ID, binding.getFamilyAccountId());
        String mobile = family == null ? null : family.getMobile();
        dto.setFamilyMobileMasked(mobile == null ? null : mobile.replaceAll("(\\d{3})\\d{4}(\\d{4})", "$1****$2"));
        dto.setInvitedAt(binding.getInvitedAt() == null ? null : binding.getInvitedAt().toInstant(ZoneOffset.UTC).toString());
        dto.setExpiresAt(binding.getExpiresAt() == null ? null : binding.getExpiresAt().toInstant(ZoneOffset.UTC).toString());
        dto.setRelationshipType(binding.getRelationshipType());
        dto.setStatus(binding.getStatus());
        dto.setAuthorizedAt(binding.getAuthorizedAt() == null ? null : binding.getAuthorizedAt().toInstant(ZoneOffset.UTC).toString());
        return dto;
    }

    private Patient resolvePatientForAccount(AppAccount appAccount) {
        if ("FAMILY".equalsIgnoreCase(appAccount.getAccountType())) {
            List<PatientFamilyBinding> bindings = patientFamilyBindingMapper.selectActiveByFamilyAccountId(DEFAULT_TENANT_ID, appAccount.getId());
            if (bindings.size() != 1) {
                return null;
            }
            return patientMapper.selectByIdAndTenant(DEFAULT_TENANT_ID, bindings.get(0).getPatientId());
        }
        return patientMapper.selectByAppAccountId(DEFAULT_TENANT_ID, appAccount.getId());
    }

    private Patient requireOwnedPatient(AppAccount appAccount) {
        Patient patient = patientMapper.selectByAppAccountId(DEFAULT_TENANT_ID, appAccount.getId());
        if (patient == null) {
            throw new BusinessException(ErrorCode.PATIENT_NOT_FOUND.getCode(), ErrorCode.PATIENT_NOT_FOUND.getMessage());
        }
        if ("PENDING".equals(patient.getBindingStatus())) {
            throw new BusinessException(ErrorCode.PATIENT_BIND_REQUIRES_PHARMACIST_CONFIRM.getCode(),
                    ErrorCode.PATIENT_BIND_REQUIRES_PHARMACIST_CONFIRM.getMessage());
        }
        return patient;
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim();
    }

    private boolean isValidMobile(String mobile) {
        return StringUtils.hasText(mobile) && mobile.matches("^1\\d{10}$");
    }

    private void applyAuditFields(Patient patient, String operator) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        patient.setCreator(operator);
        patient.setCreateTime(now);
        patient.setUpdater(operator);
        patient.setUpdateTime(now);
        patient.setDeleted(false);
        patient.setTenantId(DEFAULT_TENANT_ID);
    }

    private void applyAuditFields(PatientFamilyBinding binding, String operator) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        binding.setCreator(operator);
        binding.setCreateTime(now);
        binding.setUpdater(operator);
        binding.setUpdateTime(now);
        binding.setDeleted(false);
        binding.setTenantId(DEFAULT_TENANT_ID);
    }

    private void applyAuditFields(AppAccount appAccount, String operator) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        appAccount.setCreator(operator);
        appAccount.setCreateTime(now);
        appAccount.setUpdater(operator);
        appAccount.setUpdateTime(now);
        appAccount.setDeleted(false);
        appAccount.setTenantId(DEFAULT_TENANT_ID);
    }

    public record AccessContext(AppAccount appAccount, Patient patient, String operatorType, PatientFamilyBinding binding) {
        public AccessContext(AppAccount account, Patient patient, String operatorType) {
            this(account, patient, operatorType, null);
        }
    }
}
