package com.medicine.service.app;

import com.medicine.api.dto.file.FileRegisterRequest;
import com.medicine.api.dto.prescription.FilePresignRequest;
import com.medicine.api.dto.prescription.FilePresignResponse;
import com.medicine.common.exception.BusinessException;
import com.medicine.config.ObjectStorageProperties;
import com.medicine.domain.file.FileAsset;
import com.medicine.domain.identity.AppAccount;
import com.medicine.domain.identity.Patient;
import com.medicine.repository.file.FileAssetMapper;
import com.medicine.service.auth.AppPatientService;
import com.medicine.service.storage.AttachmentUploadKey;
import com.medicine.service.storage.S3CompatibleObjectStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;

@ExtendWith(MockitoExtension.class)
class AppFileServiceTest {

    private static final String SUBJECT = "13800138000";

    @Mock
    private S3CompatibleObjectStorage objectStorage;

    @Spy
    private ObjectStorageProperties objectStorageProperties = new ObjectStorageProperties();

    @Mock
    private AppPatientService appPatientService;

    @Mock
    private FileAssetMapper fileAssetMapper;

    @InjectMocks
    private AppFileService appFileService;

    @Test
    void shouldPersistPresignedAssetForAuthenticatedAccount() {
        when(objectStorage.createPresignedUploadUrl(anyString())).thenReturn("upload:url");
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        when(fileAssetMapper.insert(any(FileAsset.class))).thenAnswer(invocation -> {
            ((FileAsset) invocation.getArgument(0)).setId(42L);
            return 1;
        });
        FilePresignRequest request = new FilePresignRequest();
        request.setFilename("bruise.png"); request.setContentType("image/png"); request.setSizeBytes(2048L);
        request.setBusinessType("HELP_ORDER_IMAGE");

        FilePresignResponse response = appFileService.presign("13800138000", request);

        ArgumentCaptor<FileAsset> captor = ArgumentCaptor.forClass(FileAsset.class);
        verify(fileAssetMapper).insert(captor.capture());
        assertThat(response.getFileAssetId()).isEqualTo(42L);
        assertThat(captor.getValue().getScanStatus()).isEqualTo("PRESIGNED");
        assertThat(captor.getValue().getUploadedById()).isEqualTo(101L);
    }

    @Test
    void shouldCompleteExistingPresignedAssetById() {
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        FileAsset asset = new FileAsset();
        asset.setId(42L); asset.setTenantId(7L); asset.setUploadedById(101L); asset.setBusinessType("HELP_ORDER_IMAGE");
        asset.setScanStatus("PRESIGNED"); asset.setObjectKey("help-orders/images/2026-08-22/a.png");
        asset.setOriginalFilename("a.png"); asset.setMimeType("image/png"); asset.setSizeBytes(100L);
        when(fileAssetMapper.selectByIdAndTenant(7L, 42L)).thenReturn(asset);
        FileRegisterRequest request = new FileRegisterRequest();
        request.setFileAssetId(42L); request.setOriginalFilename("a.png"); request.setContentType("image/png");
        request.setSizeBytes(100L); request.setBusinessType("HELP_ORDER_IMAGE");
        when(fileAssetMapper.completeRegistration(asset)).thenReturn(1);

        var result = appFileService.register("13800138000", request);

        assertThat(result.getId()).isEqualTo(42L);
        verify(fileAssetMapper).completeRegistration(asset);
    }

    @Test
    void shouldCompleteSamePresignedAssetForLegacyObjectKeyRegistration() {
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        FileAsset asset = new FileAsset();
        asset.setId(42L); asset.setTenantId(7L); asset.setUploadedById(101L); asset.setBusinessType("HELP_ORDER_IMAGE");
        asset.setScanStatus("PRESIGNED"); asset.setObjectKey("help-orders/images/2026-08-22/a.png");
        asset.setOriginalFilename("a.png"); asset.setMimeType("image/png"); asset.setSizeBytes(100L);
        when(fileAssetMapper.selectByObjectKeyAndTenant(7L, asset.getObjectKey())).thenReturn(asset);
        FileRegisterRequest request = new FileRegisterRequest();
        request.setObjectKey(asset.getObjectKey()); request.setOriginalFilename("a.png"); request.setContentType("image/png");
        request.setSizeBytes(100L); request.setBusinessType("HELP_ORDER_IMAGE");
        when(fileAssetMapper.completeRegistration(asset)).thenReturn(1);

        var result = appFileService.register("13800138000", request);

        assertThat(result.getId()).isEqualTo(42L);
        verify(fileAssetMapper).completeRegistration(asset);
        verify(fileAssetMapper, never()).insert(any(FileAsset.class));
    }

