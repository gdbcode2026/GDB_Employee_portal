package com.growdigitalbridge.project;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Assigning employees to projects: membership listing, roles, removal, reactivation. */
class ProjectMembershipApiIntegrationTest extends AbstractProjectApiTest {

    private String members(UUID projectId) {
        return "/api/v1/projects/" + projectId + "/members";
    }

    private List<UUID> memberEmployees(UUID projectId) throws Exception {
        List<UUID> employees = new ArrayList<>();
        expect(200, perform(get(members(projectId)), admin()))
                .forEach(member -> employees.add(UUID.fromString(member.get("employeeRef").asText())));
        return employees;
    }

    @Test
    void addingAnEmployeeDefaultsToMemberRoleAndAnnouncesIt() throws Exception {
        UUID projectId = createProject(UUID.randomUUID());
        UUID employee = UUID.randomUUID();

        MvcResult result = send(post(members(projectId)), admin(), body("employeeRef", employee));
        JsonNode membership = expect(201, result);

        assertThat(result.getResponse().getHeader("Location")).isEqualTo(members(projectId) + "/" + id(membership));
        assertThat(membership.get("projectId").asText()).isEqualTo(projectId.toString());
        assertThat(membership.get("employeeRef").asText()).isEqualTo(employee.toString());
        assertThat(membership.get("role").asText()).isEqualTo("MEMBER");
        assertThat(membership.get("status").asText()).isEqualTo("ACTIVE");
        assertThat(eventTypes(projectId)).containsExactly("project.created.v1", "project.member-added.v1");
        assertThat(payload(events(projectId).get(1)).get("employeeId").asText()).isEqualTo(employee.toString());
        assertThat(payload(events(projectId).get(1)).get("role").asText()).isEqualTo("MEMBER");
    }

    @Test
    void aLeadCanBeAddedAndRolesCanBeChanged() throws Exception {
        UUID projectId = createProject(UUID.randomUUID());
        JsonNode lead = expect(201, send(post(members(projectId)), admin(),
                body("employeeRef", UUID.randomUUID(), "role", "LEAD")));
        assertThat(lead.get("role").asText()).isEqualTo("LEAD");

        JsonNode demoted = expect(200, updateMember(projectId, id(lead), body("role", "MEMBER")));

        assertThat(demoted.get("role").asText()).isEqualTo("MEMBER");
        assertThat(demoted.get("status").asText()).isEqualTo("ACTIVE");
    }

    @Test
    void anActiveMemberCannotBeAddedTwice() throws Exception {
        UUID projectId = createProject(UUID.randomUUID());
        UUID employee = UUID.randomUUID();
        addMember(projectId, employee);
        long events = outboxRepository.count();

        expect(409, send(post(members(projectId)), admin(), body("employeeRef", employee, "role", "LEAD")));

        assertThat(membershipRepository.findByProjectId(projectId)).hasSize(2);
        assertThat(outboxRepository.count()).isEqualTo(events);
    }

    @Test
    void membershipRequestsAreValidated() throws Exception {
        UUID projectId = createProject(UUID.randomUUID());
        UUID membershipId = addMember(projectId, UUID.randomUUID());

        expect(400, send(post(members(projectId)), admin(), "{}"));
        expect(400, send(post(members(projectId)), admin(), body("employeeRef", "not-a-uuid")));
        expect(400, send(post(members(projectId)), admin(), body("employeeRef", UUID.randomUUID(), "role", "OWNER")));
        expect(400, updateMember(projectId, membershipId, body("status", "PAUSED")));
        expect(422, updateMember(projectId, membershipId, "{}"));

        assertThat(membershipRepository.findByProjectId(projectId)).hasSize(2);
    }

    @Test
    void unknownProjectsAndForeignMembershipIdsAreNotFound() throws Exception {
        UUID projectId = createProject(UUID.randomUUID());
        UUID otherProject = createProject(UUID.randomUUID());
        UUID foreignMembership = addMember(otherProject, UUID.randomUUID());
        UUID unknown = UUID.randomUUID();

        expect(404, perform(get(members(unknown)), admin()));
        expect(404, send(post(members(unknown)), admin(), body("employeeRef", UUID.randomUUID())));
        expect(404, updateMember(unknown, foreignMembership, body("status", "REMOVED")));
        expect(404, updateMember(projectId, UUID.randomUUID(), body("status", "REMOVED")));
        // A membership of another project cannot be changed through this project's URL.
        expect(404, updateMember(projectId, foreignMembership, body("status", "REMOVED")));

        assertThat(membershipRepository.findById(foreignMembership).orElseThrow().getStatus().name()).isEqualTo("ACTIVE");
    }

