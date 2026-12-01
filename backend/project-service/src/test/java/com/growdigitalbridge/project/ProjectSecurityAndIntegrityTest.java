package com.growdigitalbridge.project;

import com.growdigitalbridge.project.domain.MembershipRole;
import com.growdigitalbridge.project.domain.ProjectMembership;
import com.growdigitalbridge.project.domain.Task;
import com.growdigitalbridge.project.domain.TaskPriority;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Authentication, the per-endpoint authority matrix, token claim mapping and data integrity. */
class ProjectSecurityAndIntegrityTest extends AbstractProjectApiTest {

    private record Endpoint(String name, Supplier<MockHttpServletRequestBuilder> request, Set<String> allowed) { }

    private List<Endpoint> endpoints() {
        String project = "/api/v1/projects/" + UUID.randomUUID();
        String task = "/api/v1/tasks/" + UUID.randomUUID();
        String member = project + "/members/" + UUID.randomUUID();
        return List.of(
                new Endpoint("GET projects", () -> get("/api/v1/projects"), Set.of(READ, MANAGE)),
                new Endpoint("POST projects", () -> json(post("/api/v1/projects"),
                        "{\"code\":\"" + uniqueCode() + "\",\"name\":\"Matrix\"}"), Set.of(MANAGE)),
                new Endpoint("GET project", () -> get(project), Set.of(READ, MANAGE)),
                new Endpoint("PATCH project", () -> json(patch(project), "{\"name\":\"x\"}"), Set.of(MANAGE)),
                new Endpoint("GET members", () -> get(project + "/members"), Set.of(READ, MANAGE)),
                new Endpoint("POST members", () -> json(post(project + "/members"),
                        "{\"employeeRef\":\"" + UUID.randomUUID() + "\"}"), Set.of(MANAGE)),
                new Endpoint("PATCH member", () -> json(patch(member), "{\"status\":\"REMOVED\"}"), Set.of(MANAGE)),
                new Endpoint("GET project tasks", () -> get(project + "/tasks"), Set.of(TASK_SELF, TASK_TEAM, MANAGE)),
                new Endpoint("POST project tasks", () -> json(post(project + "/tasks"), "{\"title\":\"x\"}"),
                        Set.of(TASK_TEAM, MANAGE)),
                new Endpoint("GET my tasks", () -> get("/api/v1/tasks/me"), Set.of(TASK_SELF)),
                new Endpoint("GET tasks", () -> get("/api/v1/tasks"), Set.of(TASK_TEAM, MANAGE)),
                new Endpoint("PATCH task", () -> json(patch(task), "{\"status\":\"DONE\"}"), Set.of(TASK_SELF, TASK_TEAM, MANAGE)));
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String content) {
        return request.contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(content);
    }

    @Test
    void everyEndpointRejectsUnauthenticatedCallers() throws Exception {
        List<String> wrong = new ArrayList<>();
        for (Endpoint endpoint : endpoints()) {
            int status = mockMvc.perform(endpoint.request().get()).andReturn().getResponse().getStatus();
            if (status != 401) {
                wrong.add(endpoint.name() + " -> " + status);
            }
        }
        assertThat(wrong).isEmpty();
    }

    @Test
    void everyEndpointEnforcesItsAuthorities() throws Exception {
        UUID self = UUID.randomUUID();
        List<String> authorities = List.of("leave.read.self", READ, MANAGE, TASK_SELF, TASK_TEAM);
        assertSoftly(softly -> {
            for (Endpoint endpoint : endpoints()) {
                for (String authority : authorities) {
                    try {
                        int status = perform(endpoint.request().get(), as(self, authority)).getResponse().getStatus();
                        if (endpoint.allowed().contains(authority)) {
                            softly.assertThat(status).as("%s with %s is allowed", endpoint.name(), authority).isIn(200, 201, 404);
                        } else {
                            softly.assertThat(status).as("%s with %s is forbidden", endpoint.name(), authority).isEqualTo(403);
                        }
                    } catch (Exception e) {
                        softly.fail(endpoint.name() + " with " + authority + " threw " + e);
                    }
                }
                try {
                    softly.assertThat(perform(endpoint.request().get(), as(self)).getResponse().getStatus())
                            .as("%s with no authority", endpoint.name()).isEqualTo(403);
                } catch (Exception e) {
                    softly.fail(endpoint.name() + " with no authority threw " + e);
                }
            }
        });
    }