    @Test
    void shouldRejectPresignedAssetWhenRegistrationMetadataDoesNotMatch() {
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        FileAsset asset = new FileAsset();
        asset.setId(42L); asset.setTenantId(7L); asset.setUploadedById(101L); asset.setBusinessType("HELP_ORDER_IMAGE");
        asset.setScanStatus("PRESIGNED"); asset.setObjectKey("help-orders/images/2026-08-22/a.png");
        asset.setOriginalFilename("a.png"); asset.setMimeType("image/png"); asset.setSizeBytes(100L);
        when(fileAssetMapper.selectByIdAndTenant(7L, 42L)).thenReturn(asset);
        FileRegisterRequest request = new FileRegisterRequest();
        request.setFileAssetId(42L); request.setOriginalFilename("a.png"); request.setContentType("image/png");
        request.setSizeBytes(101L); request.setBusinessType("HELP_ORDER_IMAGE");

        assertThatThrownBy(() -> appFileService.register("13800138000", request))
                .isInstanceOf(BusinessException.class)
                .hasMessage("FILE_ASSET_INVALID");
    }

    @Test
    void shouldRejectRegistrationWhenCleanupClaimWinsRace() {
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        FileAsset asset = new FileAsset();
        asset.setId(42L); asset.setTenantId(7L); asset.setUploadedById(101L); asset.setBusinessType("HELP_ORDER_IMAGE");
        asset.setScanStatus("PRESIGNED"); asset.setObjectKey("help-orders/images/2026-08-22/a.png");
        asset.setOriginalFilename("a.png"); asset.setMimeType("image/png"); asset.setSizeBytes(100L);
        when(fileAssetMapper.selectByIdAndTenant(7L, 42L)).thenReturn(asset);
        when(fileAssetMapper.completeRegistration(asset)).thenReturn(0);
        FileRegisterRequest request = new FileRegisterRequest();
        request.setFileAssetId(42L); request.setOriginalFilename("a.png"); request.setContentType("image/png");
        request.setSizeBytes(100L); request.setBusinessType("HELP_ORDER_IMAGE");

        assertThatThrownBy(() -> appFileService.register("13800138000", request))
                .isInstanceOf(BusinessException.class)
                .hasMessage("FILE_ASSET_REGISTRATION_CONFLICT");
    }

    @Test
    void shouldCreatePresignPayloadForPrescriptionImage() {
        when(objectStorage.createPresignedUploadUrl(anyString())).thenAnswer(invocation -> "upload:" + invocation.getArgument(0));
        when(appPatientService.requireAccessContext(SUBJECT)).thenReturn(accessContext());

        FilePresignRequest request = new FilePresignRequest();
        request.setFilename("rx-photo.jpg");
        request.setContentType("image/jpeg");
        request.setSizeBytes(1024L);
        request.setBusinessType("PRESCRIPTION");

        FilePresignResponse response = appFileService.presign(SUBJECT, request);

        assertThat(response.getObjectKey()).startsWith("prescriptions/owned/7/201/101/0/");
        assertThat(response.getUploadUrl()).startsWith("upload:");
        assertThat(response.getDownloadUrl()).isNull();
    }

    @Test
    void shouldRejectUnsupportedContentType() {
        FilePresignRequest request = new FilePresignRequest();
        request.setFilename("rx.pdf");
        request.setContentType("application/pdf");
        request.setSizeBytes(1024L);
        request.setBusinessType("PRESCRIPTION");

        assertThatThrownBy(() -> appFileService.presign(SUBJECT, request))
                .isInstanceOf(BusinessException.class)
                .hasMessage("FILE_UPLOAD_INVALID_TYPE");
    }

