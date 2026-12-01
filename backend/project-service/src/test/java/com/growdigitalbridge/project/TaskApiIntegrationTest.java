package com.growdigitalbridge.project;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Tasks: creation, listings per scope, updates, status changes and their permissions. */
class TaskApiIntegrationTest extends AbstractProjectApiTest {

    private String tasks(UUID projectId) {
        return "/api/v1/projects/" + projectId + "/tasks";
    }

    private MvcResult updateTask(UUID taskId, RequestPostProcessor who, String json)
            throws Exception {
        return send(patch("/api/v1/tasks/" + taskId), who, json);
    }

    /** A project with a lead, two reports of that lead and one member outside the lead's team. */
    private Team team() throws Exception {
        Team team = new Team(null, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        UUID projectId = createProject(team.lead());
        addMember(projectId, team.report());
        addMember(projectId, team.secondReport());
        addMember(projectId, team.other());
        when(organizationClient.resolveTeamScope(team.lead())).thenReturn(Set.of(team.report(), team.secondReport()));
        return new Team(projectId, team.lead(), team.report(), team.secondReport(), team.other());
    }

    private record Team(UUID project, UUID lead, UUID report, UUID secondReport, UUID other) { }

    // ---------------------------------------------------------------- creation

    @Test
    void creationAppliesDefaultsAndAnnouncesTheTask() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID projectId = createProject(owner);

        MvcResult result = send(post(tasks(projectId)), admin(), body("assigneeRef", owner, "title", "Write spec"));
        JsonNode task = expect(201, result);

        assertThat(result.getResponse().getHeader("Location")).isEqualTo("/api/v1/tasks/" + id(task));
        assertThat(task.get("projectId").asText()).isEqualTo(projectId.toString());
        assertThat(task.get("assigneeRef").asText()).isEqualTo(owner.toString());
        assertThat(task.get("status").asText()).isEqualTo("TODO");
        assertThat(task.get("priority").asText()).isEqualTo("MEDIUM");
        assertThat(task.get("description").isNull()).isTrue();
        assertThat(task.get("dueDate").isNull()).isTrue();
        assertThat(eventTypes(id(task))).containsExactly("task.created.v1");
        assertThat(payload(events(id(task)).get(0)).get("assigneeId").asText()).isEqualTo(owner.toString());
    }

    @Test
    void creationStoresEveryFieldAndAllowsAnUnassignedTask() throws Exception {
        UUID projectId = createProject(UUID.randomUUID());

        JsonNode task = expect(201, send(post(tasks(projectId)), admin(), body("title", "t".repeat(200),
                "description", "d".repeat(2000), "priority", "HIGH", "dueDate", "2027-02-15")));

        assertThat(task.get("assigneeRef").isNull()).isTrue();
        JsonNode stored = task(projectId, id(task));
        assertThat(stored.get("priority").asText()).isEqualTo("HIGH");
        assertThat(stored.get("dueDate").asText()).isEqualTo("2027-02-15");
        assertThat(stored.get("description").asText()).hasSize(2000);
        assertThat(payload(events(id(task)).get(0)).get("assigneeId").asText()).isEmpty();
    }

    @Test
    void creationIsValidatedAndLeavesNothingBehind() throws Exception {
        UUID projectId = createProject(UUID.randomUUID());
        long before = taskRepository.count();
        long events = outboxRepository.count();

        for (String json : List.of("{}", body("title", ""), body("title", "   "), body("title", "t".repeat(201)),
                body("title", "x", "description", "d".repeat(2001)), body("title", "x", "priority", "URGENT"),
                body("title", "x", "dueDate", "15-02-2027"), body("title", "x", "assigneeRef", "bob"), "{not json")) {
            expect(400, send(post(tasks(projectId)), admin(), json));
        }
        expect(404, send(post(tasks(UUID.randomUUID())), admin(), body("title", "Orphan")));

        assertThat(taskRepository.count()).isEqualTo(before);
        assertThat(outboxRepository.count()).isEqualTo(events);
    }

    @Test
    void theAssigneeMustBeAnActiveMember() throws Exception {
        UUID projectId = createProject(UUID.randomUUID());
        UUID former = UUID.randomUUID();
        UUID membershipId = addMember(projectId, former);
        expect(200, updateMember(projectId, membershipId, body("status", "REMOVED")));
        long before = taskRepository.count();

        expect(422, send(post(tasks(projectId)), admin(), body("title", "x", "assigneeRef", UUID.randomUUID())));
        expect(422, send(post(tasks(projectId)), admin(), body("title", "x", "assigneeRef", former)));

        assertThat(taskRepository.count()).isEqualTo(before);
    }

