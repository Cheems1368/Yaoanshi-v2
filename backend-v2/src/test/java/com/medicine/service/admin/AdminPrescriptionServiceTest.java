package com.medicine.service.admin;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medicine.api.dto.ddi.AdminDdiRiskCardDTO;
import com.medicine.api.dto.prescription.DdiScreeningConfirmRequest;
import com.medicine.api.dto.prescription.PrescriptionConfirmRequest;
import com.medicine.api.dto.prescription.PrescriptionDTO;
import com.medicine.api.dto.prescription.PrescriptionRejectRequest;
import com.medicine.common.exception.BusinessException;
import com.medicine.common.model.PageResult;
import com.medicine.domain.ddi.DdiRule;
import com.medicine.domain.ddi.DdiScreeningLog;
import com.medicine.domain.file.FileAsset;
import com.medicine.domain.identity.PharmacistProfile;
import com.medicine.domain.prescription.Prescription;
import com.medicine.domain.prescription.PrescriptionAttachment;
import com.medicine.domain.prescription.PrescriptionItem;
import com.medicine.domain.prescription.PrescriptionOcrRecord;
import com.medicine.repository.ddi.DdiRuleMapper;
import com.medicine.repository.ddi.DdiScreeningLogMapper;
import com.medicine.repository.file.FileAssetMapper;
import com.medicine.repository.prescription.PrescriptionAttachmentMapper;
import com.medicine.repository.prescription.PrescriptionItemMapper;
import com.medicine.repository.prescription.PrescriptionMapper;
import com.medicine.repository.prescription.PrescriptionOcrRecordMapper;
import com.medicine.service.app.AppDdiScreeningService;
import com.medicine.service.auth.JwtClaims;
import com.medicine.service.auth.ProfessionalIdentityService;
import com.medicine.service.storage.S3CompatibleObjectStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminPrescriptionServiceTest {

    @org.mockito.Mock
    private com.medicine.service.app.CareOperationService careOperations;

    @Mock
    private PrescriptionMapper prescriptionMapper;

    @Mock
    private PrescriptionItemMapper prescriptionItemMapper;

    @Mock
    private PrescriptionAttachmentMapper prescriptionAttachmentMapper;

    @Mock
    private PrescriptionOcrRecordMapper prescriptionOcrRecordMapper;

    @Mock
    private FileAssetMapper fileAssetMapper;

    @Mock
    private DdiRuleMapper ddiRuleMapper;

    @Mock
    private DdiScreeningLogMapper ddiScreeningLogMapper;

    @Mock
    private ProfessionalIdentityService professionalIdentityService;

    @Mock
    private AppDdiScreeningService appDdiScreeningService;

    @Mock
    private S3CompatibleObjectStorage objectStorage;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private AdminPrescriptionService adminPrescriptionService;

    @Test
    void shouldReturnPagedPrescriptionList() {
        JwtClaims claims = claims();
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(profile());
        when(prescriptionMapper.searchForAdmin(1L, null, null, 0, 10)).thenReturn(List.of(prescription()));
        when(prescriptionMapper.countForAdmin(1L, null, null)).thenReturn(1L);
        when(prescriptionOcrRecordMapper.selectLatestByPrescriptionId(1L, 401L)).thenReturn(ocrRecord("LOW_CONFIDENCE"));

        PageResult<PrescriptionDTO> page = adminPrescriptionService.getPrescriptions(claims, null, null, 1, 10);

        assertThat(page.getTotal()).isEqualTo(1);
        assertThat(page.getList()).hasSize(1);
        assertThat(page.getList().get(0).getPatientName()).isEqualTo("Test Patient");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            {"items":[{"drugName":"Aspirin","reviewed":true}]} | PRESCRIPTION_REVIEW_COUNT_REQUIRED
            {"originalItemCount":0,"items":[{"drugName":"Aspirin","reviewed":true}]} | PRESCRIPTION_REVIEW_COUNT_REQUIRED
            {"originalItemCount":1.0,"items":[{"drugName":"Aspirin","reviewed":true}]} | PRESCRIPTION_REVIEW_COUNT_REQUIRED
            {"originalItemCount":"1","items":[{"drugName":"Aspirin","reviewed":true}]} | PRESCRIPTION_REVIEW_COUNT_REQUIRED
            {"originalItemCount":2,"items":[{"drugName":"Aspirin","reviewed":true}]} | PRESCRIPTION_REVIEW_COUNT_MISMATCH
            {"originalItemCount":1,"items":[{"drugName":"Aspirin","reviewed":true},{"drugName":"Warfarin","reviewed":true}]} | PRESCRIPTION_REVIEW_COUNT_MISMATCH
            {"originalItemCount":2,"items":[{"drugName":"Aspirin","reviewed":true},null]} | PRESCRIPTION_REVIEW_DRUG_NAME_REQUIRED
            {"originalItemCount":2,"items":[{"drugName":"Aspirin","reviewed":true},{"drugName":" ","reviewed":true}]} | PRESCRIPTION_REVIEW_DRUG_NAME_REQUIRED
            {"originalItemCount":1,"items":[{"drugName":1,"reviewed":true}]} | PRESCRIPTION_REVIEW_DRUG_NAME_REQUIRED
            {"originalItemCount":1,"items":[{"drugName":"Aspirin"}]} | PRESCRIPTION_REVIEW_ITEM_UNREVIEWED
            {"originalItemCount":1,"items":[{"drugName":"Aspirin","reviewed":false}]} | PRESCRIPTION_REVIEW_ITEM_UNREVIEWED
            {"originalItemCount":1,"items":[{"drugName":"Aspirin","reviewed":"true"}]} | PRESCRIPTION_REVIEW_ITEM_UNREVIEWED
            {"originalItemCount":1,"items":[{"drugName":"Aspirin","reviewed":1}]} | PRESCRIPTION_REVIEW_ITEM_UNREVIEWED
            """)
    void shouldRejectIncompleteReviewBeforeWriting(String json, String error) throws Exception {
        PrescriptionConfirmRequest request = new ObjectMapper()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .readValue(json, PrescriptionConfirmRequest.class);

        assertThatThrownBy(() -> adminPrescriptionService.confirmPrescription(claims(), 401L, request))
                .isInstanceOfSatisfying(BusinessException.class, failure -> {
                    assertThat(failure.getCode()).isEqualTo(400);
                    assertThat(failure).hasMessage(error);
                });
        verifyNoInteractions(professionalIdentityService, prescriptionMapper, prescriptionItemMapper,
                ddiRuleMapper, ddiScreeningLogMapper);
    }

    @Test
    void shouldBlockConfirmationWhenHighRiskDdiNeedsConfirmation() {
        JwtClaims claims = claims();
        Prescription prescription = prescription();
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(profile());
        when(prescriptionMapper.selectByIdAndTenantForReview(1L, 401L)).thenReturn(prescription);
        when(ddiRuleMapper.selectActiveRules(1L)).thenReturn(List.of(highRiskRule()));
        when(ddiScreeningLogMapper.selectByPrescriptionId(1L, 401L)).thenReturn(List.of());

        PrescriptionConfirmRequest request = confirmRequest("Aspirin", "Warfarin");

        assertThatThrownBy(() -> adminPrescriptionService.confirmPrescription(claims, 401L, request))
                .isInstanceOf(BusinessException.class)
                .hasMessage("DDI_CONFIRM_REQUIRED");
    }

    @Test
    void shouldConfirmPrescriptionAfterDdiReviewed() {
        JwtClaims claims = claims();
        Prescription prescription = prescription();
        DdiScreeningLog confirmedLog = new DdiScreeningLog();
        confirmedLog.setId(701L);
        confirmedLog.setMatchedRuleId(601L);
        confirmedLog.setConfirmStatus("CONFIRMED_CONTINUE");
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(profile());
        when(prescriptionMapper.selectByIdAndTenantForReview(1L, 401L)).thenReturn(prescription);
        when(ddiRuleMapper.selectActiveRules(1L)).thenReturn(List.of(highRiskRule()));
        when(ddiScreeningLogMapper.selectByPrescriptionId(1L, 401L)).thenReturn(List.of(confirmedLog));
        when(prescriptionOcrRecordMapper.selectLatestByPrescriptionId(1L, 401L)).thenReturn(ocrRecord("LOW_CONFIDENCE"));
        when(prescriptionAttachmentMapper.selectByPrescriptionId(1L, 401L)).thenReturn(List.of(attachment()));
        when(fileAssetMapper.selectByIdAndTenant(1L, 301L)).thenReturn(fileAsset());
        when(prescriptionItemMapper.selectByPrescriptionId(1L, 401L)).thenReturn(List.of(item("Aspirin"), item("Warfarin")));
        when(ddiRuleMapper.selectByIds(1L, List.of(601L))).thenReturn(List.of(highRiskRule()));
        AdminDdiRiskCardDTO riskCard = new AdminDdiRiskCardDTO();
        riskCard.setRuleCode("DDI-HIGH-ASPIRIN-WARFARIN");
        riskCard.setSeverity("HIGH");
        when(appDdiScreeningService.toInteractionRiskCard(any(DdiRule.class))).thenReturn(riskCard);

        PrescriptionDTO result = adminPrescriptionService.confirmPrescription(claims, 401L, confirmRequest("Aspirin", "Warfarin"));

        verify(prescriptionMapper).updateReviewResult(any(Prescription.class));
        assertThat(result.getStatus()).isEqualTo("PHARMACIST_CONFIRMED");
    }

    @Test
    void shouldConfirmDdiScreening() {
        JwtClaims claims = claims();
        DdiScreeningLog log = new DdiScreeningLog();
        log.setId(701L);
        log.setMatchedRuleId(601L);
        log.setSeverity("HIGH");
        log.setConfirmStatus("CONFIRMED_CONTINUE");
        log.setConfirmationNote("ok");
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(profile());
        when(ddiScreeningLogMapper.selectByIdAndTenant(1L, 701L)).thenReturn(log);
        when(ddiRuleMapper.selectById(1L, 601L)).thenReturn(highRiskRule());
        AdminDdiRiskCardDTO riskCard = new AdminDdiRiskCardDTO();
        riskCard.setRuleCode("DDI-HIGH-ASPIRIN-WARFARIN");
        riskCard.setSeverity("HIGH");
        riskCard.setRuleId(601L);
        when(appDdiScreeningService.toInteractionRiskCard(any(DdiRule.class))).thenReturn(riskCard);

        DdiScreeningConfirmRequest request = new DdiScreeningConfirmRequest();
        request.setNote("ok");
        AdminDdiRiskCardDTO dto = adminPrescriptionService.confirmScreening(claims, 701L, request);

        assertThat(dto.getSeverity()).isEqualTo("HIGH");
        assertThat(dto.getRuleId()).isEqualTo(601L);
        assertThat(dto.getScreeningId()).isEqualTo(701L);
    }

    @Test
    void shouldPersistRuleSnapshotWhenCreatingScreeningLog() {
        JwtClaims claims = claims();
        Prescription prescription = prescription();
        DdiRule rule = highRiskRule();
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(profile());
        when(prescriptionMapper.selectByIdAndTenantForReview(1L, 401L)).thenReturn(prescription);
        when(ddiRuleMapper.selectActiveRules(1L)).thenReturn(List.of(rule));
        when(ddiScreeningLogMapper.selectByPrescriptionId(1L, 401L)).thenReturn(List.of());

        assertThatThrownBy(() -> adminPrescriptionService.confirmPrescription(claims, 401L, confirmRequest("Aspirin", "Warfarin")))
                .isInstanceOf(BusinessException.class)
                .hasMessage("DDI_CONFIRM_REQUIRED");

        ArgumentCaptor<DdiScreeningLog> captor = ArgumentCaptor.forClass(DdiScreeningLog.class);
        verify(ddiScreeningLogMapper).insert(captor.capture());
        DdiScreeningLog inserted = captor.getValue();
        assertThat(inserted.getRuleCode()).isEqualTo("DDI-HIGH-ASPIRIN-WARFARIN");
        assertThat(inserted.getDrugAName()).isEqualTo("Aspirin");
        assertThat(inserted.getDrugBName()).isEqualTo("Warfarin");
        assertThat(inserted.getMessage()).isEqualTo("High risk");
        assertThat(inserted.getMechanismDesc()).isEqualTo("Mechanism");
    }

    @Test
    void shouldUseScreeningSnapshotForPrescriptionDetail() {
        JwtClaims claims = claims();
        Prescription prescription = prescription();
        DdiScreeningLog log = new DdiScreeningLog();
        log.setId(701L);
        log.setMatchedRuleId(601L);
        log.setRuleCode("DDI-HIGH-ASPIRIN-WARFARIN");
        log.setDrugAName("Aspirin");
        log.setDrugBName("Warfarin");
        log.setSeverity("HIGH");
        log.setMessage("Snapshot message");
        log.setRecommendedAction("Snapshot action");
        log.setMechanismDesc("Snapshot mechanism");
        log.setAlternativeRecommendation("Snapshot alternative");
        log.setReferenceSource("Snapshot reference");
        log.setPatientSummary("Snapshot summary");
        log.setConfirmStatus("PENDING_CONFIRM");
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(profile());
        when(prescriptionMapper.selectByIdAndTenant(1L, 401L)).thenReturn(prescription);
        when(prescriptionOcrRecordMapper.selectLatestByPrescriptionId(1L, 401L)).thenReturn(ocrRecord("LOW_CONFIDENCE"));
        when(prescriptionAttachmentMapper.selectByPrescriptionId(1L, 401L)).thenReturn(List.of());
        when(prescriptionItemMapper.selectByPrescriptionId(1L, 401L)).thenReturn(List.of());
        when(ddiScreeningLogMapper.selectByPrescriptionId(1L, 401L)).thenReturn(List.of(log));

        PrescriptionDTO dto = adminPrescriptionService.getPrescriptionDetail(claims, 401L);

        assertThat(dto.getPendingDdiScreenings()).hasSize(1);
        assertThat(dto.getPendingDdiScreenings().get(0).getRuleCode()).isEqualTo("DDI-HIGH-ASPIRIN-WARFARIN");
        assertThat(dto.getPendingDdiScreenings().get(0).getMechanismDesc()).isEqualTo("Snapshot mechanism");
        verify(ddiRuleMapper, never()).selectActiveRules(1L);
        verify(ddiRuleMapper, never()).selectByIds(eq(1L), any());
    }

    @Test
    void shouldFallbackToRuleLookupForLegacyScreeningLogs() {
        JwtClaims claims = claims();
        Prescription prescription = prescription();
        DdiScreeningLog legacyLog = new DdiScreeningLog();
        legacyLog.setId(701L);
        legacyLog.setMatchedRuleId(601L);
        legacyLog.setSeverity("HIGH");
        legacyLog.setConfirmStatus("PENDING_CONFIRM");
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(profile());
        when(prescriptionMapper.selectByIdAndTenant(1L, 401L)).thenReturn(prescription);
        when(prescriptionOcrRecordMapper.selectLatestByPrescriptionId(1L, 401L)).thenReturn(ocrRecord("LOW_CONFIDENCE"));
        when(prescriptionAttachmentMapper.selectByPrescriptionId(1L, 401L)).thenReturn(List.of());
        when(prescriptionItemMapper.selectByPrescriptionId(1L, 401L)).thenReturn(List.of());
        when(ddiScreeningLogMapper.selectByPrescriptionId(1L, 401L)).thenReturn(List.of(legacyLog));
        when(ddiRuleMapper.selectByIds(1L, List.of(601L))).thenReturn(List.of(highRiskRule()));
        AdminDdiRiskCardDTO riskCard = new AdminDdiRiskCardDTO();
        riskCard.setRuleCode("DDI-HIGH-ASPIRIN-WARFARIN");
        riskCard.setSeverity("HIGH");
        riskCard.setMechanismDesc("Mechanism");
        when(appDdiScreeningService.toInteractionRiskCard(any(DdiRule.class))).thenReturn(riskCard);

        PrescriptionDTO dto = adminPrescriptionService.getPrescriptionDetail(claims, 401L);

        assertThat(dto.getPendingDdiScreenings()).hasSize(1);
        assertThat(dto.getPendingDdiScreenings().get(0).getRuleCode()).isEqualTo("DDI-HIGH-ASPIRIN-WARFARIN");
        verify(ddiRuleMapper).selectByIds(1L, List.of(601L));
        verify(ddiRuleMapper, never()).selectActiveRules(1L);
    }

    @Test
    void shouldRefreshExpiredOriginalImageUrlForPrescriptionDetail() {
        JwtClaims claims = claims();
        FileAsset asset = fileAsset();
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(profile());
        when(prescriptionMapper.selectByIdAndTenant(1L, 401L)).thenReturn(prescription());
        when(prescriptionAttachmentMapper.selectByPrescriptionId(1L, 401L)).thenReturn(List.of(attachment()));
        when(fileAssetMapper.selectByIdAndTenant(1L, 301L)).thenReturn(asset);
        when(objectStorage.createPresignedDownloadUrl(asset.getObjectKey())).thenReturn("fresh-signed-url");

        PrescriptionDTO result = adminPrescriptionService.getPrescriptionDetail(claims, 401L);

        assertThat(result.getAttachments()).singleElement().satisfies(file -> {
            assertThat(file.getObjectKey()).isEqualTo(asset.getObjectKey());
            assertThat(file.getDownloadUrl()).isEqualTo("fresh-signed-url");
        });
    }

    @Test
    void shouldKeepPrescriptionDetailAvailableAndRetryUnavailableOriginalImageUrl() {
        JwtClaims claims = claims();
        FileAsset asset = fileAsset();
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(profile());
        when(prescriptionMapper.selectByIdAndTenant(1L, 401L)).thenReturn(prescription());
        when(prescriptionAttachmentMapper.selectByPrescriptionId(1L, 401L)).thenReturn(List.of(attachment()));
        when(fileAssetMapper.selectByIdAndTenant(1L, 301L)).thenReturn(asset);
        when(objectStorage.createPresignedDownloadUrl(asset.getObjectKey()))
                .thenThrow(new IllegalStateException("Storage signing unavailable"))
                .thenReturn("restored-signed-url");

        PrescriptionDTO unavailable = adminPrescriptionService.getPrescriptionDetail(claims, 401L);
        PrescriptionDTO retried = adminPrescriptionService.getPrescriptionDetail(claims, 401L);

        assertThat(unavailable.getAttachments()).singleElement().satisfies(file -> {
            assertThat(file.getOriginalFilename()).isEqualTo(asset.getOriginalFilename());
            assertThat(file.getDownloadUrl()).isNull();
        });
        assertThat(retried.getAttachments()).extracting(PrescriptionDTO.AttachmentDTO::getDownloadUrl)
                .containsExactly("restored-signed-url");
    }

    @Test
    void shouldRejectPrescriptionWhenOriginalImageSigningFails() {
        JwtClaims claims = claims();
        FileAsset asset = fileAsset();
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(profile());
        when(prescriptionMapper.selectByIdAndTenantForReview(1L, 401L)).thenReturn(prescription());
        when(prescriptionOcrRecordMapper.selectLatestByPrescriptionId(1L, 401L)).thenReturn(ocrRecord("LOW_CONFIDENCE"));
        when(prescriptionAttachmentMapper.selectByPrescriptionId(1L, 401L)).thenReturn(List.of(attachment()));
        when(fileAssetMapper.selectByIdAndTenant(1L, 301L)).thenReturn(asset);
        when(objectStorage.createPresignedDownloadUrl(asset.getObjectKey()))
                .thenThrow(new IllegalStateException("Storage signing unavailable"));
        when(prescriptionItemMapper.selectByPrescriptionId(1L, 401L)).thenReturn(List.of());
        when(ddiScreeningLogMapper.selectByPrescriptionId(1L, 401L)).thenReturn(List.of());

        PrescriptionRejectRequest request = new PrescriptionRejectRequest();
        request.setReason("图片不清晰");
        PrescriptionDTO dto = adminPrescriptionService.rejectPrescription(claims, 401L, request);

        assertThat(dto.getStatus()).isEqualTo("REJECTED");
        assertThat(dto.getRejectReason()).isEqualTo("图片不清晰");
        assertThat(dto.getAttachments()).singleElement().satisfies(file -> assertThat(file.getDownloadUrl()).isNull());
        verify(prescriptionMapper).updateReviewResult(any(Prescription.class));
    }

    @Test
    void shouldNotSignOriginalImageMissingFromPrescriptionTenant() {
        JwtClaims claims = claims();
        when(professionalIdentityService.getOrCreatePharmacistProfile(claims)).thenReturn(profile());
        when(prescriptionMapper.selectByIdAndTenant(1L, 401L)).thenReturn(prescription());
        when(prescriptionAttachmentMapper.selectByPrescriptionId(1L, 401L)).thenReturn(List.of(attachment()));

        PrescriptionDTO result = adminPrescriptionService.getPrescriptionDetail(claims, 401L);

        verify(fileAssetMapper).selectByIdAndTenant(1L, 301L);
        verifyNoInteractions(objectStorage);
        assertThat(result.getAttachments()).singleElement().satisfies(file -> assertThat(file.getDownloadUrl()).isNull());
    }

    private JwtClaims claims() {
        JwtClaims claims = new JwtClaims();
        claims.setTenantId(1L);
        claims.setUserId(100L);
        claims.setAccountType("PROFESSIONAL");
        claims.setRoles(List.of("pharmacists"));
        return claims;
    }

    private PharmacistProfile profile() {
        PharmacistProfile profile = new PharmacistProfile();
        profile.setId(9001L);
        profile.setTenantId(1L);
        return profile;
    }

    private Prescription prescription() {
        Prescription prescription = new Prescription();
        prescription.setId(401L);
        prescription.setTenantId(1L);
        prescription.setPatientId(201L);
        prescription.setPatientName("Test Patient");
        prescription.setHospitalPatientId("HZY-1001");
        prescription.setStatus("UPLOADED");
        prescription.setSourceType("PHOTO_UPLOAD");
        prescription.setSubmittedByType("PATIENT");
        prescription.setSubmittedById(101L);
        prescription.setCreateTime(LocalDateTime.now());
        return prescription;
    }

    private PrescriptionAttachment attachment() {
        PrescriptionAttachment attachment = new PrescriptionAttachment();
        attachment.setId(501L);
        attachment.setFileAssetId(301L);
        attachment.setAttachmentType("ORIGINAL_IMAGE");
        return attachment;
    }

    private FileAsset fileAsset() {
        FileAsset asset = new FileAsset();
        asset.setId(301L);
        asset.setOriginalFilename("mock.jpg");
        asset.setMimeType("image/jpeg");
        asset.setSizeBytes(1024L);
        asset.setObjectKey("prescriptions/mock.jpg");
        asset.setPublicUrl("expired-signed-url");
        return asset;
    }

    private PrescriptionItem item(String drugName) {
        PrescriptionItem item = new PrescriptionItem();
        item.setId((long) drugName.hashCode());
        item.setDrugName(drugName);
        item.setSource("EDITED");
        return item;
    }

    private PrescriptionOcrRecord ocrRecord(String status) {
        PrescriptionOcrRecord record = new PrescriptionOcrRecord();
        record.setId(801L);
        record.setStatus(status);
        record.setConfidence(BigDecimal.ZERO);
        return record;
    }

    private DdiRule highRiskRule() {
        DdiRule rule = new DdiRule();
        rule.setId(601L);
        rule.setRuleCode("DDI-HIGH-ASPIRIN-WARFARIN");
        rule.setDrugAName("Aspirin");
        rule.setDrugBName("Warfarin");
        rule.setSeverity("HIGH");
        rule.setMessage("High risk");
        rule.setRecommendedAction("Confirm first");
        rule.setMechanismDesc("Mechanism");
        rule.setAlternativeRecommendation("Alternative");
        rule.setReferenceSource("Reference");
        rule.setPatientSummary("Summary");
        rule.setStatus("ACTIVE");
        return rule;
    }

    private PrescriptionConfirmRequest confirmRequest(String drugA, String drugB) {
        PrescriptionConfirmRequest request = new PrescriptionConfirmRequest();
        request.setOriginalItemCount(2);
        PrescriptionConfirmRequest.ItemInput itemA = new PrescriptionConfirmRequest.ItemInput();
        itemA.setDrugName(drugA);
        itemA.setReviewed(true);
        itemA.setDurationDays(7);
        PrescriptionConfirmRequest.ItemInput itemB = new PrescriptionConfirmRequest.ItemInput();
        itemB.setDrugName(drugB);
        itemB.setReviewed(true);
        itemB.setDurationDays(7);
        request.setItems(List.of(itemA, itemB));
        return request;
    }
}
