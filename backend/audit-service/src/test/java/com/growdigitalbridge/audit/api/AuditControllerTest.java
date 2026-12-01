package com.growdigitalbridge.audit.api;

import com.growdigitalbridge.audit.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Regression coverage for the audit-service security fix: before this, {@code SecurityConfig}
 * had no {@link org.springframework.security.oauth2.jwt.JwtDecoder} wiring at all and denied
 * {@code /api/v1/audit/events} to every caller unconditionally, including one holding
 * {@code audit.read}. These tests prove deny-by-default authorization now actually
 * distinguishes unauthenticated (401), unauthorized (403), and authorized (reaches the
 * controller) callers, while the controller's own intentional "not enabled yet" business
 * response (501) - a deliberate, documented product decision, not a security concern - is
 * left exactly as it was.
 */
@WebMvcTest(AuditController.class)
@Import(SecurityConfig.class)
class AuditControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void deniesUnauthenticatedRequestsWithUnauthorized() throws Exception {
        mockMvc.perform(get("/api/v1/audit/events"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void deniesAuthenticatedCallerWithoutAuditReadAuthority() throws Exception {
        mockMvc.perform(get("/api/v1/audit/events")
                        .with(jwt().authorities(new SimpleGrantedAuthority("employee.read.self"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void grantsAccessToCallerWithAuditReadAuthority() throws Exception {
        // audit.read now actually reaches the controller - the intentional 501 "not enabled"
        // business response is what proves the security layer stopped blocking it (anyRequest
        // ().denyAll() previously returned 403/401 here regardless of authority, and the
        // controller logic itself was never reachable).
        mockMvc.perform(get("/api/v1/audit/events")
                        .with(jwt().authorities(new SimpleGrantedAuthority("audit.read"))))
                .andExpect(status().isNotImplemented());
    }
}