    @Test
    void aTeamLeadCanCreateTasksOnlyInProjectsTheyBelongTo() throws Exception {
        Team team = team();
        String json = body("title", "Lead task", "assigneeRef", team.report());

        expect(201, send(post(tasks(team.project())), as(team.lead(), TASK_TEAM), json));
        expect(404, send(post(tasks(team.project())), as(UUID.randomUUID(), TASK_TEAM), json));
        expect(404, send(post(tasks(team.project())), as(null, TASK_TEAM), json));
    }

    // ---------------------------------------------------------------- listing inside a project

    @Test
    void managerListingSupportsEveryFilterCombinationAndSorting() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID projectId = createProject(owner);
        addMember(projectId, second);
        UUID early = id(expect(201, send(post(tasks(projectId)), admin(),
                body("title", "early", "assigneeRef", owner, "priority", "LOW", "dueDate", "2027-01-01"))));
        UUID late = id(expect(201, send(post(tasks(projectId)), admin(),
                body("title", "late", "assigneeRef", second, "priority", "HIGH", "dueDate", "2027-03-01"))));
        UUID open = createTask(projectId, null, "unassigned");
        expect(200, updateTask(late, admin(), body("status", "DONE")));
        createTask(createProject(UUID.randomUUID()), null, "other project");