    @Test
    void shouldPresignHelpOrderImageWithoutDownloadUrl() {
        when(objectStorage.createPresignedUploadUrl(anyString())).thenAnswer(invocation -> "upload:" + invocation.getArgument(0));
        when(appPatientService.requireAccessContext(SUBJECT)).thenReturn(accessContext());

        FilePresignRequest request = new FilePresignRequest();
        request.setFilename("bruise.png");
        request.setContentType("image/png");
        request.setSizeBytes(2048L);
        request.setBusinessType("HELP_ORDER_IMAGE");

        FilePresignResponse response = appFileService.presign(SUBJECT, request);

        assertThat(response.getObjectKey()).contains("help-orders/images/");
        assertThat(response.getUploadUrl()).startsWith("upload:");
        assertThat(response.getDownloadUrl()).isNull();
    }

    @Test
    void shouldPresignHelpOrderAudioSourceWithoutDownloadUrl() {
        when(objectStorage.createPresignedUploadUrl(anyString())).thenAnswer(invocation -> "upload:" + invocation.getArgument(0));
        when(appPatientService.requireAccessContext(SUBJECT)).thenReturn(accessContext());

        FilePresignRequest request = new FilePresignRequest();
        request.setFilename("voice-source.wav");
        request.setContentType("audio/wav");
        request.setSizeBytes(16000L);
        request.setBusinessType("HELP_ORDER_AUDIO_TRANSCRIPT_SOURCE");

        FilePresignResponse response = appFileService.presign(SUBJECT, request);

        assertThat(response.getObjectKey()).contains("help-orders/audio-transcript-source/");
        assertThat(response.getUploadUrl()).startsWith("upload:");
        assertThat(response.getDownloadUrl()).isNull();
    }

    @Test
    void shouldNormalizeParameterizedAudioContentTypeForPresignAndRegister() {
        when(objectStorage.createPresignedUploadUrl(anyString())).thenAnswer(invocation -> "upload:" + invocation.getArgument(0));
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        FileAsset[] pending = new FileAsset[1];
        when(fileAssetMapper.insert(any(FileAsset.class))).thenAnswer(invocation -> {
            FileAsset fileAsset = invocation.getArgument(0);
            pending[0] = fileAsset;
            fileAsset.setId(99L);
            return 1;
        });

        FilePresignRequest presignRequest = new FilePresignRequest();
        presignRequest.setFilename("voice.webm");
        presignRequest.setContentType("audio/webm;codecs=opus");
        presignRequest.setSizeBytes(4096L);
        presignRequest.setBusinessType("HELP_ORDER_AUDIO");

        FilePresignResponse presignResponse = appFileService.presign(SUBJECT, presignRequest);

        assertThat(presignResponse.getObjectKey()).contains("help-orders/audio/");
        assertThat(presignResponse.getContentType()).isEqualTo("audio/webm");
        assertThat(presignResponse.getUploadUrl()).startsWith("upload:");
        assertThat(presignResponse.getDownloadUrl()).isNull();

        when(fileAssetMapper.selectByObjectKeyAndTenant(accessContext().patient().getTenantId(), presignResponse.getObjectKey())).thenReturn(pending[0]);
        when(fileAssetMapper.completeRegistration(pending[0])).thenReturn(1);
        FileRegisterRequest registerRequest = new FileRegisterRequest();
        registerRequest.setObjectKey(presignResponse.getObjectKey());
        registerRequest.setOriginalFilename("voice.webm");
        registerRequest.setContentType("audio/webm;codecs=opus");
        registerRequest.setSizeBytes(4096L);
        registerRequest.setBusinessType("HELP_ORDER_AUDIO");

        var result = appFileService.register("13800138000", registerRequest);

        assertThat(result.getId()).isEqualTo(99L);
        assertThat(result.getContentType()).isEqualTo("audio/webm");
        assertThat(result.getBusinessType()).isEqualTo("HELP_ORDER_AUDIO");
        verify(fileAssetMapper).insert(any(FileAsset.class));
    }

