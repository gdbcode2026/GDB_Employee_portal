package com.growdigitalbridge.project;

import com.fasterxml.jackson.databind.JsonNode;
import com.growdigitalbridge.project.domain.MembershipRole;
import com.growdigitalbridge.project.domain.MembershipStatus;
import com.growdigitalbridge.project.domain.OutboxEvent;
import com.growdigitalbridge.project.domain.Project;
import com.growdigitalbridge.project.domain.ProjectMembership;
import com.growdigitalbridge.project.domain.Task;
import com.growdigitalbridge.project.domain.TaskPriority;
import com.growdigitalbridge.project.domain.TaskStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The eight approved Project Management business rules, through the real security chain,
 * services, transactions and PostgreSQL.
 */
class ProjectBusinessRulesIntegrationTest extends AbstractProjectApiTest {

    private static final String ROLE_CHANGED = "project.member-role-changed.v1";

    private static String projectUrl(UUID projectId) {
        return "/api/v1/projects/" + projectId;
    }

    private static String members(UUID projectId) {
        return projectUrl(projectId) + "/members";
    }

    private static String tasks(UUID projectId) {
        return projectUrl(projectId) + "/tasks";
    }

    private static String taskUrl(UUID taskId) {
        return "/api/v1/tasks/" + taskId;
    }

    private ProjectMembership membership(UUID projectId, UUID employee) {
        return membershipRepository.findByProjectIdAndEmployeeRef(projectId, employee).orElseThrow();
    }

    private UUID membershipId(UUID projectId, UUID employee) {
        return membership(projectId, employee).getId();
    }

    private Task stored(UUID taskId) {
        return taskRepository.findById(taskId).orElseThrow();
    }

    private void deactivate(UUID projectId) throws Exception {
        expect(200, send(patch(projectUrl(projectId)), admin(), body("status", "INACTIVE")));
    }

    private void removeMember(UUID projectId, UUID employee) throws Exception {
        expect(200, updateMember(projectId, membershipId(projectId, employee), body("status", "REMOVED")));
    }

    private MvcResult createTaskAs(UUID projectId, RequestPostProcessor who, UUID assignee) throws Exception {
        return send(post(tasks(projectId)), who, body("title", "task", "assigneeRef", assignee));
    }

    private MvcResult patchTask(UUID taskId, RequestPostProcessor who, String json) throws Exception {
        return send(patch(taskUrl(taskId)), who, json);
    }

    private List<OutboxEvent> roleChanges(UUID projectId) {
        return events(projectId).stream().filter(event -> event.getEventType().equals(ROLE_CHANGED)).toList();
    }