        assertThat(listIds(tasks(projectId), admin())).containsExactly(early, late, open);
        assertThat(listIds(tasks(projectId) + "?status=DONE", admin())).containsExactly(late);
        assertThat(listIds(tasks(projectId) + "?priority=LOW", admin())).containsExactly(early);
        assertThat(listIds(tasks(projectId) + "?assigneeId=" + owner, admin())).containsExactly(early);
        assertThat(listIds(tasks(projectId) + "?status=DONE&priority=HIGH&assigneeId=" + second, admin())).containsExactly(late);
        assertThat(listIds(tasks(projectId) + "?status=TODO&priority=HIGH", admin())).isEmpty();
        assertThat(listIds(tasks(projectId) + "?sort=title,desc", admin())).containsExactly(open, late, early);
        assertThat(listIds(tasks(projectId) + "?size=1&page=1", admin())).containsExactly(late);
        expect(404, perform(get(tasks(UUID.randomUUID())), admin()));
        expect(400, perform(get(tasks(projectId) + "?status=BLOCKED"), admin()));
        expect(400, perform(get(tasks(projectId) + "?sort=doesNotExist"), admin()));
    }

    @Test
    void projectListingIsLimitedToTheCallersTaskScope() throws Exception {
        Team team = team();
        UUID leads = createTask(team.project(), team.lead(), "lead's");
        UUID reports = createTask(team.project(), team.report(), "report's");
        UUID seconds = createTask(team.project(), team.secondReport(), "second's");
        UUID others = createTask(team.project(), team.other(), "other's");
        UUID unassigned = createTask(team.project(), null, "unassigned");
        String url = tasks(team.project());

        assertThat(listIds(url, as(team.report(), TASK_SELF))).containsExactly(reports);
        assertThat(listIds(url + "?assigneeId=" + team.other(), as(team.report(), TASK_SELF))).isEmpty();
        // A lead who is a member also manages their own and the unassigned tasks, so sees them.
        assertThat(listIds(url, as(team.lead(), TASK_TEAM))).containsExactly(leads, reports, seconds, unassigned);
        assertThat(listIds(url, as(team.lead(), TASK_TEAM, TASK_SELF))).containsExactly(leads, reports, seconds, unassigned);
        assertThat(listIds(url + "?assigneeId=" + team.report(), as(team.lead(), TASK_TEAM))).containsExactly(reports);
        assertThat(listIds(url + "?assigneeId=" + team.other(), as(team.lead(), TASK_TEAM))).isEmpty();
        assertThat(listIds(url + "?status=TODO&priority=MEDIUM", as(team.lead(), TASK_TEAM)))
                .containsExactly(leads, reports, seconds, unassigned);
        assertThat(listIds(url, as(team.other(), TASK_SELF))).containsExactly(others);

        expect(404, perform(get(url), as(UUID.randomUUID(), TASK_SELF)));
        expect(404, perform(get(url), as(null, TASK_SELF)));
    }

    // ---------------------------------------------------------------- cross-project listings

    @Test
    void myTasksSpanProjectsWithFiltersAndDueDateSorting() throws Exception {
        UUID me = UUID.randomUUID();
        UUID first = createProject(me);
        UUID second = createProject(me);
        UUID later = id(expect(201, send(post(tasks(first)), admin(),
                body("title", "later", "assigneeRef", me, "dueDate", "2027-05-01"))));
        UUID sooner = id(expect(201, send(post(tasks(second)), admin(),
                body("title", "sooner", "assigneeRef", me, "priority", "HIGH", "dueDate", "2027-04-01"))));
        createTask(first, null, "not mine");
        expect(200, updateTask(later, as(me, TASK_SELF), body("status", "IN_PROGRESS")));

        // The call the portal's Projects page makes.
        assertThat(listIds("/api/v1/tasks/me?size=25&sort=dueDate", as(me, TASK_SELF))).containsExactly(sooner, later);
        assertThat(listIds("/api/v1/tasks/me", as(me, TASK_SELF))).containsExactly(later, sooner);
        assertThat(listIds("/api/v1/tasks/me?status=IN_PROGRESS", as(me, TASK_SELF))).containsExactly(later);
        assertThat(listIds("/api/v1/tasks/me?priority=HIGH", as(me, TASK_SELF))).containsExactly(sooner);
        assertThat(listIds("/api/v1/tasks/me?status=TODO&priority=HIGH", as(me, TASK_SELF))).containsExactly(sooner);
        assertThat(listIds("/api/v1/tasks/me", as(UUID.randomUUID(), TASK_SELF))).isEmpty();
        expect(404, perform(get("/api/v1/tasks/me"), as(null, TASK_SELF)));
        expect(400, perform(get("/api/v1/tasks/me?sort=doesNotExist"), as(me, TASK_SELF)));
    }

    @Test
    void theTeamListingNeverLeaksTasksOutsideTheReportingTree() throws Exception {
        Team team = team();
        UUID reports = createTask(team.project(), team.report(), "report's");
        UUID seconds = createTask(team.project(), team.secondReport(), "second's");
        UUID others = createTask(team.project(), team.other(), "other's");

        assertThat(listIds("/api/v1/tasks", as(team.lead(), TASK_TEAM))).containsExactly(reports, seconds);
        assertThat(listIds("/api/v1/tasks?assigneeId=" + team.report(), as(team.lead(), TASK_TEAM))).containsExactly(reports);
        assertThat(listIds("/api/v1/tasks?assigneeId=" + team.other(), as(team.lead(), TASK_TEAM))).isEmpty();
        assertThat(listIds("/api/v1/tasks?status=DONE", as(team.lead(), TASK_TEAM))).isEmpty();
        expect(403, perform(get("/api/v1/tasks"), as(null, TASK_TEAM)));

        when(organizationClient.resolveTeamScope(team.lead())).thenReturn(Set.of());
        assertThat(listIds("/api/v1/tasks", as(team.lead(), TASK_TEAM))).isEmpty();

        assertThat(listIds("/api/v1/tasks?size=200&sort=createdAt,desc", admin())).contains(reports, seconds, others);
        assertThat(listIds("/api/v1/tasks?assigneeId=" + team.other(), admin())).containsExactly(others);
        assertThat(listIds("/api/v1/tasks?assigneeId=" + team.other() + "&status=TODO&priority=MEDIUM", admin()))
                .containsExactly(others);
    }

    // ---------------------------------------------------------------- update

    @Test
    void anAssigneeMayChangeOnlyStatusAndPriority() throws Exception {
        Team team = team();
        UUID taskId = createTask(team.project(), team.report(), "Original");

        JsonNode updated = expect(200, updateTask(taskId, as(team.report(), TASK_SELF),
                body("status", "IN_PROGRESS", "priority", "HIGH")));
        assertThat(updated.get("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(updated.get("priority").asText()).isEqualTo("HIGH");

        for (String forbidden : List.of(body("title", "Mine"), body("description", "Mine"), body("dueDate", "2027-01-01"),
                body("assigneeRef", team.other()), body("status", "DONE", "title", "Mine"))) {
            expect(403, updateTask(taskId, as(team.report(), TASK_SELF), forbidden));
        }

        JsonNode stored = task(team.project(), taskId);
        assertThat(stored.get("title").asText()).isEqualTo("Original");
        assertThat(stored.get("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(eventTypes(taskId)).containsExactly("task.created.v1", "task.status-changed.v1");
    }

    @Test
    void tasksOutsideTheCallersScopeLookAbsent() throws Exception {
        Team team = team();
        UUID others = createTask(team.project(), team.other(), "other's");
        UUID unassigned = createTask(team.project(), null, "unassigned");
        String change = body("status", "DONE");

        expect(404, updateTask(others, as(team.report(), TASK_SELF), change));
        expect(404, updateTask(others, as(team.lead(), TASK_TEAM, TASK_SELF), change));
        expect(404, updateTask(unassigned, as(team.report(), TASK_SELF), change));
        expect(404, updateTask(others, as(null, TASK_SELF), change));
        expect(404, updateTask(UUID.randomUUID(), admin(), change));
        expect(200, updateTask(unassigned, admin(), change));

        assertThat(task(team.project(), others).get("status").asText()).isEqualTo("TODO");
    }

    @Test
    void aTeamLeadCanEditAndReassignAReportsTask() throws Exception {
        Team team = team();
        UUID taskId = createTask(team.project(), team.report(), "Original");

        JsonNode updated = expect(200, updateTask(taskId, as(team.lead(), TASK_TEAM), body("title", "New title",
                "description", "Details", "dueDate", "2027-06-30", "priority", "LOW",
                "status", "IN_PROGRESS", "assigneeRef", team.secondReport())));

        assertThat(updated.get("title").asText()).isEqualTo("New title");
        assertThat(updated.get("description").asText()).isEqualTo("Details");
        assertThat(updated.get("dueDate").asText()).isEqualTo("2027-06-30");
        assertThat(updated.get("assigneeRef").asText()).isEqualTo(team.secondReport().toString());
        // The two events of one request have no guaranteed order between them.
        assertThat(eventTypes(taskId))
                .containsExactlyInAnyOrder("task.created.v1", "task.assigned.v1", "task.status-changed.v1");

        // A later partial update leaves the other fields alone.
        JsonNode partial = expect(200, updateTask(taskId, as(team.lead(), TASK_TEAM), body("description", "More")));
        assertThat(partial.get("title").asText()).isEqualTo("New title");
        assertThat(partial.get("dueDate").asText()).isEqualTo("2027-06-30");
        assertThat(jdbc.queryForObject("select updated_by from tasks where id = ?", String.class, taskId)).isEqualTo(SUBJECT);
    }

    @Test
    void aRejectedReassignmentChangesNothingElse() throws Exception {
        Team team = team();
        UUID taskId = createTask(team.project(), team.report(), "Original");

        expect(422, updateTask(taskId, as(team.lead(), TASK_TEAM),
                body("assigneeRef", UUID.randomUUID(), "title", "Changed", "status", "DONE")));

        JsonNode stored = task(team.project(), taskId);
        assertThat(stored.get("title").asText()).isEqualTo("Original");
        assertThat(stored.get("status").asText()).isEqualTo("TODO");
        assertThat(stored.get("assigneeRef").asText()).isEqualTo(team.report().toString());
        assertThat(eventTypes(taskId)).containsExactly("task.created.v1");
    }

    @Test
    void everyStatusCanBeReachedAndRepeatingAStatusIsSilent() throws Exception {
        Team team = team();
        UUID taskId = createTask(team.project(), team.report(), "Lifecycle");

        // No transition rules are implemented: any status may follow any other.
        for (String next : List.of("IN_PROGRESS", "DONE", "TODO", "CANCELLED", "IN_PROGRESS")) {
            assertThat(expect(200, updateTask(taskId, as(team.report(), TASK_SELF), body("status", next))).get("status").asText())
                    .isEqualTo(next);
        }
        expect(200, updateTask(taskId, as(team.report(), TASK_SELF), body("status", "IN_PROGRESS")));
        expect(200, updateTask(taskId, as(team.report(), TASK_SELF), "{}"));

        assertThat(eventTypes(taskId)).filteredOn("task.status-changed.v1"::equals).hasSize(5);
    }

    @Test
    void updatesAreValidated() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID projectId = createProject(owner);
        UUID taskId = createTask(projectId, owner, "Valid");

        for (String json : List.of(body("status", "BLOCKED"), body("priority", "URGENT"), body("title", "t".repeat(201)),
                body("description", "d".repeat(2001)), body("dueDate", "tomorrow"), "{not json")) {
            expect(400, updateTask(taskId, admin(), json));
        }
        expect(400, send(patch("/api/v1/tasks/not-a-uuid"), admin(), body("status", "DONE")));

        assertThat(eventTypes(taskId)).containsExactly("task.created.v1");
    }

    @Test
    void updateCannotBlankTheTaskTitle() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID projectId = createProject(owner);
        UUID taskId = createTask(projectId, owner, "Keep me");

        for (String blank : List.of("", "   ", "\t\n")) {
            expect(400, updateTask(taskId, admin(), body("title", blank)));
        }

        assertThat(task(projectId, taskId).get("title").asText()).isEqualTo("Keep me");
    }

    @Test
    void aConcurrentTaskUpdateIsReportedAsAConflict() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID projectId = createProject(owner);
        UUID taskId = createTask(projectId, owner, "Contended");
        modifyConcurrently("tasks", taskId);

        expect(409, updateTask(taskId, admin(), body("status", "DONE")));

        assertThat(jdbc.queryForObject("select status from tasks where id = ?", String.class, taskId)).isEqualTo("TODO");
        assertThat(eventTypes(taskId)).containsExactly("task.created.v1");
    }
}