    @Test
    void membersOfAProjectCanListItsTeam() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        UUID projectId = createProject(owner);
        addMember(projectId, member);

        assertThat(expect(200, perform(get(members(projectId)), as(member, READ)))).hasSize(2);
        assertThat(expect(200, perform(get(members(projectId)), as(owner, READ)))).hasSize(2);
        assertThat(expect(200, perform(get(members(projectId)), as(UUID.randomUUID(), MANAGE)))).hasSize(2);
    }

    @Test
    void outsidersCannotListAProjectsTeam() throws Exception {
        UUID member = UUID.randomUUID();
        UUID projectId = createProject(UUID.randomUUID());
        UUID membershipId = addMember(projectId, member);

        // Same response as for a project that does not exist.
        expect(404, perform(get(members(projectId)), as(UUID.randomUUID(), READ)));
        expect(404, perform(get(members(projectId)), as(null, READ)));
        expect(404, perform(get(members(UUID.randomUUID())), as(member, READ)));

        // Access ends with the membership.
        expect(200, updateMember(projectId, membershipId, body("status", "REMOVED")));
        expect(404, perform(get(members(projectId)), as(member, READ)));
    }

    @Test
    void removalHidesTheMemberButKeepsTheRowForAudit() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID employee = UUID.randomUUID();
        UUID projectId = createProject(owner);
        UUID membershipId = addMember(projectId, employee);

        assertThat(expect(200, updateMember(projectId, membershipId, body("status", "REMOVED"))).get("status").asText())
                .isEqualTo("REMOVED");
        // Repeating the removal changes nothing and is not announced again.
        expect(200, updateMember(projectId, membershipId, body("status", "REMOVED")));

        assertThat(memberEmployees(projectId)).containsExactly(owner);
        assertThat(membershipRepository.findById(membershipId)).isPresent();
        assertThat(jdbc.queryForObject("select updated_by from project_memberships where id = ?", String.class, membershipId))
                .isEqualTo(SUBJECT);
        assertThat(eventTypes(projectId)).containsExactly(
                "project.created.v1", "project.member-added.v1", "project.member-removed.v1");
    }

    @Test
    void aRemovedMemberIsReactivatedOnTheSameRowByEitherRoute() throws Exception {
        UUID employee = UUID.randomUUID();
        UUID projectId = createProject(UUID.randomUUID());
        UUID membershipId = addMember(projectId, employee);

        // Via PATCH, keeping the previous role.
        expect(200, updateMember(projectId, membershipId, body("status", "REMOVED")));
        JsonNode viaPatch = expect(200, updateMember(projectId, membershipId, body("status", "ACTIVE")));
        assertThat(viaPatch.get("status").asText()).isEqualTo("ACTIVE");
        assertThat(viaPatch.get("role").asText()).isEqualTo("MEMBER");

        // Via POST, with a new role.
        expect(200, updateMember(projectId, membershipId, body("status", "REMOVED")));
        JsonNode viaPost = expect(201, send(post(members(projectId)), admin(), body("employeeRef", employee, "role", "LEAD")));
        assertThat(id(viaPost)).isEqualTo(membershipId);
        assertThat(viaPost.get("role").asText()).isEqualTo("LEAD");

        assertThat(membershipRepository.findByProjectId(projectId)).hasSize(2);
        assertThat(eventTypes(projectId)).filteredOn(type -> !type.equals("project.member-role-changed.v1"))
                .containsExactly("project.created.v1", "project.member-added.v1", "project.member-removed.v1",
                        "project.member-added.v1", "project.member-removed.v1", "project.member-added.v1");
        // Only the last return changed the role.
        assertThat(eventTypes(projectId)).filteredOn("project.member-role-changed.v1"::equals).hasSize(1);
    }

    @Test
    void aConcurrentMembershipChangeIsReportedAsAConflict() throws Exception {
        UUID projectId = createProject(UUID.randomUUID());
        UUID membershipId = addMember(projectId, UUID.randomUUID());
        modifyConcurrently("project_memberships", membershipId);

        expect(409, updateMember(projectId, membershipId, body("status", "REMOVED")));

        assertThat(membershipRepository.findById(membershipId).orElseThrow().getStatus().name()).isEqualTo("ACTIVE");
        assertThat(eventTypes(projectId)).doesNotContain("project.member-removed.v1");
    }
}
