package com.medicine.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.medicine.common.model.CommonResult;
import com.medicine.service.auth.JwtAuthenticationFilter;
import com.medicine.service.auth.JwtClaims;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.ArrayList;
import java.util.List;

@Configuration
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final ObjectMapper objectMapper;
    private final Environment environment;

    public SecurityConfig(
            JwtAuthenticationFilter jwtAuthenticationFilter,
            ObjectMapper objectMapper,
            Environment environment
    ) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.objectMapper = objectMapper;
        this.environment = environment;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .cors(Customizer.withDefaults())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, ex) -> {
                            response.setStatus(HttpStatus.UNAUTHORIZED.value());
                            response.setCharacterEncoding("UTF-8");
                            response.setContentType("application/json");
                            CommonResult<Void> body = CommonResult.fail(HttpStatus.UNAUTHORIZED.value(), "UNAUTHORIZED");
                            response.getWriter().write(objectMapper.writeValueAsString(body));
                        })
                        .accessDeniedHandler((request, response, ex) -> {
                            response.setStatus(HttpStatus.FORBIDDEN.value());
                            response.setCharacterEncoding("UTF-8");
                            response.setContentType("application/json");
                            CommonResult<Void> body = CommonResult.fail(HttpStatus.FORBIDDEN.value(), "FORBIDDEN");
                            response.getWriter().write(objectMapper.writeValueAsString(body));
                        })
                )
                .authorizeHttpRequests(auth -> {
                    auth.requestMatchers(
                            "/health",
                            "/app-api/auth/send-otp",
                            "/app-api/auth/login",
                            "/app-api/auth/refresh-token",
                            "/app-api/auth/session/login",
                            "/app-api/auth/session/refresh",
                            "/app-api/auth/session/logout",
                            "/admin-api/system/auth/login",
                            "/admin-api/system/auth/refresh-token",
                            "/admin-api/system/auth/session/login",
                            "/admin-api/system/auth/session/refresh",
                            "/admin-api/system/auth/session/logout"
                    ).permitAll();
                    if (environment.acceptsProfiles(Profiles.of("local"))) {
                        auth.requestMatchers(
                                "/v3/api-docs/**",
                                "/swagger-ui/**",
                                "/swagger-ui.html"
                        ).permitAll();
                    }
                    auth.requestMatchers("/app-api/**").access((authentication, request) -> new AuthorizationDecision(
                            authentication.get().getDetails() instanceof JwtClaims claims && claims.isApp()));
                    auth.requestMatchers("/admin-api/**").access((authentication, request) -> new AuthorizationDecision(
                            authentication.get().getDetails() instanceof JwtClaims claims && claims.isProfessional()));
                    auth.anyRequest().permitAll();
                })
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        List<String> allowedOrigins = new ArrayList<>(List.of("https://localhost"));
        if (environment.acceptsProfiles(Profiles.of("local"))) {
            allowedOrigins.add("http://localhost");
        }
        configuration.setAllowedOrigins(allowedOrigins);
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        if (!environment.acceptsProfiles(Profiles.of("prod"))) {
            CorsConfiguration patient = new CorsConfiguration(configuration);
            patient.setAllowedOrigins(allowedOrigins);
            patient.addAllowedOrigin("http://127.0.0.1");
            patient.addAllowedOrigin("http://127.0.0.1:3001");
            patient.addAllowedOrigin("http://localhost:3001");
            source.registerCorsConfiguration("/app-api/**", patient);
        }
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
