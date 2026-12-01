package com.growdigitalbridge.project;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Project creation, details, listing, update and status lifecycle. */
class ProjectApiIntegrationTest extends AbstractProjectApiTest {

    // ---------------------------------------------------------------- creation

    @Test
    void creationReturnsTheActiveProjectOwnedByTheCallerWithLocationEventAndAudit() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();
        String code = uniqueCode();

        MvcResult result = send(post("/api/v1/projects").header("X-Correlation-Id", correlationId.toString()),
                as(owner, MANAGE), body("code", code, "name", "Apollo"));
        JsonNode project = expect(201, result);
        UUID projectId = id(project);

        assertThat(result.getResponse().getHeader("Location")).isEqualTo("/api/v1/projects/" + projectId);
        assertThat(result.getResponse().getHeader("X-Correlation-Id")).isEqualTo(correlationId.toString());
        assertThat(project.get("code").asText()).isEqualTo(code);
        assertThat(project.get("name").asText()).isEqualTo("Apollo");
        assertThat(project.get("ownerRef").asText()).isEqualTo(owner.toString());
        assertThat(project.get("status").asText()).isEqualTo("ACTIVE");
        assertThat(project.hasNonNull("createdAt")).isTrue();
        assertThat(project.hasNonNull("updatedAt")).isTrue();

