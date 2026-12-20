package com.medicine.service.storage;

import com.medicine.api.dto.helporder.HelpOrderAttachmentDTO;
import com.medicine.config.ObjectStorageProperties;
import com.medicine.domain.file.FileAsset;
import com.medicine.domain.helporder.HelpOrderEvent;
import com.medicine.domain.identity.AppAccount;
import com.medicine.domain.identity.Patient;
import com.medicine.domain.identity.PatientFamilyBinding;
import com.medicine.domain.prescription.Prescription;
import com.medicine.repository.file.FileAssetMapper;
import com.medicine.repository.helporder.HelpOrderEventAttachmentMapper;
import com.medicine.repository.helporder.HelpOrderEventMapper;
import com.medicine.repository.prescription.PrescriptionAttachmentMapper;
import com.medicine.repository.prescription.PrescriptionMapper;
import com.medicine.service.admin.AdminHelpOrderService;
import com.medicine.service.admin.AdminPrescriptionService;
import com.medicine.service.app.AppHelpOrderService;
import com.medicine.service.auth.AppPatientService;
import com.medicine.service.auth.AppPatientService.AccessContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AttachmentDownloadServiceTest {

    @Mock private AppPatientService appPatients;
    @Mock private AppHelpOrderService appHelpOrders;
    @Mock private AdminHelpOrderService adminHelpOrders;
    @Mock private AdminPrescriptionService adminPrescriptions;
    @Mock private PrescriptionMapper prescriptions;
    @Mock private PrescriptionAttachmentMapper prescriptionAttachments;
    @Mock private HelpOrderEventMapper helpOrderEvents;
    @Mock private HelpOrderEventAttachmentMapper helpOrderAttachments;
    @Mock private FileAssetMapper fileAssets;
    @Mock private S3CompatibleObjectStorage storage;
    @Spy private ObjectStorageProperties properties = new ObjectStorageProperties();
    @InjectMocks private AttachmentDownloadService downloads;

    @Test
    void shouldRejectOldLinkBeforeFetchingTheParentAfterRebinding() {
        when(appPatients.requireAccessContext("family")).thenReturn(familyContext(12L));

        assertThatThrownBy(() -> downloads.appPrescription("family", 11L, 21L, 31L))
                .hasMessage("PATIENT_ACCESS_REVOKED");

        verifyNoInteractions(prescriptions, prescriptionAttachments, fileAssets, storage);
    }

    @Test
    void shouldRejectPrescriptionFromAnotherPatientBeforeResolvingItsAttachment() {
        when(appPatients.requireAccessContext("family")).thenReturn(familyContext(11L));
        Prescription prescription = new Prescription();
        prescription.setPatientId(22L);
        when(prescriptions.selectByIdAndTenant(7L, 21L)).thenReturn(prescription);

        assertThatThrownBy(() -> downloads.appPrescription("family", 11L, 21L, 31L))
                .hasMessage("ATTACHMENT_NOT_FOUND");

        verifyNoInteractions(prescriptionAttachments, fileAssets, storage);
    }

    @Test
    void shouldReadHistoricalEventImageThroughTheParentAfterAuthorizingViewer() {
        AccessContext context = familyContext(11L);
        when(appPatients.requireAccessContext("family")).thenReturn(context);
        when(helpOrderEvents.selectForAttachment(7L, 21L, 31L)).thenReturn(legacyEvent());
        when(helpOrderAttachments.selectDtosByEventId(7L, 31L)).thenReturn(List.of());
        FileAsset asset = new FileAsset();
        asset.setBucket(properties.getBucket());
        asset.setObjectKey("legacy-image.png");
        asset.setPublicUrl("https://legacy.invalid/signed");
        asset.setMimeType("image/png");
        asset.setBusinessType("HELP_ORDER_IMAGE");
        when(fileAssets.selectByIdAndTenant(7L, 51L)).thenReturn(asset);
        when(storage.readAttachmentBytes(eq("legacy-image.png"), anyInt())).thenReturn(new byte[]{1, 2});

        var download = downloads.appHelpOrder("family", 11L, 21L, 31L, null);

        verify(appHelpOrders).requireViewAccess(context, 21L);
        assertThat(download.bytes()).containsExactly(new byte[]{1, 2});
        assertThat(download.filename()).isEqualTo("attachment.png");
    }

    @Test
    void shouldRejectLegacyEventRouteWhenEventHasCurrentAttachments() {
        when(appPatients.requireAccessContext("family")).thenReturn(familyContext(11L));
        when(helpOrderEvents.selectForAttachment(7L, 21L, 31L)).thenReturn(legacyEvent());
        when(helpOrderAttachments.selectDtosByEventId(7L, 31L)).thenReturn(List.of(new HelpOrderAttachmentDTO()));

        assertThatThrownBy(() -> downloads.appHelpOrder("family", 11L, 21L, 31L, null))
                .hasMessage("ATTACHMENT_NOT_FOUND");

        verifyNoInteractions(fileAssets, storage);
    }

    private HelpOrderEvent legacyEvent() {
        HelpOrderEvent event = new HelpOrderEvent();
        event.setAttachmentFileAssetId(51L);
        return event;
    }

    private AccessContext familyContext(long bindingId) {
        Patient patient = new Patient();
        patient.setId(12L);
        patient.setTenantId(7L);
        PatientFamilyBinding binding = new PatientFamilyBinding();
        binding.setId(bindingId);
        return new AccessContext(new AppAccount(), patient, "FAMILY", binding);
    }
}
