package com.medicine.api.controller;

import com.medicine.common.exception.BusinessException;
import com.medicine.service.storage.AttachmentDownloadService;
import com.medicine.service.storage.AttachmentDownloadService.Download;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AttachmentDownloadControllerTest {

    private static final String URL = "/app-api/help-orders/21/events/31/attachments/41/download";
    private final TestingAuthenticationToken authentication = new TestingAuthenticationToken("family", "test");
    private final AttachmentDownloadService downloads = mock(AttachmentDownloadService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new AttachmentDownloadController(downloads)).build();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            bytes=1-2 | bytes 1-2/5 | 1 | 2
            bytes=-2  | bytes 3-4/5 | 3 | 4
            bytes=3-  | bytes 3-4/5 | 3 | 4
            """)
    void shouldReturnOnlyTheAuthorizedRange(String range, String contentRange, byte first, byte second) throws Exception {
        when(downloads.appHelpOrder("family", 11L, 21L, 31L, 41L))
                .thenReturn(new Download(new byte[]{0, 1, 2, 3, 4}, "audio/wav", "voice.wav"));

        mvc.perform(get(URL).principal(authentication).param("bindingId", "11").header(HttpHeaders.RANGE, range))
                .andExpect(status().isPartialContent())
                .andExpect(header().string(HttpHeaders.CONTENT_RANGE, contentRange))
                .andExpect(header().string(HttpHeaders.CONTENT_LENGTH, "2"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"voice.wav\""))
                .andExpect(content().contentType("audio/wav"))
                .andExpect(content().bytes(new byte[]{first, second}));
    }

    @Test
    void shouldRejectInvalidRangeAfterAuthorizingRequest() throws Exception {
        when(downloads.appHelpOrder("family", 11L, 21L, 31L, 41L))
                .thenReturn(new Download(new byte[]{0, 1, 2, 3, 4}, "audio/wav", "voice.wav"));

        mvc.perform(get(URL).principal(authentication).param("bindingId", "11").header(HttpHeaders.RANGE, "bytes=7-"))
                .andExpect(status().isRequestedRangeNotSatisfiable())
                .andExpect(header().string(HttpHeaders.CONTENT_RANGE, "bytes */5"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(content().bytes(new byte[0]));
    }

    @Test
    void shouldNotDiscloseObjectSizeForRevokedBinding() throws Exception {
        when(downloads.appHelpOrder("family", 10L, 21L, 31L, 41L))
                .thenThrow(new BusinessException(403, "PATIENT_ACCESS_REVOKED"));

        mvc.perform(get(URL).principal(authentication).param("bindingId", "10").header(HttpHeaders.RANGE, "bytes=0-"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.CONTENT_RANGE))
                .andExpect(header().doesNotExist(HttpHeaders.LOCATION))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
    }
}