        assertThat(jdbc.queryForObject("select created_by from projects where id = ?", String.class, projectId)).isEqualTo(SUBJECT);
        assertThat(events(projectId)).singleElement().satisfies(event -> {
            assertThat(event.getEventType()).isEqualTo("project.created.v1");
            assertThat(event.getCorrelationId()).isEqualTo(correlationId);
            JsonNode data = payload(event);
            assertThat(data.get("code").asText()).isEqualTo(code);
            assertThat(data.get("ownerId").asText()).isEqualTo(owner.toString());
            assertThat(data.get("status").asText()).isEqualTo("ACTIVE");
        });
    }

    @Test
    void ownerAndStatusSuppliedByTheClientAreIgnored() throws Exception {
        UUID owner = UUID.randomUUID();

        JsonNode project = expect(201, send(post("/api/v1/projects"), as(owner, MANAGE),
                body("code", uniqueCode(), "name", "Spoof", "ownerRef", UUID.randomUUID(), "status", "INACTIVE")));

        assertThat(project.get("ownerRef").asText()).isEqualTo(owner.toString());
        assertThat(project.get("status").asText()).isEqualTo("ACTIVE");
    }

    @Test
    void duplicateCodeIsAConflictAndLeavesNothingBehind() throws Exception {
        String code = uniqueCode();
        createProject(UUID.randomUUID(), code, "First");
        long projects = projectRepository.count();
        long memberships = membershipRepository.count();
        long events = outboxRepository.count();

        JsonNode problem = expect(409, send(post("/api/v1/projects"), as(UUID.randomUUID(), MANAGE),
                body("code", code, "name", "Second")));

        assertThat(problem.get("detail").asText()).contains(code);
        assertThat(projectRepository.count()).isEqualTo(projects);
        assertThat(membershipRepository.count()).isEqualTo(memberships);
        assertThat(outboxRepository.count()).isEqualTo(events);
    }

    @Test
    void creationValidatesCodeAndName() throws Exception {
        UUID owner = UUID.randomUUID();
        long before = projectRepository.count();
        List<String> invalid = List.of(
                body("name", "No code"),
                body("code", "", "name", "Empty code"),
                body("code", "   ", "name", "Blank code"),
                body("code", "x".repeat(65), "name", "Long code"),
                body("code", uniqueCode()),
                body("code", uniqueCode(), "name", ""),
                body("code", uniqueCode(), "name", "   "),
                body("code", uniqueCode(), "name", "n".repeat(161)),
                "{}",
                "{not json",
                "");

        for (String json : invalid) {
            expect(400, send(post("/api/v1/projects"), as(owner, MANAGE), json));
        }
        assertThat(projectRepository.count()).isEqualTo(before);

        // Boundary values are accepted.
        String longestCode = (uniqueCode() + "y".repeat(64)).substring(0, 64);
        expect(201, send(post("/api/v1/projects"), as(owner, MANAGE), body("code", longestCode, "name", "n".repeat(160))));
    }

    @Test
    void creationWithAnUnsupportedContentTypeIsRejectedAsAClientError() throws Exception {
        expect(415, perform(post("/api/v1/projects").contentType(MediaType.TEXT_PLAIN).content("code=x"),
                as(UUID.randomUUID(), MANAGE)));
    }

    @Test
    void creationRequiresALinkedEmployeeProfile() throws Exception {
        String code = uniqueCode();

        expect(404, send(post("/api/v1/projects"), as(null, MANAGE), body("code", code, "name", "Nobody")));

        assertThat(projectRepository.existsByCode(code)).isFalse();
    }

    // ---------------------------------------------------------------- details

    @Test
    void detailsAreVisibleToMembersAndManagersOnly() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        UUID outsider = UUID.randomUUID();
        UUID projectId = createProject(owner);
        UUID membershipId = addMember(projectId, member);
        String url = "/api/v1/projects/" + projectId;

        expect(200, perform(get(url), as(owner, READ)));
        expect(200, perform(get(url), as(member, READ)));
        expect(200, perform(get(url), as(outsider, MANAGE)));
        expect(404, perform(get(url), as(outsider, READ)));
        expect(404, perform(get(url), as(null, READ)));

        expect(200, updateMember(projectId, membershipId, body("status", "REMOVED")));
        expect(404, perform(get(url), as(member, READ)));
    }

    @Test
    void detailsOfAnUnknownOrMalformedIdAreRejected() throws Exception {
        expect(404, perform(get("/api/v1/projects/" + UUID.randomUUID()), admin()));
        expect(400, perform(get("/api/v1/projects/not-a-uuid"), admin()));
    }

    // ---------------------------------------------------------------- listing

    @Test
    void managerCanListProjectsWithoutAnyFilter() throws Exception {
        UUID first = createProject(UUID.randomUUID());
        UUID second = createProject(UUID.randomUUID());

        assertThat(listIds("/api/v1/projects?size=200&sort=createdAt,desc", admin())).contains(first, second);
        expect(200, perform(get("/api/v1/projects"), admin()));
    }

    @Test
    void memberSeesExactlyTheProjectsTheyActivelyBelongTo() throws Exception {
        UUID member = UUID.randomUUID();
        UUID alpha = createProject(UUID.randomUUID(), uniqueCode(), "Alpha");
        UUID beta = createProject(UUID.randomUUID(), uniqueCode(), "Beta");
        UUID left = createProject(UUID.randomUUID(), uniqueCode(), "Left");
        createProject(UUID.randomUUID(), uniqueCode(), "Never joined");
        addMember(alpha, member);
        addMember(beta, member);
        UUID leftMembership = addMember(left, member);
        expect(200, updateMember(left, leftMembership, body("status", "REMOVED")));

        // The call the portal's Projects page makes: no status and no query.
        assertThat(listIds("/api/v1/projects?size=50", as(member, READ))).containsExactly(alpha, beta);
        assertThat(listIds("/api/v1/projects?sort=name,desc", as(member, READ))).containsExactly(beta, alpha);
    }

    @Test
    void listScopeIsEmptyWithoutMembershipAndForbiddenWithoutAProfile() throws Exception {
        createProject(UUID.randomUUID());

        JsonNode empty = expect(200, perform(get("/api/v1/projects"), as(UUID.randomUUID(), READ)));
        assertThat(empty.get("items")).isEmpty();
        assertThat(empty.get("page").get("total").asLong()).isZero();

        expect(403, perform(get("/api/v1/projects"), as(null, READ)));
    }

    @Test
    void statusAndTextFiltersWorkAloneAndCombinedInBothScopes() throws Exception {
        UUID member = UUID.randomUUID();
        String tag = UUID.randomUUID().toString().substring(0, 8);
        UUID rocket = createProject(member, "ENG-" + tag, "Rocket " + tag);
        UUID garden = createProject(member, "OPS-" + tag, "Garden " + tag);
        UUID outside = createProject(UUID.randomUUID(), "EXT-" + tag, "Rocket outside " + tag);
        expect(200, send(patch("/api/v1/projects/" + garden), admin(), body("status", "INACTIVE")));

        // Unrestricted (project.manage) search.
        assertThat(listIds("/api/v1/projects?query=" + tag, admin())).containsExactlyInAnyOrder(rocket, garden, outside);
        assertThat(listIds("/api/v1/projects?query=ROCKET " + tag.toUpperCase(), admin())).containsExactly(rocket);
        assertThat(listIds("/api/v1/projects?query=eng-" + tag, admin())).containsExactly(rocket);
        assertThat(listIds("/api/v1/projects?query=" + tag + "&status=INACTIVE", admin())).containsExactly(garden);
        assertThat(listIds("/api/v1/projects?status=INACTIVE&size=200", admin())).contains(garden).doesNotContain(rocket);
        assertThat(listIds("/api/v1/projects?query=nothing-" + tag, admin())).isEmpty();

        // Membership-scoped search never widens beyond the caller's projects.
        assertThat(listIds("/api/v1/projects?query=" + tag, as(member, READ))).containsExactlyInAnyOrder(rocket, garden);
        assertThat(listIds("/api/v1/projects?status=ACTIVE", as(member, READ))).containsExactly(rocket);
        assertThat(listIds("/api/v1/projects?status=INACTIVE", as(member, READ))).containsExactly(garden);
        assertThat(listIds("/api/v1/projects?query=rocket&status=ACTIVE", as(member, READ))).containsExactly(rocket);
        assertThat(listIds("/api/v1/projects?query=EXT-" + tag, as(member, READ))).isEmpty();
    }

    @Test
    void pagingIsBoundedAndSortable() throws Exception {
        UUID member = UUID.randomUUID();
        UUID a = createProject(member, uniqueCode(), "A");
        UUID b = createProject(member, uniqueCode(), "B");
        UUID c = createProject(member, uniqueCode(), "C");

        JsonNode second = expect(200, perform(get("/api/v1/projects?size=2&page=1"), as(member, READ)));
        assertThat(second.get("items")).hasSize(1);
        assertThat(id(second.get("items").get(0))).isEqualTo(c);
        assertThat(second.get("page").get("number").asInt()).isEqualTo(1);
        assertThat(second.get("page").get("size").asInt()).isEqualTo(2);
        assertThat(second.get("page").get("total").asLong()).isEqualTo(3);

        assertThat(listIds("/api/v1/projects", as(member, READ))).containsExactly(a, b, c);
        assertThat(listIds("/api/v1/projects?sort=createdAt,desc", as(member, READ))).containsExactly(c, b, a);
        assertThat(listIds("/api/v1/projects?size=0&page=-4", as(member, READ))).containsExactly(a);
        assertThat(expect(200, perform(get("/api/v1/projects?size=5000"), as(member, READ))).get("page").get("size").asInt())
                .isEqualTo(200);
        assertThat(listIds("/api/v1/projects?page=50", as(member, READ))).isEmpty();
    }

    @Test
    void anAbsurdPageNumberReturnsAnEmptyPageInsteadOfFailing() throws Exception {
        UUID member = UUID.randomUUID();
        createProject(member);

        assertThat(listIds("/api/v1/projects?page=2147483647&size=200", as(member, READ))).isEmpty();
    }

    @Test
    void unsupportedSortPropertyAndBadFilterValuesAreValidationErrors() throws Exception {
        UUID member = UUID.randomUUID();
        createProject(member);

        expect(400, perform(get("/api/v1/projects?sort=doesNotExist"), as(member, READ)));
        expect(400, perform(get("/api/v1/projects?sort=doesNotExist,desc"), admin()));
        expect(400, perform(get("/api/v1/projects?status=ARCHIVED"), admin()));
        expect(400, perform(get("/api/v1/projects?page=abc"), admin()));
        for (String property : List.of("id", "code", "name", "ownerRef", "status", "createdAt", "updatedAt")) {
            expect(200, perform(get("/api/v1/projects?sort=" + property), as(member, READ)));
        }
    }

    // ---------------------------------------------------------------- update and lifecycle

    @Test
    void renameAndStatusChangesArePersistedAndAnnounced() throws Exception {
        UUID projectId = createProject(UUID.randomUUID());
        String url = "/api/v1/projects/" + projectId;

        JsonNode renamed = expect(200, send(patch(url), admin(), body("name", "Renamed")));
        assertThat(renamed.get("name").asText()).isEqualTo("Renamed");
        assertThat(renamed.get("status").asText()).isEqualTo("ACTIVE");

        assertThat(expect(200, send(patch(url), admin(), body("status", "INACTIVE"))).get("status").asText())
                .isEqualTo("INACTIVE");
        JsonNode both = expect(200, send(patch(url), admin(), body("name", "Reopened", "status", "ACTIVE")));
        assertThat(both.get("status").asText()).isEqualTo("ACTIVE");

        JsonNode stored = expect(200, perform(get(url), admin()));
        assertThat(stored.get("name").asText()).isEqualTo("Reopened");
        assertThat(jdbc.queryForObject("select updated_by from projects where id = ?", String.class, projectId)).isEqualTo(SUBJECT);
        assertThat(jdbc.queryForObject("select version from projects where id = ?", Long.class, projectId)).isEqualTo(3L);

        assertThat(eventTypes(projectId)).containsExactly(
                "project.created.v1", "project.updated.v1", "project.updated.v1", "project.updated.v1");
        assertThat(payload(events(projectId).get(1)).get("changedFields").toString()).isEqualTo("[\"name\"]");
        assertThat(payload(events(projectId).get(2)).get("changedFields").toString()).isEqualTo("[\"status\"]");
        assertThat(payload(events(projectId).get(3)).get("changedFields").toString()).isEqualTo("[\"name\",\"status\"]");
    }

    @Test
    void anUpdateThatChangesNothingWritesNothing() throws Exception {
        UUID projectId = createProject(UUID.randomUUID(), uniqueCode(), "Stable");
        String url = "/api/v1/projects/" + projectId;

        expect(200, send(patch(url), admin(), "{}"));
        expect(200, send(patch(url), admin(), body("name", "Stable", "status", "ACTIVE")));

        assertThat(eventTypes(projectId)).containsExactly("project.created.v1");
        assertThat(jdbc.queryForObject("select version from projects where id = ?", Long.class, projectId)).isZero();
    }

    @Test
    void codeAndOwnerCannotBeChanged() throws Exception {
        UUID owner = UUID.randomUUID();
        String code = uniqueCode();
        UUID projectId = createProject(owner, code, "Fixed");

        JsonNode after = expect(200, send(patch("/api/v1/projects/" + projectId), admin(),
                body("code", uniqueCode(), "ownerRef", UUID.randomUUID())));

        assertThat(after.get("code").asText()).isEqualTo(code);
        assertThat(after.get("ownerRef").asText()).isEqualTo(owner.toString());
    }

    @Test
    void updateValidatesStatusAndNameLength() throws Exception {
        UUID projectId = createProject(UUID.randomUUID(), uniqueCode(), "Valid");
        String url = "/api/v1/projects/" + projectId;

        expect(400, send(patch(url), admin(), body("status", "ARCHIVED")));
        expect(400, send(patch(url), admin(), body("name", "n".repeat(161))));
        expect(400, send(patch(url), admin(), "{not json"));
        expect(404, send(patch("/api/v1/projects/" + UUID.randomUUID()), admin(), body("name", "Ghost")));
        expect(400, send(patch("/api/v1/projects/not-a-uuid"), admin(), body("name", "Ghost")));

        assertThat(eventTypes(projectId)).containsExactly("project.created.v1");
    }

    @Test
    void updateCannotBlankTheProjectName() throws Exception {
        UUID projectId = createProject(UUID.randomUUID(), uniqueCode(), "Keep me");
        String url = "/api/v1/projects/" + projectId;

        for (String blank : List.of("", "   ", "\t\n")) {
            expect(400, send(patch(url), admin(), body("name", blank)));
        }

        assertThat(expect(200, perform(get(url), admin())).get("name").asText()).isEqualTo("Keep me");
    }

    @Test
    void aConcurrentProjectUpdateIsReportedAsAConflict() throws Exception {
        UUID projectId = createProject(UUID.randomUUID(), uniqueCode(), "Contended");
        modifyConcurrently("projects", projectId);

        expect(409, send(patch("/api/v1/projects/" + projectId), admin(), body("name", "Mine")));

        assertThat(jdbc.queryForObject("select name from projects where id = ?", String.class, projectId)).isEqualTo("Contended");
        assertThat(eventTypes(projectId)).containsExactly("project.created.v1");
    }

    @Test
    void thereIsNoProjectDeletionEndpoint() throws Exception {
        UUID projectId = createProject(UUID.randomUUID());

        expect(403, perform(delete("/api/v1/projects/" + projectId), caller(MANAGE, READ, TASK_SELF, TASK_TEAM)));

        assertThat(projectRepository.existsById(projectId)).isTrue();
    }
}
