package com.medicine.service.admin;

import com.jayway.jsonpath.JsonPath;
import com.medicine.api.controller.AdminDdiController;
import com.medicine.api.controller.AdminPrescriptionController;
import com.medicine.api.dto.prescription.PrescriptionDTO;
import com.medicine.api.dto.prescription.PrescriptionUploadRequest;
import com.medicine.common.exception.BusinessException;
import com.medicine.common.exception.ErrorCode;
import com.medicine.common.exception.GlobalExceptionHandler;
import com.medicine.domain.identity.AppAccount;
import com.medicine.domain.identity.Patient;
import com.medicine.domain.identity.PharmacistProfile;
import com.medicine.service.app.AppPrescriptionService;
import com.medicine.service.app.CareOperationService;
import com.medicine.service.auth.AppPatientService;
import com.medicine.service.auth.JwtClaims;
import com.medicine.service.auth.ProfessionalIdentityService;
import com.medicine.service.ocr.OcrService;
import com.medicine.service.ocr.PrescriptionOcrParser;
import com.medicine.service.storage.AttachmentUploadKey;
import com.medicine.service.storage.S3CompatibleObjectStorage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "PRESCRIPTION_REVIEW_MYSQL_PORT", matches = "24641|24646")
@SpringBootTest
@ActiveProfiles("local")
class PrescriptionReviewMySqlTest {
    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        String port = System.getenv("PRESCRIPTION_REVIEW_MYSQL_PORT");
        for (String source : List.of("medicine.datasource", "medicine.legacy-auth-datasource")) {
            registry.add(source + ".url", () -> "jdbc:mysql://127.0.0.1:" + port
                    + "/prescription_review19?allowPublicKeyRetrieval=true&useSSL=false");
            registry.add(source + ".username", () -> "root");
            registry.add(source + ".password", () -> "");
        }
    }

    @Autowired AppPrescriptionService app;
    @Autowired AdminPrescriptionController prescriptionController;
    @Autowired AdminDdiController ddiController;
    @Autowired PrescriptionOcrParser parser;
    @Autowired JdbcTemplate jdbc;
    @MockBean ProfessionalIdentityService identity;
    @MockBean AppPatientService appPatient;
    @MockBean S3CompatibleObjectStorage storage;
    @MockBean OcrService ocr;
    @SpyBean CareOperationService careOperations;

    private MockMvc mvc;
    private TestingAuthenticationToken authentication;
    private AppPatientService.AccessContext patientContext;

    @BeforeEach
    void setUp() {
        String patientKey = "rx19-" + UUID.randomUUID();
        jdbc.update("""
                INSERT INTO patient (hospital_patient_id, mobile, name, tenant_id, create_time, update_time)
                VALUES (?, '13900000019', 'Synthetic patient', 1, UTC_TIMESTAMP(), UTC_TIMESTAMP())
                """, patientKey);
        Patient patient = new Patient();
        patient.setId(jdbc.queryForObject("SELECT id FROM patient WHERE hospital_patient_id = ?", Long.class, patientKey));
        patient.setTenantId(1L);
        patient.setName("Synthetic patient");
        AppAccount account = new AppAccount();
        account.setId(patient.getId());
        patientContext = new AppPatientService.AccessContext(account, patient, "PATIENT", null);
        when(appPatient.requireAccessContext("test-patient")).thenReturn(patientContext);
        when(storage.readAttachmentBytes(anyString(), anyInt())).thenReturn(new byte[]{1});

        JwtClaims claims = new JwtClaims();
        claims.setTenantId(1L);
        PharmacistProfile profile = new PharmacistProfile();
        profile.setId(19L);
        when(identity.getOrCreatePharmacistProfile(claims)).thenReturn(profile);
        authentication = new TestingAuthenticationToken("pharmacist", "test");
        authentication.setDetails(claims);
        mvc = MockMvcBuilders.standaloneSetup(prescriptionController, ddiController)
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void shouldRequireMissingMedicationBeforeScreeningAndConfirmOnlyAfterDdiReview() throws Exception {
        when(ocr.performOcr(any(), eq("image/png"))).thenAnswer(call -> parser.parse(table(true)));
        PrescriptionDTO uploaded = upload();
        long id = uploaded.getId();
        List<Map<String, Object>> draft = itemRows(id);

        assertThat(statusOf(id)).isEqualTo("OCR_DONE");
        assertThat(draft).singleElement().satisfies(row -> {
            assertThat(row.get("drug_name")).isEqualTo("阿司匹林");
            assertThat(row.get("source")).isEqualTo("OCR");
            assertThat(row.get("drug_spec")).isEqualTo("100mg/片");
        });
        assertThat(ocrRecord(id).get("structured_items_json").toString())
                .contains("PARTIAL_RECOGNITION", "阿司匹林")
                .doesNotContain("华法林", "合成姓名", "box");
        mvc.perform(get("/admin-api/prescriptions/{id}", id).principal(authentication))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ocrReviewWarnings[0]").value("PARTIAL_RECOGNITION"));

        confirm(id, """
                {"originalItemCount":2,"items":[{"drugName":"阿司匹林","reviewed":true}]}
                """).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.msg").value("PRESCRIPTION_REVIEW_COUNT_MISMATCH"));
        confirm(id, "").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.msg").value("PRESCRIPTION_REVIEW_COUNT_REQUIRED"));
        confirm(id, "{\"originalItemCount\":2,\"items\":{}}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(400));
        assertThat(itemRows(id)).isEqualTo(draft);
        assertThat(statusOf(id)).isEqualTo("OCR_DONE");
        assertThat(screenings(id)).isEmpty();

        String reviewed = """
                {"originalItemCount":2,"items":[{"drugName":"阿司匹林","reviewed":true,"drugSpec":"100mg/片"},
                {"drugName":"华法林","reviewed":true,"drugSpec":"2.5mg/片"}]}
                """;
        confirm(id, reviewed).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(ErrorCode.DDI_CONFIRM_REQUIRED.getCode()))
                .andExpect(jsonPath("$.msg").value("DDI_CONFIRM_REQUIRED"));
        assertThat(statusOf(id)).isEqualTo("OCR_DONE");
        assertThat(activeNames(id)).containsExactly("阿司匹林", "华法林");
        assertThat(screenings(id)).singleElement().satisfies(row -> {
            assertThat(row.get("confirm_status")).isEqualTo("PENDING_CONFIRM");
            assertThat(row.get("drug_b_name")).isEqualTo("华法林");
        });
        Object screeningId = screenings(id).get(0).get("id");
        mvc.perform(post("/admin-api/ddi/screenings/{id}/confirm", screeningId).principal(authentication)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"Synthetic risk reviewed\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
        confirm(id, reviewed).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PHARMACIST_CONFIRMED"));
        assertThat(statusOf(id)).isEqualTo("PHARMACIST_CONFIRMED");
        assertThat(activeNames(id)).containsExactly("阿司匹林", "华法林");
        assertThat(screenings(id)).singleElement().satisfies(row ->
                assertThat(row.get("confirm_status")).isEqualTo("CONFIRMED_CONTINUE"));

        List<Map<String, Object>> confirmedItems = itemRows(id);
        List<Map<String, Object>> confirmedScreenings = screenings(id);
        confirm(id, """
                {"originalItemCount":2,"items":[{"drugName":"氯吡格雷","reviewed":true},
                {"drugName":"华法林","reviewed":true}]}
                """).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(409))
                .andExpect(jsonPath("$.msg").value("PRESCRIPTION_REVIEW_STATE_CONFLICT"));
        reject(id).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(409));
        assertThat(statusOf(id)).isEqualTo("PHARMACIST_CONFIRMED");
        assertThat(itemRows(id)).isEqualTo(confirmedItems);
        assertThat(screenings(id)).isEqualTo(confirmedScreenings);
    }

    @Test
    void shouldConfirmManuallyDuringOcrOutageAndPrefillAfterRecovery() throws Exception {
        when(ocr.performOcr(any(), eq("image/png")))
                .thenReturn(OcrService.OcrResult.failure("OCR_LOCAL_UNAVAILABLE_OR_INVALID_RESPONSE"))
                .thenAnswer(call -> parser.parse(table(false)));
        long manualId = upload().getId();
        assertThat(statusOf(manualId)).isEqualTo("UPLOADED");
        assertThat(itemRows(manualId)).isEmpty();
        assertThat(ocrRecord(manualId).get("failure_reason")).isEqualTo("OCR_LOCAL_UNAVAILABLE_OR_INVALID_RESPONSE");
        confirm(manualId, """
                {"originalItemCount":1,"items":[{"drugName":"阿司匹林","reviewed":true}]}
                """).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PHARMACIST_CONFIRMED"));
        assertThat(activeNames(manualId)).containsExactly("阿司匹林");
        assertThat(screenings(manualId)).isEmpty();

        long recoveredId = upload().getId();
        assertThat(statusOf(recoveredId)).isEqualTo("OCR_DONE");
        assertThat(activeNames(recoveredId)).containsExactly("阿司匹林", "华法林");
        mvc.perform(get("/admin-api/prescriptions/{id}", recoveredId).principal(authentication))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.ocrReviewWarnings").isEmpty());
        assertThat(statusOf(manualId)).isEqualTo("PHARMACIST_CONFIRMED");
    }

    @Test
    void shouldRollBackItemsAndReviewOnOtherBusinessFailure() throws Exception {
        when(ocr.performOcr(any(), eq("image/png"))).thenAnswer(call -> parser.parse(table(false)));
        long id = upload().getId();
        List<Map<String, Object>> originalRows = itemRows(id);
        doThrow(new BusinessException(400, "TEST_REVIEW_FAILED")).when(careOperations).latest("PRESCRIPTION", id);

        confirm(id, """
                {"originalItemCount":2,"items":[{"drugName":"阿司匹林","reviewed":true},
                {"drugName":"维生素C","reviewed":true}]}
                """).andExpect(status().isBadRequest()).andExpect(jsonPath("$.msg").value("TEST_REVIEW_FAILED"));
        assertThat(itemRows(id)).isEqualTo(originalRows);
        assertThat(statusOf(id)).isEqualTo("OCR_DONE");
        assertThat(screenings(id)).isEmpty();
    }

    @Test
    void shouldSerializeCompetingApprovalAndRejectionOfTheSamePrescription() throws Exception {
        when(ocr.performOcr(any(), eq("image/png")))
                .thenReturn(OcrService.OcrResult.failure("OCR_LOCAL_UNAVAILABLE_OR_INVALID_RESPONSE"));
        long id = upload().getId();
        String reviewed = """
                {"originalItemCount":1,"items":[{"drugName":"阿司匹林","reviewed":true}]}
                """;
        CyclicBarrier start = new CyclicBarrier(2);
        var workers = Executors.newFixedThreadPool(2);
        int confirmationCode;
        int rejectionCode;
        try {
            var confirmation = workers.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return businessCode(confirm(id, reviewed));
            });
            var rejection = workers.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return businessCode(reject(id));
            });
            confirmationCode = confirmation.get(15, TimeUnit.SECONDS);
            rejectionCode = rejection.get(15, TimeUnit.SECONDS);
        } finally {
            workers.shutdownNow();
        }
        assertThat(List.of(confirmationCode, rejectionCode)).containsExactlyInAnyOrder(200, 409);
        if (confirmationCode == 200) {
            assertThat(statusOf(id)).isEqualTo("PHARMACIST_CONFIRMED");
            assertThat(activeNames(id)).containsExactly("阿司匹林");
        } else {
            assertThat(statusOf(id)).isEqualTo("REJECTED");
            assertThat(itemRows(id)).isEmpty();
        }
        assertThat(screenings(id)).isEmpty();
    }

    private PrescriptionDTO upload() {
        PrescriptionUploadRequest request = new PrescriptionUploadRequest();
        request.setObjectKey(AttachmentUploadKey.create(patientContext, "PRESCRIPTION", ".png"));
        request.setOriginalFilename("synthetic.png");
        request.setContentType("image/png");
        request.setSizeBytes(1L);
        return app.registerUpload("test-patient", request);
    }

    private ResultActions confirm(long id, String json) throws Exception {
        return mvc.perform(post("/admin-api/prescriptions/{id}/confirm", id).principal(authentication)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions reject(long id) throws Exception {
        return mvc.perform(post("/admin-api/prescriptions/{id}/reject", id).principal(authentication)
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Synthetic rejection\"}"));
    }

    private int businessCode(ResultActions actions) throws Exception {
        return JsonPath.read(actions.andReturn().getResponse().getContentAsString(), "$.code");
    }

    private String statusOf(long id) {
        return jdbc.queryForObject("SELECT status FROM prescription WHERE id = ?", String.class, id);
    }

    private List<Map<String, Object>> itemRows(long id) {
        return jdbc.queryForList("SELECT * FROM prescription_item WHERE prescription_id = ? ORDER BY id", id);
    }

    private List<String> activeNames(long id) {
        return jdbc.queryForList("""
                SELECT drug_name FROM prescription_item WHERE prescription_id = ? AND deleted = 0 ORDER BY sort_order, id
                """, String.class, id);
    }

    private Map<String, Object> ocrRecord(long id) {
        return jdbc.queryForMap("SELECT * FROM prescription_ocr_record WHERE prescription_id = ?", id);
    }

    private List<Map<String, Object>> screenings(long id) {
        return jdbc.queryForList("SELECT * FROM ddi_screening_log WHERE prescription_id = ? ORDER BY id", id);
    }

    private List<PrescriptionOcrParser.TextBlock> table(boolean mergedSecondRow) {
        return List.of(block("患者：合成姓名", 80, 100, 200),
                block("药品名称", 80, 200, 180), block("规格", 395, 200, 100), block("用法", 600, 200, 100),
                block("阿司匹林", 90, 300, 220), block("100mg/片", 418, 300, 164), block("每日一次", 660, 300, 180),
                block("华法林", 90, 400, 220),
                block(mergedSecondRow ? "2.5mg/片 每日一次" : "2.5mg/片", 418, 400, mergedSecondRow ? 410 : 164),
                block("医生：合成签名", 80, 500, 250));
    }

    private PrescriptionOcrParser.TextBlock block(String text, double x, double y, double width) {
        return new PrescriptionOcrParser.TextBlock(text, .98,
                new double[][]{{x, y}, {x + width, y}, {x + width, y + 40}, {x, y + 40}});
    }
}