    /**
     * A project with a member lead, two of the lead's reports and one member outside the lead's
     * team. As with Organization Service, a manager's scope never contains the manager.
     */
    private Team team() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID lead = UUID.randomUUID();
        UUID report = UUID.randomUUID();
        UUID secondReport = UUID.randomUUID();
        UUID outsider = UUID.randomUUID();
        UUID project = createProject(owner);
        addMember(project, lead);
        addMember(project, report);
        addMember(project, secondReport);
        addMember(project, outsider);
        when(organizationClient.resolveTeamScope(lead)).thenReturn(Set.of(report, secondReport));
        return new Team(project, owner, lead, report, secondReport, outsider);
    }

    private record Team(UUID project, UUID owner, UUID lead, UUID report, UUID secondReport, UUID outsider) { }

    /** A lead by reporting line only: has {@code reports}, and was never added to any project. */
    private UUID leadWhoNeverJoined(UUID... reports) {
        UUID lead = UUID.randomUUID();
        when(organizationClient.resolveTeamScope(lead)).thenReturn(Set.of(reports));
        return lead;
    }

    // ================================================================ Rule 1: inactive projects

    @Test
    void rule1_anInactiveProjectRefusesAddingReactivatingAndChangingRoles() throws Exception {
        UUID active = UUID.randomUUID();
        UUID removed = UUID.randomUUID();
        UUID project = createProject(UUID.randomUUID());
        UUID activeMembership = addMember(project, active);
        UUID removedMembership = addMember(project, removed);
        removeMember(project, removed);
        deactivate(project);
        List<String> events = eventTypes(project);

        expect(422, send(post(members(project)), admin(), body("employeeRef", UUID.randomUUID())));
        expect(422, updateMember(project, removedMembership, body("status", "ACTIVE")));
        expect(422, updateMember(project, removedMembership, body("status", "ACTIVE", "role", "LEAD")));
        expect(422, send(post(members(project)), admin(), body("employeeRef", removed)));
        expect(422, updateMember(project, activeMembership, body("role", "LEAD")));

        assertThat(membershipRepository.findByProjectId(project)).hasSize(3);
        assertThat(membership(project, removed).getStatus()).isEqualTo(MembershipStatus.REMOVED);
        assertThat(membership(project, active).getRole()).isEqualTo(MembershipRole.MEMBER);
        assertThat(eventTypes(project)).isEqualTo(events);
    }

    @Test
    void rule1_anInactiveProjectRefusesNewTasksAndReassignment() throws Exception {
        Team team = team();
        UUID taskId = createTask(team.project(), team.report(), "existing");
        deactivate(team.project());
        long count = taskRepository.count();

        expect(422, createTaskAs(team.project(), admin(), team.report()));
        expect(422, createTaskAs(team.project(), admin(), null));
        expect(422, createTaskAs(team.project(), as(team.lead(), TASK_TEAM), team.report()));
        // Access is checked first, so a non-member learns nothing about the project.
        expect(404, createTaskAs(team.project(), as(UUID.randomUUID(), TASK_TEAM), team.report()));
        expect(422, patchTask(taskId, admin(), body("assigneeRef", team.outsider())));
        expect(422, patchTask(taskId, as(team.lead(), TASK_TEAM), body("assigneeRef", team.secondReport(), "status", "DONE")));

        assertThat(taskRepository.count()).isEqualTo(count);
        assertThat(stored(taskId).getAssigneeRef()).isEqualTo(team.report());
        assertThat(stored(taskId).getStatus()).isEqualTo(TaskStatus.TODO);
        assertThat(eventTypes(taskId)).containsExactly("task.created.v1");
    }

    @Test
    void rule1_anInactiveProjectStillAllowsReadingProgressAndRemoval() throws Exception {
        Team team = team();
        UUID taskId = createTask(team.project(), team.report(), "existing");
        deactivate(team.project());

        expect(200, perform(get(projectUrl(team.project())), as(team.report(), READ)));
        expect(200, perform(get(members(team.project())), as(team.report(), READ)));
        assertThat(listIds(tasks(team.project()), as(team.report(), TASK_SELF))).containsExactly(taskId);
        assertThat(listIds("/api/v1/tasks/me", as(team.report(), TASK_SELF))).containsExactly(taskId);

        expect(200, patchTask(taskId, as(team.report(), TASK_SELF), body("status", "IN_PROGRESS")));
        expect(200, patchTask(taskId, as(team.lead(), TASK_TEAM), body("priority", "HIGH")));
        expect(200, patchTask(taskId, admin(), body("status", "DONE", "priority", "LOW")));
        // Naming the current assignee is not a reassignment; other task details are not restricted by this rule.
        expect(200, patchTask(taskId, as(team.lead(), TASK_TEAM), body("assigneeRef", team.report(), "title", "retitled")));
        // Re-sending a member's current role changes nothing.
        expect(200, updateMember(team.project(), membershipId(team.project(), team.outsider()), body("role", "MEMBER")));

        removeMember(team.project(), team.outsider());
        removeMember(team.project(), team.outsider());

        assertThat(membership(team.project(), team.outsider()).getStatus()).isEqualTo(MembershipStatus.REMOVED);
        assertThat(eventTypes(team.project())).filteredOn("project.member-removed.v1"::equals).hasSize(1);
    }

    @Test
    void rule1_aManagerCanRenameAndReactivateAfterWhichWorkIsAcceptedAgain() throws Exception {
        UUID member = UUID.randomUUID();
        UUID project = createProject(UUID.randomUUID());
        UUID memberId = addMember(project, member);
        deactivate(project);

        expect(200, send(patch(projectUrl(project)), admin(), body("name", "Renamed while inactive")));
        assertThat(expect(200, send(patch(projectUrl(project)), admin(), body("status", "ACTIVE"))).get("status").asText())
                .isEqualTo("ACTIVE");

        addMember(project, UUID.randomUUID());
        expect(200, updateMember(project, memberId, body("role", "LEAD")));
        UUID taskId = createTask(project, member, "after reactivation");
        expect(200, patchTask(taskId, admin(), body("assigneeRef", null, "status", "DONE")));
    }

    // ================================================================ Rule 2: removed members

    @Test
    void rule2_aRemovedMemberNoLongerSeesOrUpdatesTheirTasksButStaysAssigned() throws Exception {
        Team team = team();
        UUID otherProject = createProject(UUID.randomUUID());
        addMember(otherProject, team.report());
        UUID lost = createTask(team.project(), team.report(), "in the project left");
        UUID kept = createTask(otherProject, team.report(), "in another project");
        removeMember(team.project(), team.report());

        assertThat(listIds("/api/v1/tasks/me", as(team.report(), TASK_SELF))).containsExactly(kept);
        expect(404, patchTask(lost, as(team.report(), TASK_SELF), body("status", "DONE")));
        expect(404, patchTask(lost, as(team.report(), TASK_SELF), body("priority", "HIGH")));
        expect(404, patchTask(lost, as(team.report(), TASK_SELF, TASK_TEAM), body("status", "DONE")));
        expect(404, perform(get(tasks(team.project())), as(team.report(), TASK_SELF)));

        assertThat(stored(lost).getAssigneeRef()).isEqualTo(team.report());
        assertThat(stored(lost).getStatus()).isEqualTo(TaskStatus.TODO);
        assertThat(eventTypes(lost)).containsExactly("task.created.v1");

        // Rejoining restores access to the untouched assignment.
        expect(200, updateMember(team.project(), membershipId(team.project(), team.report()), body("status", "ACTIVE")));
        assertThat(listIds("/api/v1/tasks/me", as(team.report(), TASK_SELF))).containsExactlyInAnyOrder(lost, kept);
        expect(200, patchTask(lost, as(team.report(), TASK_SELF), body("status", "DONE")));
    }

    @Test
    void rule2_aManagerOrReportingLineLeadCanStillReassignARemovedMembersTask() throws Exception {
        Team team = team();
        UUID first = createTask(team.project(), team.report(), "one");
        UUID second = createTask(team.project(), team.report(), "two");
        UUID third = createTask(team.project(), team.report(), "three");
        UUID fourth = createTask(team.project(), team.report(), "four");
        UUID byLine = leadWhoNeverJoined(team.report(), team.secondReport());
        removeMember(team.project(), team.report());

        assertThat(listIds("/api/v1/tasks", as(team.lead(), TASK_TEAM))).contains(first, second, third, fourth);
        expect(200, patchTask(first, as(team.lead(), TASK_TEAM), body("assigneeRef", team.secondReport())));
        expect(200, patchTask(second, as(team.lead(), TASK_TEAM), body("assigneeRef", team.lead())));
        expect(200, patchTask(third, as(byLine, TASK_TEAM), body("assigneeRef", team.secondReport())));
        expect(200, patchTask(fourth, admin(), body("assigneeRef", team.outsider())));
        // Nobody can hand work back to the person who left.
        expect(422, patchTask(first, admin(), body("assigneeRef", team.report())));

        assertThat(stored(second).getAssigneeRef()).isEqualTo(team.lead());
        assertThat(eventTypes(first)).containsExactly("task.created.v1", "task.assigned.v1");
    }

    @Test
    void rule2_aRemovedTeamLeadLosesTaskAccessInThatProjectOnly() throws Exception {
        Team team = team();
        UUID otherProject = createProject(UUID.randomUUID());
        addMember(otherProject, team.lead());
        addMember(otherProject, team.report());
        UUID reportsThere = createTask(team.project(), team.report(), "report, project left");
        UUID ownThere = createTask(team.project(), team.lead(), "own, project left");
        UUID unassignedThere = createTask(team.project(), null, "unassigned, project left");
        UUID reportsElsewhere = createTask(otherProject, team.report(), "report, still a member");
        removeMember(team.project(), team.lead());

        assertThat(listIds("/api/v1/tasks", as(team.lead(), TASK_TEAM, TASK_SELF))).containsExactly(reportsElsewhere);
        assertThat(listIds("/api/v1/tasks?assigneeId=" + team.report(), as(team.lead(), TASK_TEAM)))
                .containsExactly(reportsElsewhere);
        assertThat(listIds("/api/v1/tasks/me", as(team.lead(), TASK_SELF))).isEmpty();
        for (UUID hidden : List.of(reportsThere, ownThere, unassignedThere)) {
            expect(404, patchTask(hidden, as(team.lead(), TASK_TEAM, TASK_SELF), body("status", "DONE")));
            assertThat(stored(hidden).getStatus()).isEqualTo(TaskStatus.TODO);
        }
        expect(200, patchTask(reportsElsewhere, as(team.lead(), TASK_TEAM), body("title", "still mine to manage")));
        expect(200, patchTask(reportsThere, admin(), body("status", "DONE")));
    }

    @Test
    void rule2_aLeadWhoNeverJoinedKeepsReportingLineAccessToReportsTasks() throws Exception {
        Team team = team();
        UUID reports = createTask(team.project(), team.report(), "report's");
        UUID unassigned = createTask(team.project(), null, "unassigned");
        UUID outsiders = createTask(team.project(), team.outsider(), "outsider's");
        UUID byLine = leadWhoNeverJoined(team.report());

        assertThat(listIds("/api/v1/tasks", as(byLine, TASK_TEAM))).containsExactly(reports);
        expect(200, patchTask(reports, as(byLine, TASK_TEAM), body("title", "edited by reporting line")));
        // Reporting line alone gives none of a member's privileges.
        expect(404, patchTask(unassigned, as(byLine, TASK_TEAM), body("status", "DONE")));
        expect(404, patchTask(outsiders, as(byLine, TASK_TEAM), body("status", "DONE")));
        expect(404, createTaskAs(team.project(), as(byLine, TASK_TEAM), team.report()));
        expect(404, perform(get(tasks(team.project())), as(byLine, TASK_TEAM)));
    }

    // ================================================================ Rule 3: team-lead permissions

    @Test
    void rule3_aTeamLeadAssignsNewTasksOnlyToThemselfOrTheirReports() throws Exception {
        Team team = team();
        UUID reportOutsideProject = UUID.randomUUID();
        when(organizationClient.resolveTeamScope(team.lead()))
                .thenReturn(Set.of(team.report(), team.secondReport(), reportOutsideProject));
        long count = taskRepository.count();
        long events = outboxRepository.count();

        expect(422, createTaskAs(team.project(), as(team.lead(), TASK_TEAM), team.outsider()));
        expect(422, createTaskAs(team.project(), as(team.lead(), TASK_TEAM), team.owner()));
        // Being a report is not enough: the assignee must also be an active member.
        expect(422, createTaskAs(team.project(), as(team.lead(), TASK_TEAM), reportOutsideProject));
        assertThat(taskRepository.count()).isEqualTo(count);
        assertThat(outboxRepository.count()).isEqualTo(events);

        for (UUID assignee : List.of(team.lead(), team.report(), team.secondReport())) {
            expect(201, createTaskAs(team.project(), as(team.lead(), TASK_TEAM), assignee));
        }
        expect(201, createTaskAs(team.project(), as(team.lead(), TASK_TEAM), null));
        assertThat(taskRepository.count()).isEqualTo(count + 4);
    }

    @Test
    void rule3_aTeamLeadReassignsOnlyToThemselfOrTheirReports() throws Exception {
        Team team = team();
        UUID taskId = createTask(team.project(), team.report(), "Original");

        expect(422, patchTask(taskId, as(team.lead(), TASK_TEAM), body("assigneeRef", team.outsider(), "title", "Changed")));
        expect(422, patchTask(taskId, as(team.lead(), TASK_TEAM), body("assigneeRef", team.owner())));
        assertThat(stored(taskId).getAssigneeRef()).isEqualTo(team.report());
        assertThat(stored(taskId).getTitle()).isEqualTo("Original");
        assertThat(eventTypes(taskId)).containsExactly("task.created.v1");

        expect(200, patchTask(taskId, as(team.lead(), TASK_TEAM), body("assigneeRef", team.lead())));
        expect(200, patchTask(taskId, as(team.lead(), TASK_TEAM), body("assigneeRef", team.secondReport())));
        assertThat(stored(taskId).getAssigneeRef()).isEqualTo(team.secondReport());
    }

    @Test
    void rule3_aMemberTeamLeadFullyManagesOwnAndUnassignedTasks() throws Exception {
        Team team = team();
        UUID own = createTask(team.project(), team.lead(), "own");
        UUID open = createTask(team.project(), null, "open");
        UUID elsewhere = createTask(createProject(UUID.randomUUID()), null, "open in a project the lead is not in");

        assertThat(listIds("/api/v1/tasks", as(team.lead(), TASK_TEAM))).containsExactly(own, open);
        assertThat(listIds(tasks(team.project()), as(team.lead(), TASK_TEAM))).containsExactly(own, open);

        JsonNode updated = expect(200, patchTask(own, as(team.lead(), TASK_TEAM), body("title", "renamed",
                "description", "details", "dueDate", "2027-07-01", "priority", "HIGH", "status", "IN_PROGRESS")));
        assertThat(updated.get("title").asText()).isEqualTo("renamed");
        expect(200, patchTask(open, as(team.lead(), TASK_TEAM), body("title", "triaged")));
        expect(200, patchTask(open, as(team.lead(), TASK_TEAM), body("assigneeRef", team.report())));
        expect(404, patchTask(elsewhere, as(team.lead(), TASK_TEAM), body("status", "DONE")));
    }

    @Test
    void rule3_selfAuthorityAloneStaysLimitedToStatusAndPriority() throws Exception {
        Team team = team();
        UUID own = createTask(team.project(), team.outsider(), "own");
        UUID open = createTask(team.project(), null, "open");

        assertThat(listIds(tasks(team.project()), as(team.outsider(), TASK_SELF))).containsExactly(own);
        expect(200, patchTask(own, as(team.outsider(), TASK_SELF), body("status", "DONE", "priority", "LOW")));
        expect(403, patchTask(own, as(team.outsider(), TASK_SELF), body("title", "renamed")));
        expect(404, patchTask(open, as(team.outsider(), TASK_SELF), body("status", "DONE")));
    }

    @Test
    void rule3_theProjectLeadRoleStillGrantsNoTaskPermission() throws Exception {
        UUID projectLead = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        UUID project = createProject(projectLead);
        addMember(project, member);
        UUID taskId = createTask(project, member, "member's task");
        UUID open = createTask(project, null, "open");
        assertThat(membership(project, projectLead).getRole()).isEqualTo(MembershipRole.LEAD);

        expect(404, patchTask(taskId, as(projectLead, READ, TASK_SELF), body("priority", "HIGH")));
        expect(404, patchTask(open, as(projectLead, READ, TASK_SELF), body("priority", "HIGH")));
        expect(403, send(post(tasks(project)), as(projectLead, READ, TASK_SELF), body("title", "lead task")));
        assertThat(listIds(tasks(project), as(projectLead, TASK_SELF))).isEmpty();
    }

    @Test
    void rule3_managersMayStillAssignAnyActiveMemberWithoutBelongingToTheProject() throws Exception {
        Team team = team();
        UUID manager = UUID.randomUUID();

        UUID taskId = id(expect(201, createTaskAs(team.project(), as(manager, MANAGE, TASK_TEAM), team.outsider())));
        expect(200, patchTask(taskId, as(manager, MANAGE, TASK_TEAM), body("assigneeRef", team.owner(), "title", "moved")));
        UUID open = createTask(team.project(), null, "open");
        expect(200, patchTask(open, as(manager, MANAGE), body("assigneeRef", team.lead())));
        expect(422, patchTask(open, as(manager, MANAGE), body("assigneeRef", UUID.randomUUID())));
        assertThat(listIds("/api/v1/tasks?size=200&sort=createdAt,desc", as(manager, MANAGE))).contains(taskId, open);
    }

    // ================================================================ Rule 4: project owner

    @Test
    void rule4_theOwnerCannotBeRemoved() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID project = createProject(owner);
        addMember(project, UUID.randomUUID());
        UUID ownerMembership = membershipId(project, owner);

        JsonNode problem = expect(422, updateMember(project, ownerMembership, body("status", "REMOVED")));
        assertThat(problem.get("detail").asText()).contains("owner");
        deactivate(project);
        expect(422, updateMember(project, ownerMembership, body("status", "REMOVED")));

        assertThat(membership(project, owner).getStatus()).isEqualTo(MembershipStatus.ACTIVE);
        assertThat(membership(project, owner).getRole()).isEqualTo(MembershipRole.LEAD);
        expect(200, perform(get(projectUrl(project)), as(owner, READ)));
        assertThat(eventTypes(project)).doesNotContain("project.member-removed.v1");
    }

    @Test
    void rule4_theOwnerCannotBeDemotedWhileOtherLeadsCan() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID otherLead = UUID.randomUUID();
        UUID project = createProject(owner);
        UUID otherMembership = addMember(project, otherLead);
        UUID ownerMembership = membershipId(project, owner);
        expect(200, updateMember(project, otherMembership, body("role", "LEAD")));

        expect(422, updateMember(project, ownerMembership, body("role", "MEMBER")));
        expect(422, updateMember(project, ownerMembership, body("status", "ACTIVE", "role", "MEMBER")));
        // Requests that leave the owner an active lead are still accepted.
        expect(200, updateMember(project, ownerMembership, body("role", "LEAD")));
        expect(200, updateMember(project, ownerMembership, body("status", "ACTIVE")));
        expect(409, send(post(members(project)), admin(), body("employeeRef", owner, "role", "MEMBER")));
        assertThat(membership(project, owner).getRole()).isEqualTo(MembershipRole.LEAD);

        expect(200, updateMember(project, otherMembership, body("role", "MEMBER")));
        removeMember(project, otherLead);
    }

    @Test
    void rule4_anOwnerWhoseMembershipWasAlreadyLostCanOnlyBeRestoredAsLead() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID project = createProject(owner);
        UUID ownerMembership = membershipId(project, owner);
        // Data written before this rule existed: the owner was demoted and then removed.
        jdbc.update("update project_memberships set status = 'REMOVED', role = 'MEMBER' where id = ?", ownerMembership);

        expect(422, send(post(members(project)), admin(), body("employeeRef", owner)));
        expect(422, send(post(members(project)), admin(), body("employeeRef", owner, "role", "MEMBER")));
        expect(422, updateMember(project, ownerMembership, body("status", "ACTIVE")));
        expect(201, send(post(members(project)), admin(), body("employeeRef", owner, "role", "LEAD")));
        assertThat(membership(project, owner).getStatus()).isEqualTo(MembershipStatus.ACTIVE);

        // A demoted but still active owner can be promoted back.
        jdbc.update("update project_memberships set role = 'MEMBER' where id = ?", ownerMembership);
        expect(200, updateMember(project, ownerMembership, body("role", "LEAD")));
    }

    // ================================================================ Rule 5: membership role changes

    @Test
    void rule5_theRoleOfARemovedMembershipCannotBeChangedOnItsOwn() throws Exception {
        UUID employee = UUID.randomUUID();
        UUID project = createProject(UUID.randomUUID());
        UUID membershipId = addMember(project, employee);
        removeMember(project, employee);
        List<String> events = eventTypes(project);
        long version = membership(project, employee).getVersion();

        expect(422, updateMember(project, membershipId, body("role", "LEAD")));
        expect(422, updateMember(project, membershipId, body("role", "MEMBER")));
        expect(422, updateMember(project, membershipId, body("status", "REMOVED", "role", "LEAD")));

        assertThat(membership(project, employee).getRole()).isEqualTo(MembershipRole.MEMBER);
        assertThat(membership(project, employee).getStatus()).isEqualTo(MembershipStatus.REMOVED);
        assertThat(membership(project, employee).getVersion()).isEqualTo(version);
        assertThat(eventTypes(project)).isEqualTo(events);
        // Repeating the removal alone is still accepted, and nothing hidden applies on return.
        expect(200, updateMember(project, membershipId, body("status", "REMOVED")));
        assertThat(expect(200, updateMember(project, membershipId, body("status", "ACTIVE"))).get("role").asText())
                .isEqualTo("MEMBER");
    }

    @Test
    void rule5_aRoleCannotBeSentWithARemoval() throws Exception {
        UUID employee = UUID.randomUUID();
        UUID project = createProject(UUID.randomUUID());
        UUID membershipId = addMember(project, employee);
        List<String> events = eventTypes(project);

        expect(422, updateMember(project, membershipId, body("status", "REMOVED", "role", "LEAD")));
        expect(422, updateMember(project, membershipId, body("status", "REMOVED", "role", "MEMBER")));

        assertThat(membership(project, employee).getStatus()).isEqualTo(MembershipStatus.ACTIVE);
        assertThat(membership(project, employee).getRole()).isEqualTo(MembershipRole.MEMBER);
        assertThat(eventTypes(project)).isEqualTo(events);
    }

    @Test
    void rule5_activeMembersAndReactivationsMayCarryARoleChange() throws Exception {
        UUID employee = UUID.randomUUID();
        UUID project = createProject(UUID.randomUUID());
        UUID membershipId = addMember(project, employee);

        assertThat(expect(200, updateMember(project, membershipId, body("status", "ACTIVE", "role", "LEAD")))
                .get("role").asText()).isEqualTo("LEAD");
        removeMember(project, employee);
        JsonNode viaPatch = expect(200, updateMember(project, membershipId, body("status", "ACTIVE", "role", "MEMBER")));
        assertThat(viaPatch.get("role").asText()).isEqualTo("MEMBER");
        assertThat(viaPatch.get("status").asText()).isEqualTo("ACTIVE");
        removeMember(project, employee);
        assertThat(expect(201, send(post(members(project)), admin(), body("employeeRef", employee, "role", "LEAD")))
                .get("role").asText()).isEqualTo("LEAD");
    }

    // ================================================================ Rule 6: role-change event

    @Test
    void rule6_aRoleChangePublishesOneEventWithOldRoleNewRoleAndActor() throws Exception {
        UUID employee = UUID.randomUUID();
        UUID project = createProject(UUID.randomUUID());
        UUID membershipId = addMember(project, employee);
        UUID correlationId = UUID.randomUUID();
        RequestPostProcessor actor = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
                .jwt().jwt(token -> token.subject("manager-subject-42"))
                .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority(MANAGE));

        expect(200, send(patch(members(project) + "/" + membershipId).header("X-Correlation-Id", correlationId.toString()),
                actor, body("role", "LEAD")));

        assertThat(roleChanges(project)).singleElement().satisfies(event -> {
            assertThat(event.getAggregateId()).isEqualTo(project);
            assertThat(event.getCorrelationId()).isEqualTo(correlationId);
            JsonNode data = payload(event);
            List<String> fields = new ArrayList<>();
            data.fieldNames().forEachRemaining(fields::add);
            assertThat(fields).containsExactlyInAnyOrder("projectId", "employeeId", "oldRole", "newRole", "actorId");
            assertThat(data.get("projectId").asText()).isEqualTo(project.toString());
            assertThat(data.get("employeeId").asText()).isEqualTo(employee.toString());
            assertThat(data.get("oldRole").asText()).isEqualTo("MEMBER");
            assertThat(data.get("newRole").asText()).isEqualTo("LEAD");
            assertThat(data.get("actorId").asText()).isEqualTo("manager-subject-42");
        });

        expect(200, updateMember(project, membershipId, body("role", "MEMBER")));
        assertThat(roleChanges(project)).hasSize(2);
        assertThat(payload(roleChanges(project).get(1)).get("oldRole").asText()).isEqualTo("LEAD");
        assertThat(payload(roleChanges(project).get(1)).get("actorId").asText()).isEqualTo(SUBJECT);
    }

    @Test
    void rule6_resubmittingTheSameRolePublishesNothingAndLeavesTheRowAlone() throws Exception {
        UUID employee = UUID.randomUUID();
        UUID project = createProject(UUID.randomUUID());
        UUID membershipId = addMember(project, employee);
        List<String> events = eventTypes(project);
        long version = membership(project, employee).getVersion();

        expect(200, updateMember(project, membershipId, body("role", "MEMBER")));
        expect(200, updateMember(project, membershipId, body("status", "ACTIVE", "role", "MEMBER")));

        assertThat(eventTypes(project)).isEqualTo(events);
        assertThat(membership(project, employee).getVersion()).isEqualTo(version);
    }

    @Test
    void rule6_creationAdditionRemovalAndSameRoleReturnPublishNoRoleChange() throws Exception {
        UUID employee = UUID.randomUUID();
        UUID project = createProject(UUID.randomUUID());
        assertThat(eventTypes(project)).containsExactly("project.created.v1");

        UUID membershipId = addMember(project, employee);
        removeMember(project, employee);
        expect(200, updateMember(project, membershipId, body("status", "ACTIVE")));
        removeMember(project, employee);
        expect(201, send(post(members(project)), admin(), body("employeeRef", employee)));

        assertThat(roleChanges(project)).isEmpty();
    }

    @Test
    void rule6_reactivatingWithADifferentRoleAnnouncesBothTheReturnAndTheChange() throws Exception {
        UUID employee = UUID.randomUUID();
        UUID project = createProject(UUID.randomUUID());
        UUID membershipId = addMember(project, employee);
        removeMember(project, employee);

        expect(200, updateMember(project, membershipId, body("status", "ACTIVE", "role", "LEAD")));
        removeMember(project, employee);
        // Adding again without a role means MEMBER, which here is a change from LEAD.
        expect(201, send(post(members(project)), admin(), body("employeeRef", employee)));

        assertThat(eventTypes(project)).filteredOn("project.member-added.v1"::equals).hasSize(3);
        assertThat(roleChanges(project)).hasSize(2);
        assertThat(payload(roleChanges(project).get(0)).get("newRole").asText()).isEqualTo("LEAD");
        assertThat(payload(roleChanges(project).get(1)).get("oldRole").asText()).isEqualTo("LEAD");
        assertThat(payload(roleChanges(project).get(1)).get("newRole").asText()).isEqualTo("MEMBER");
    }

    @Test
    void rule6_ifTheEventCannotBeStoredTheMembershipChangeIsRolledBack() throws Exception {
        UUID active = UUID.randomUUID();
        UUID removed = UUID.randomUUID();
        UUID project = createProject(UUID.randomUUID());
        UUID activeMembership = addMember(project, active);
        UUID removedMembership = addMember(project, removed);
        removeMember(project, removed);
        List<String> events = eventTypes(project);
        doThrow(new IllegalStateException("outbox unavailable"))
                .when(outboxEventWriter).write(eq(ROLE_CHANGED), any(), any(), any());

        expect(500, updateMember(project, activeMembership, body("role", "LEAD")));
        expect(500, updateMember(project, removedMembership, body("status", "ACTIVE", "role", "LEAD")));

        assertThat(membership(project, active).getRole()).isEqualTo(MembershipRole.MEMBER);
        assertThat(membership(project, removed).getStatus()).isEqualTo(MembershipStatus.REMOVED);
        // The reactivation's own member-added event is rolled back with it.
        assertThat(eventTypes(project)).isEqualTo(events);
    }

    @Test
    void rule6_aTransactionThatFailsAfterwardsLeavesNoRoleChangeEvent() throws Exception {
        UUID employee = UUID.randomUUID();
        UUID project = createProject(UUID.randomUUID());
        UUID membershipId = addMember(project, employee);
        modifyConcurrently("project_memberships", membershipId);

        expect(409, updateMember(project, membershipId, body("role", "LEAD")));

        assertThat(roleChanges(project)).isEmpty();
        assertThat(membership(project, employee).getRole()).isEqualTo(MembershipRole.MEMBER);
    }

    // ================================================================ Rule 7: project codes

    private static String codeSuffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private MvcResult postProject(UUID owner, String code) throws Exception {
        return send(post("/api/v1/projects"), as(owner, MANAGE), body("code", code, "name", "Coded"));
    }

    @Test
    void rule7_codesAreStoredTrimmedInTheTypedLetterCase() throws Exception {
        String code = "MiXed-" + codeSuffix();

        JsonNode project = expect(201, postProject(UUID.randomUUID(), " \t " + code + " \r\n "));

        assertThat(project.get("code").asText()).isEqualTo(code);
        assertThat(jdbc.queryForObject("select code from projects where id = ?", String.class, id(project))).isEqualTo(code);
        assertThat(payload(events(id(project)).get(0)).get("code").asText()).isEqualTo(code);
    }

    @Test
    void rule7_codesDifferingOnlyByCaseOrSurroundingSpacesAreConflicts() throws Exception {
        String code = "Dup-" + codeSuffix();
        expect(201, postProject(UUID.randomUUID(), code));
        long projects = projectRepository.count();
        long memberships = membershipRepository.count();
        long events = outboxRepository.count();

        for (String variant : List.of(code, code.toUpperCase(), code.toLowerCase(), "  " + code + "  ",
                "\t" + code.toUpperCase())) {
            JsonNode problem = expect(409, postProject(UUID.randomUUID(), variant));
            assertThat(problem.get("detail").asText()).contains(variant.strip()).contains("already exists");
        }

        assertThat(projectRepository.count()).isEqualTo(projects);
        assertThat(membershipRepository.count()).isEqualTo(memberships);
        assertThat(outboxRepository.count()).isEqualTo(events);
        expect(201, postProject(UUID.randomUUID(), code + "-2"));
    }

    @Test
    void rule7_lengthAndBlankChecksApplyToTheTrimmedCode() throws Exception {
        String longest = (codeSuffix() + "z".repeat(64)).substring(0, 64);

        assertThat(expect(201, postProject(UUID.randomUUID(), "   " + longest + "   ")).get("code").asText()).isEqualTo(longest);
        expect(400, postProject(UUID.randomUUID(), "  " + longest + "z  "));
        expect(400, postProject(UUID.randomUUID(), "　　"));
        expect(400, postProject(UUID.randomUUID(), " \t "));
    }

    @Test
    void rule7_theDatabaseItselfRejectsVariants() {
        String code = "Db-" + codeSuffix();
        Instant now = Instant.now();
        projectRepository.saveAndFlush(new Project(UUID.randomUUID(), code, "one", UUID.randomUUID(), "test", now));

        for (String variant : List.of(code.toUpperCase(), " " + code + " ")) {
            assertThatThrownBy(() -> projectRepository.saveAndFlush(
                    new Project(UUID.randomUUID(), variant, "two", UUID.randomUUID(), "test", now)))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Test
    void rule7_anOlderPaddedCodeStillBlocksItsTrimmedForm() throws Exception {
        String code = "Old-" + codeSuffix();
        // A row written before codes were trimmed.
        jdbc.update("insert into projects (id, code, name, owner_ref) values (?, ?, 'legacy', ?)",
                UUID.randomUUID(), "  " + code + " ", UUID.randomUUID());

        JsonNode problem = expect(409, postProject(UUID.randomUUID(), code.toUpperCase()));

        assertThat(problem.get("detail").asText()).contains("already exists");
    }

    @Test
    void rule7_ofTwoSimultaneousCreationsDifferingByCaseExactlyOneSucceeds() throws Exception {
        UUID owner = UUID.randomUUID();
        String code = "race-" + codeSuffix();
        RequestPostProcessor manager = as(owner, MANAGE);
        String second = body("code", code.toUpperCase(), "name", "second");
        ExecutorService otherRequest = Executors.newSingleThreadExecutor();
        AtomicReference<Future<MvcResult>> competing = new AtomicReference<>();
        AtomicBoolean started = new AtomicBoolean();
        doAnswer(invocation -> {
            if (started.compareAndSet(false, true)) {
                // The first project row is inserted but not committed. Start the competitor and
                // wait until the database makes it wait on that row.
                competing.set(otherRequest.submit(() -> send(post("/api/v1/projects"), manager, second)));
                awaitBlockedStatement();
            }
            return invocation.callRealMethod();
        }).when(outboxEventWriter).write(anyString(), any(), any(), any());
        try {
            expect(201, send(post("/api/v1/projects"), manager, body("code", code, "name", "first")));
            JsonNode problem = expect(409, competing.get().get(30, TimeUnit.SECONDS));
            assertThat(problem.get("detail").asText()).contains("already exists");
        } finally {
            otherRequest.shutdownNow();
        }

        assertThat(jdbc.queryForList("select id from projects where lower(code) = ?", UUID.class, code)).singleElement()
                .satisfies(projectId -> {
                    assertThat(membershipRepository.findByProjectId(projectId)).hasSize(1);
                    assertThat(eventTypes(projectId)).containsExactly("project.created.v1");
                });
    }

    private void awaitBlockedStatement() throws InterruptedException {
        for (int attempt = 0; attempt < 100; attempt++) {
            if (jdbc.queryForObject("select count(*) from pg_locks where not granted", Integer.class) > 0) {
                return;
            }
            Thread.sleep(100);
        }
        fail("The competing creation never waited on the uncommitted row");
    }

    // ================================================================ Rule 8: literal search

    private List<UUID> search(RequestPostProcessor who, String query) throws Exception {
        List<UUID> ids = new ArrayList<>();
        expect(200, perform(get("/api/v1/projects").param("query", query).param("size", "200"), who))
                .get("items").forEach(item -> ids.add(id(item)));
        return ids;
    }

    @Test
    void rule8_percentAndUnderscoreMatchOnlyThemselves() throws Exception {
        UUID member = UUID.randomUUID();
        UUID percent = createProject(member, uniqueCode(), "100% cotton");
        createProject(member, uniqueCode(), "1000 threads");
        UUID underscore = createProject(member, uniqueCode(), "data_sync");
        createProject(member, uniqueCode(), "dataXsync");
        UUID bang = createProject(member, uniqueCode(), "alert! now");

        assertThat(search(as(member, READ), "100%")).containsExactly(percent);
        assertThat(search(as(member, READ), "%")).containsExactly(percent);
        assertThat(search(as(member, READ), "data_sync")).containsExactly(underscore);
        assertThat(search(as(member, READ), "_")).containsExactly(underscore);
        assertThat(search(as(member, READ), "%%")).isEmpty();
        // The character used internally for escaping is ordinary text as well.
        assertThat(search(as(member, READ), "!")).containsExactly(bang);
        assertThat(search(as(member, READ), "!%")).isEmpty();
    }

    @Test
    void rule8_backslashesMatchOnlyThemselves() throws Exception {
        UUID member = UUID.randomUUID();
        UUID backslash = createProject(member, uniqueCode(), "dir\\name");
        createProject(member, uniqueCode(), "dir/name");
        createProject(member, uniqueCode(), "ends with 100%");

        assertThat(search(as(member, READ), "\\")).containsExactly(backslash);
        assertThat(search(as(member, READ), "dir\\n")).containsExactly(backslash);
        assertThat(search(as(member, READ), "\\%")).isEmpty();
        assertThat(search(as(member, READ), "\\\\")).isEmpty();
    }

    @Test
    void rule8_literalSearchStaysCaseInsensitiveAndWithinTheCallersVisibility() throws Exception {
        UUID member = UUID.randomUUID();
        String tag = codeSuffix();
        UUID mine = createProject(member, "PRJ_" + tag, "Mix_" + tag + " 100%");
        createProject(member, "PRJ-" + tag, "Mix-" + tag);
        UUID theirs = createProject(UUID.randomUUID(), uniqueCode(), "mix_" + tag + " theirs");

        assertThat(search(as(member, READ), "MIX_" + tag.toUpperCase())).containsExactly(mine);
        assertThat(search(as(member, READ), "prj_" + tag)).containsExactly(mine);
        assertThat(search(admin(), "mIx_" + tag)).containsExactlyInAnyOrder(mine, theirs);
        assertThat(search(admin(), tag + " 100%")).containsExactly(mine);
        assertThat(listIds("/api/v1/projects?status=ACTIVE&query=prj_" + tag, as(member, READ))).containsExactly(mine);
        assertThat(listIds("/api/v1/projects?status=INACTIVE&query=prj_" + tag, as(member, READ))).isEmpty();
    }

    @Test
    void rule2_and_rule3_unassignedPriorityFiltersStillApplyToATeamLead() throws Exception {
        Team team = team();
        UUID urgent = id(expect(201, send(post(tasks(team.project())), admin(), body("title", "urgent", "priority", "HIGH"))));
        createTask(team.project(), null, "normal");
        UUID reports = id(expect(201, send(post(tasks(team.project())), admin(),
                body("title", "report urgent", "priority", "HIGH", "assigneeRef", team.report()))));

        assertThat(listIds("/api/v1/tasks?priority=HIGH", as(team.lead(), TASK_TEAM))).containsExactly(urgent, reports);
        assertThat(listIds(tasks(team.project()) + "?priority=HIGH&status=TODO", as(team.lead(), TASK_TEAM)))
                .containsExactly(urgent, reports);
        assertThat(listIds("/api/v1/tasks?assigneeId=" + team.report(), as(team.lead(), TASK_TEAM))).containsExactly(reports);
        assertThat(stored(urgent).getPriority()).isEqualTo(TaskPriority.HIGH);
    }
}
