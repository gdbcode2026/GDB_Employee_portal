package com.growdigitalbridge.project.client;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** The calls Project Service makes to Employee and Organization Service must relay the caller's token and fail closed. */
class ProjectClientsTest {

    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://peer");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static void signIn() {
        Jwt jwt = Jwt.withTokenValue("caller-token").header("alg", "none").subject("s")
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @Test
    void employeeLookupRelaysTheCallersToken() {
        UUID id = UUID.randomUUID();
        signIn();
        server.expect(requestTo("http://peer/api/v1/employees/me"))
                .andExpect(header("Authorization", "Bearer caller-token"))
                .andRespond(withSuccess("{\"id\":\"" + id + "\",\"firstName\":\"ignored\"}", MediaType.APPLICATION_JSON));

        assertThat(new EmployeeClient(builder.build()).resolveSelfEmployeeRef()).contains(id);
        server.verify();
    }

    @Test
    void employeeLookupFailureYieldsNoIdentity() {
        signIn();
        server.expect(requestTo("http://peer/api/v1/employees/me")).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThat(new EmployeeClient(builder.build()).resolveSelfEmployeeRef()).isEmpty();
    }

    @Test
    void teamLookupRelaysTheCallersToken() {
        UUID manager = UUID.randomUUID();
        UUID report = UUID.randomUUID();
        signIn();
        server.expect(requestTo("http://peer/api/v1/organization/reporting-relations/scope/" + manager))
                .andExpect(header("Authorization", "Bearer caller-token"))
                .andRespond(withSuccess("{\"managerEmployeeRef\":\"" + manager + "\",\"employeeRefs\":[\"" + report + "\"]}",
                        MediaType.APPLICATION_JSON));

        assertThat(new OrganizationClient(builder.build()).resolveTeamScope(manager)).containsExactly(report);
        server.verify();
    }

    @Test
    void deniedTeamLookupYieldsAnEmptyScope() {
        UUID manager = UUID.randomUUID();
        signIn();
        server.expect(requestTo("http://peer/api/v1/organization/reporting-relations/scope/" + manager))
                .andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThat(new OrganizationClient(builder.build()).resolveTeamScope(manager)).isEmpty();
    }

    @Test
    void withoutATokenNoCallIsMade() {
        assertThat(new EmployeeClient(builder.build()).resolveSelfEmployeeRef()).isEmpty();
        assertThat(new OrganizationClient(builder.build()).resolveTeamScope(UUID.randomUUID())).isEmpty();
        server.verify();
    }
}
