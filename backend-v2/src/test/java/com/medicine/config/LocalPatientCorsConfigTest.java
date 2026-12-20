package com.medicine.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.filter.CorsFilter;
import static org.assertj.core.api.Assertions.assertThat;

class LocalPatientCorsConfigTest {
    private MockHttpServletResponse preflight(String origin, String path) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("OPTIONS", path);
        request.addHeader("Origin", origin);
        request.addHeader("Access-Control-Request-Method", "POST");
        request.addHeader("Access-Control-Request-Headers", "content-type,x-auth-refresh,tenant-id");
        MockHttpServletResponse response = new MockHttpServletResponse();
        new CorsFilter(new SecurityConfig(null, new com.fasterxml.jackson.databind.ObjectMapper(), new org.springframework.mock.env.MockEnvironment()).corsConfigurationSource()).doFilter(request, response, (req, res) -> {});
        return response;
    }
    @Test
    void shouldAllowOnlyKnownPatientOriginsAndCredentials() throws Exception {
        var response = preflight("http://127.0.0.1", "/app-api/auth/session/refresh");
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader("Access-Control-Allow-Origin")).isEqualTo("http://127.0.0.1");
        assertThat(response.getHeader("Access-Control-Allow-Credentials")).isEqualTo("true");
        assertThat(preflight("https://untrusted.example", "/app-api/auth/session/refresh").getStatus()).isEqualTo(403);
        assertThat(preflight("http://127.0.0.1", "/admin-api/system/auth/session/refresh")
                .getHeader("Access-Control-Allow-Origin")).isNull();
    }
}