    @Test
    void shouldRejectParameterizedUnsupportedContentType() {
        FilePresignRequest request = new FilePresignRequest();
        request.setFilename("rx.pdf");
        request.setContentType("application/pdf; charset=utf-8");
        request.setSizeBytes(1024L);
        request.setBusinessType("PRESCRIPTION");

        assertThatThrownBy(() -> appFileService.presign(SUBJECT, request))
                .isInstanceOf(BusinessException.class)
                .hasMessage("FILE_UPLOAD_INVALID_TYPE");
    }

    @Test
    void shouldRegisterHelpOrderImageForCurrentAppAccount() {
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        when(fileAssetMapper.insert(any(FileAsset.class))).thenAnswer(invocation -> {
            FileAsset fileAsset = invocation.getArgument(0);
            fileAsset.setId(77L);
            return 1;
        });

        FileRegisterRequest request = new FileRegisterRequest();
        request.setObjectKey(AttachmentUploadKey.create(accessContext(), "HELP_ORDER_IMAGE", ".png"));
        request.setOriginalFilename("bruise.png");
        request.setContentType("image/png");
        request.setSizeBytes(2048L);
        request.setBusinessType("HELP_ORDER_IMAGE");

        var result = appFileService.register("13800138000", request);

        assertThat(result.getId()).isEqualTo(77L);
        assertThat(result.getBusinessType()).isEqualTo("HELP_ORDER_IMAGE");
        verify(objectStorage).requireUploadedSize(request.getObjectKey(), 2048L);
        verify(fileAssetMapper).insert(org.mockito.ArgumentMatchers.argThat(
                file -> file.getTenantId().equals(7L) && file.getUploadedById().equals(101L)));
    }

    @Test
    void shouldRegisterHelpOrderPlaybackAudioForCurrentAppAccount() {
        when(appPatientService.requireAccessContext("13800138000")).thenReturn(accessContext());
        when(fileAssetMapper.insert(any(FileAsset.class))).thenAnswer(invocation -> {
            FileAsset fileAsset = invocation.getArgument(0);
            fileAsset.setId(88L);
            return 1;
        });

        FileRegisterRequest request = new FileRegisterRequest();
        request.setObjectKey(AttachmentUploadKey.create(accessContext(), "HELP_ORDER_AUDIO", ".webm"));
        request.setOriginalFilename("voice.webm");
        request.setContentType("audio/webm");
        request.setSizeBytes(4096L);
        request.setBusinessType("HELP_ORDER_AUDIO");

        var result = appFileService.register("13800138000", request);

        assertThat(result.getId()).isEqualTo(88L);
        assertThat(result.getBusinessType()).isEqualTo("HELP_ORDER_AUDIO");
        verify(fileAssetMapper).insert(any(FileAsset.class));
    }

    @Test
    void shouldRejectAnotherAccountsUploadBeforeCheckingStorage() {
        var owner = accessContext();
        owner.appAccount().setId(102L);
        when(appPatientService.requireAccessContext(SUBJECT)).thenReturn(accessContext());

        FileRegisterRequest request = new FileRegisterRequest();
        request.setObjectKey(AttachmentUploadKey.create(owner, "HELP_ORDER_IMAGE", ".png"));
        request.setOriginalFilename("photo.png");
        request.setContentType("image/png");
        request.setSizeBytes(2048L);
        request.setBusinessType("HELP_ORDER_IMAGE");

        assertThatThrownBy(() -> appFileService.register(SUBJECT, request))
                .isInstanceOf(BusinessException.class)
                .hasMessage("FILE_UPLOAD_INVALID_TYPE");
        verifyNoInteractions(objectStorage, fileAssetMapper);
    }

    private AppPatientService.AccessContext accessContext() {
        AppAccount account = new AppAccount();
        account.setId(101L);
        account.setAccountType("PATIENT");

        Patient patient = new Patient();
        patient.setId(201L);
        patient.setTenantId(7L);

        return new AppPatientService.AccessContext(account, patient, "PATIENT");
    }
}