    @Test
    void routesAndMethodsThatAreNotImplementedAreDeniedByDefault() throws Exception {
        String project = "/api/v1/projects/" + UUID.randomUUID();
        String task = "/api/v1/tasks/" + UUID.randomUUID();
        List<Supplier<MockHttpServletRequestBuilder>> unmapped = List.of(
                () -> delete(project), () -> put(project), () -> delete(project + "/members/" + UUID.randomUUID()),
                () -> get(task), () -> delete(task), () -> post("/api/v1/tasks"), () -> get("/api/v1/unknown"));

        for (Supplier<MockHttpServletRequestBuilder> request : unmapped) {
            // The deny-all rule answers 403 even without a token; nothing is reachable either way.
            expect(403, mockMvc.perform(request.get()).andReturn());
            expect(403, perform(request.get(), caller(MANAGE, READ, TASK_SELF, TASK_TEAM)));
        }
    }

    @Test
    void healthIsPublic() throws Exception {
        expect(200, mockMvc.perform(get("/actuator/health/liveness")).andReturn());
    }

    private static Jwt token(String value, String claim, List<String> values) {
        return Jwt.withTokenValue(value).header("alg", "none").subject("real-subject").claim(claim, values)
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60)).build();
    }

    @Test
    void bearerTokensAreAuthorisedByTheirPermissionsClaimOnly() throws Exception {
        when(jwtDecoder.decode("permitted")).thenReturn(token("permitted", "permissions", List.of(MANAGE)));
        when(jwtDecoder.decode("role-only")).thenReturn(token("role-only", "roles", List.of(MANAGE)));
        when(jwtDecoder.decode("other")).thenReturn(token("other", "permissions", List.of("leave.read.self")));
        when(jwtDecoder.decode("tampered")).thenThrow(new BadJwtException("bad signature"));

        expect(200, mockMvc.perform(get("/api/v1/projects").header("Authorization", "Bearer permitted")).andReturn());
        // A role name is prefixed ROLE_ and therefore never stands in for a permission.
        expect(403, mockMvc.perform(get("/api/v1/projects").header("Authorization", "Bearer role-only")).andReturn());
        expect(403, mockMvc.perform(get("/api/v1/projects").header("Authorization", "Bearer other")).andReturn());
        expect(401, mockMvc.perform(get("/api/v1/projects").header("Authorization", "Bearer tampered")).andReturn());
    }

    // ---------------------------------------------------------------- data integrity

    @Test
    void theDatabaseRejectsOrphanAndDuplicateRows() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID projectId = createProject(owner);
        createTask(projectId, owner, "child");
        Instant now = Instant.now();

        assertThatThrownBy(() -> taskRepository.saveAndFlush(new Task(UUID.randomUUID(), UUID.randomUUID(), null,
                "orphan", null, TaskPriority.LOW, null, "test", now)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> membershipRepository.saveAndFlush(new ProjectMembership(UUID.randomUUID(),
                UUID.randomUUID(), owner, MembershipRole.MEMBER, "test", now)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> membershipRepository.saveAndFlush(new ProjectMembership(UUID.randomUUID(),
                projectId, owner, MembershipRole.MEMBER, "test", now)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("delete from projects where id = ?", projectId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void aFailedEventWriteRollsTheWholeChangeBack() throws Exception {
        String code = uniqueCode();
        long memberships = membershipRepository.count();
        doThrow(new IllegalStateException("outbox unavailable"))
                .when(outboxEventWriter).write(anyString(), any(), any(), any());

        MvcResult result = send(post("/api/v1/projects"), as(UUID.randomUUID(), MANAGE), body("code", code, "name", "Atomic"));

        assertThat(expect(500, result).get("detail").asText()).isEqualTo("An unexpected error occurred.");
        assertThat(projectRepository.existsByCode(code)).isFalse();
        assertThat(membershipRepository.count()).isEqualTo(memberships);
    }

    @Test
    void anInvalidCorrelationHeaderIsReplaced() throws Exception {
        MvcResult result = send(post("/api/v1/projects").header("X-Correlation-Id", "not-a-uuid"),
                as(UUID.randomUUID(), MANAGE), body("code", uniqueCode(), "name", "Correlated"));
        UUID projectId = id(expect(201, result));

        UUID echoed = UUID.fromString(result.getResponse().getHeader("X-Correlation-Id"));
        assertThat(events(projectId).get(0).getCorrelationId()).isEqualTo(echoed);
    }
}
