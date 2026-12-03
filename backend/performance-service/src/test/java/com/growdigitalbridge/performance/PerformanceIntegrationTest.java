package com.growdigitalbridge.performance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.growdigitalbridge.performance.api.dto.GoalDtos;
import com.growdigitalbridge.performance.api.dto.PerformanceReviewDtos;
import com.growdigitalbridge.performance.api.dto.ReviewCycleDtos;
import com.growdigitalbridge.performance.client.EmployeeClient;
import com.growdigitalbridge.performance.client.OrganizationClient;
import com.growdigitalbridge.performance.domain.GoalStatus;
import java.time.LocalDate;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Exercises the real Flyway migration and JPA mappings against genuine PostgreSQL, and the
 * real security filter chain, while mocking only Employee/Organization Service (separate
 * services, not something this test should stand up).
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class PerformanceIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private EmployeeClient employeeClient;

    @MockitoBean
    private OrganizationClient organizationClient;

    private ReviewCycleDtos.Response createCycle(String name) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/performance/cycles")
                        .with(jwt().authorities(new SimpleGrantedAuthority("performance.manage")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ReviewCycleDtos.CreateRequest(
                                name, LocalDate.now().minusDays(10), LocalDate.now().plusDays(10)))))
                .andExpect(status().isCreated()).andReturn();
        return objectMapper.readValue(result.getResponse().getContentAsString(), ReviewCycleDtos.Response.class);
    }

    @Test
    void goalLifecycleIsSelfScopedOnly() throws Exception {
        UUID owner = UUID.randomUUID();
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(owner));

        MvcResult created = mockMvc.perform(post("/api/v1/performance/goals")
                        .with(jwt().authorities(new SimpleGrantedAuthority("performance.goal.manage.self")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GoalDtos.CreateRequest("Learn Kubernetes", null, "Pass CKA"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andReturn();
        GoalDtos.Response goal = objectMapper.readValue(created.getResponse().getContentAsString(), GoalDtos.Response.class);

        mockMvc.perform(get("/api/v1/performance/goals")
                        .with(jwt().authorities(new SimpleGrantedAuthority("performance.read.self"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", org.hamcrest.Matchers.hasSize(1)));

        mockMvc.perform(patch("/api/v1/performance/goals/" + goal.id())
                        .with(jwt().authorities(new SimpleGrantedAuthority("performance.goal.manage.self")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GoalDtos.UpdateRequest(null, null, null, GoalStatus.IN_PROGRESS))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"));

        // A different employee cannot update someone else's goal.
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(UUID.randomUUID()));
        mockMvc.perform(patch("/api/v1/performance/goals/" + goal.id())
                        .with(jwt().authorities(new SimpleGrantedAuthority("performance.goal.manage.self")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GoalDtos.UpdateRequest(null, null, null, GoalStatus.COMPLETED))))
                .andExpect(status().isNotFound());
    }

    @Test
    void selfReviewIsCreatedAndSubmittedUnderTheSoleDocumentedSubmitPermission() throws Exception {
        UUID employee = UUID.randomUUID();
        ReviewCycleDtos.Response cycle = createCycle("Self Review Cycle");
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(employee));

        MvcResult created = mockMvc.perform(post("/api/v1/performance/reviews")
                        .with(jwt().authorities(new SimpleGrantedAuthority("performance.review.submit.team")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PerformanceReviewDtos.CreateRequest(cycle.id(), employee, employee))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andReturn();
        PerformanceReviewDtos.Response review = objectMapper.readValue(created.getResponse().getContentAsString(), PerformanceReviewDtos.Response.class);

        mockMvc.perform(post("/api/v1/performance/reviews/" + review.id() + "/submit")
                        .with(jwt().authorities(new SimpleGrantedAuthority("performance.review.submit.team")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PerformanceReviewDtos.SubmitRequest("Strong quarter", "Great initiative"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.rating").value("Strong quarter"));

        // Cannot submit an already-submitted review.
        mockMvc.perform(post("/api/v1/performance/reviews/" + review.id() + "/submit")
                        .with(jwt().authorities(new SimpleGrantedAuthority("performance.review.submit.team")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PerformanceReviewDtos.SubmitRequest("x", "y"))))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void reviewingSomeoneOutsideCallersTeamScopeIsRejected() throws Exception {
        UUID manager = UUID.randomUUID();
        UUID stranger = UUID.randomUUID();
        ReviewCycleDtos.Response cycle = createCycle("Team Review Cycle");
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(manager));
        when(organizationClient.resolveTeamScope(manager)).thenReturn(Set.of());

        mockMvc.perform(post("/api/v1/performance/reviews")
                        .with(jwt().authorities(new SimpleGrantedAuthority("performance.review.submit.team")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PerformanceReviewDtos.CreateRequest(cycle.id(), stranger, manager))))
                .andExpect(status().isForbidden());
    }

    @Test
    void creatingAReviewAssigningSomeoneElseAsReviewerRequiresPerformanceManage() throws Exception {
        UUID manager = UUID.randomUUID();
        UUID otherReviewer = UUID.randomUUID();
        UUID report = UUID.randomUUID();
        ReviewCycleDtos.Response cycle = createCycle("Delegated Review Cycle");
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(manager));

        mockMvc.perform(post("/api/v1/performance/reviews")
                        .with(jwt().authorities(new SimpleGrantedAuthority("performance.review.submit.team")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PerformanceReviewDtos.CreateRequest(cycle.id(), report, otherReviewer))))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/performance/reviews")
                        .with(jwt().authorities(new SimpleGrantedAuthority("performance.manage")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PerformanceReviewDtos.CreateRequest(cycle.id(), report, otherReviewer))))
                .andExpect(status().isCreated());
    }

    @Test
    void duplicateReviewForSameCycleEmployeeAndReviewerConflicts() throws Exception {
        UUID employee = UUID.randomUUID();
        ReviewCycleDtos.Response cycle = createCycle("Duplicate Check Cycle");
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(employee));

        var request = new PerformanceReviewDtos.CreateRequest(cycle.id(), employee, employee);
        mockMvc.perform(post("/api/v1/performance/reviews")
                        .with(jwt().authorities(new SimpleGrantedAuthority("performance.review.submit.team")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/performance/reviews")
                        .with(jwt().authorities(new SimpleGrantedAuthority("performance.review.submit.team")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict());
    }

    @Test
    void reviewCreationRequiresAnActiveCycle() throws Exception {
        UUID employee = UUID.randomUUID();
        ReviewCycleDtos.Response cycle = createCycle("Closed Cycle");
        mockMvc.perform(patch("/api/v1/performance/cycles/" + cycle.id())
                        .with(jwt().authorities(new SimpleGrantedAuthority("performance.manage")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ReviewCycleDtos.UpdateRequest(
                                null, null, null, com.growdigitalbridge.performance.domain.ReviewCycleStatus.CLOSED))))
                .andExpect(status().isOk());

        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(employee));
        mockMvc.perform(post("/api/v1/performance/reviews")
                        .with(jwt().authorities(new SimpleGrantedAuthority("performance.review.submit.team")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PerformanceReviewDtos.CreateRequest(cycle.id(), employee, employee))))
                .andExpect(status().isUnprocessableEntity());
    }

    // ---- helpers for the scope / lifecycle / authorization tests below ----

    private static SimpleGrantedAuthority auth(String name) {
        return new SimpleGrantedAuthority(name);
    }

    private void createGoalAs(UUID employee, String title) throws Exception {
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(employee));
        mockMvc.perform(post("/api/v1/performance/goals")
                        .with(jwt().authorities(auth("performance.goal.manage.self")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GoalDtos.CreateRequest(title, null, null))))
                .andExpect(status().isCreated());
    }

    /** Created with performance.manage so any employee/reviewer pair is allowed; no Employee Service lookup is involved. */
    private PerformanceReviewDtos.Response createReviewAsAdmin(UUID cycleId, UUID employee, UUID reviewer) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/performance/reviews")
                        .with(jwt().authorities(auth("performance.manage")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PerformanceReviewDtos.CreateRequest(cycleId, employee, reviewer))))
                .andExpect(status().isCreated()).andReturn();
        return objectMapper.readValue(result.getResponse().getContentAsString(), PerformanceReviewDtos.Response.class);
    }

    private static org.springframework.test.web.servlet.ResultMatcher itemsWithEmployee(UUID employee, int count) {
        return jsonPath("$.items[?(@.employeeRef=='" + employee + "')]", org.hamcrest.Matchers.hasSize(count));
    }

    // ---- regression: a manager's own records were invisible because team scope lists only reports ----

    @Test
    void managerListsOwnGoalsAlongsideReportsGoals() throws Exception {
        UUID manager = UUID.randomUUID();
        UUID report = UUID.randomUUID();
        UUID stranger = UUID.randomUUID();
        createGoalAs(manager, "Manager goal");
        createGoalAs(report, "Report goal");
        createGoalAs(stranger, "Unrelated goal");
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(manager));
        when(organizationClient.resolveTeamScope(manager)).thenReturn(Set.of(report));

        // A manager holds read.self and read.team: own goal plus reports' goals, never an outsider's.
        mockMvc.perform(get("/api/v1/performance/goals").param("size", "200")
                        .with(jwt().authorities(auth("performance.read.self"), auth("performance.read.team"))))
                .andExpect(status().isOk())
                .andExpect(itemsWithEmployee(manager, 1))
                .andExpect(itemsWithEmployee(report, 1))
                .andExpect(itemsWithEmployee(stranger, 0));

        // Holding only the team authority keeps a team-only view (the caller's own goal is not added).
        mockMvc.perform(get("/api/v1/performance/goals").param("size", "200")
                        .with(jwt().authorities(auth("performance.read.team"))))
                .andExpect(status().isOk())
                .andExpect(itemsWithEmployee(manager, 0))
                .andExpect(itemsWithEmployee(report, 1))
                .andExpect(itemsWithEmployee(stranger, 0));
    }

    @Test
    void managerListsOwnSelfReviewAndReviewsAssignedToThemAlongsideTeamReviews() throws Exception {
        UUID manager = UUID.randomUUID();
        UUID report = UUID.randomUUID();
        UUID outsider = UUID.randomUUID();
        UUID otherReviewer = UUID.randomUUID();
        UUID unrelatedEmployee = UUID.randomUUID();
        ReviewCycleDtos.Response cycle = createCycle("Manager Visibility Cycle");

        PerformanceReviewDtos.Response selfReview = createReviewAsAdmin(cycle.id(), manager, manager);
        PerformanceReviewDtos.Response teamReview = createReviewAsAdmin(cycle.id(), report, manager);
        PerformanceReviewDtos.Response assignedOutsideTeam = createReviewAsAdmin(cycle.id(), outsider, manager);
        PerformanceReviewDtos.Response aboutManager = createReviewAsAdmin(cycle.id(), manager, otherReviewer);
        createReviewAsAdmin(cycle.id(), unrelatedEmployee, otherReviewer);
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(manager));
        when(organizationClient.resolveTeamScope(manager)).thenReturn(Set.of(report));

        mockMvc.perform(get("/api/v1/performance/reviews").param("cycleId", cycle.id().toString())
                        .with(jwt().authorities(auth("performance.read.self"), auth("performance.read.team"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.total").value(4))
                .andExpect(jsonPath("$.items[?(@.id=='" + selfReview.id() + "')]", org.hamcrest.Matchers.hasSize(1)))
                .andExpect(jsonPath("$.items[?(@.id=='" + teamReview.id() + "')]", org.hamcrest.Matchers.hasSize(1)))
                .andExpect(jsonPath("$.items[?(@.id=='" + assignedOutsideTeam.id() + "')]", org.hamcrest.Matchers.hasSize(1)))
                .andExpect(jsonPath("$.items[?(@.id=='" + aboutManager.id() + "')]", org.hamcrest.Matchers.hasSize(1)))
                .andExpect(itemsWithEmployee(unrelatedEmployee, 0));

        // Team authority alone: only reviews about the team (the report's), nothing about or assigned to the caller.
        mockMvc.perform(get("/api/v1/performance/reviews").param("cycleId", cycle.id().toString())
                        .with(jwt().authorities(auth("performance.read.team"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.total").value(1))
                .andExpect(itemsWithEmployee(report, 1));
    }

    @Test
    void managerWithNoReportsStillSeesOwnReviews() throws Exception {
        UUID manager = UUID.randomUUID();
        ReviewCycleDtos.Response cycle = createCycle("Empty Team Cycle");
        createReviewAsAdmin(cycle.id(), manager, UUID.randomUUID());
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(manager));
        when(organizationClient.resolveTeamScope(manager)).thenReturn(Set.of());

        mockMvc.perform(get("/api/v1/performance/reviews").param("cycleId", cycle.id().toString())
                        .with(jwt().authorities(auth("performance.read.self"), auth("performance.read.team"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.total").value(1));
        mockMvc.perform(get("/api/v1/performance/goals")
                        .with(jwt().authorities(auth("performance.read.self"), auth("performance.read.team"))))
                .andExpect(status().isOk());
    }

    // ---- scope isolation ----

    @Test
    void selfScopeSeesOnlyReviewsAboutOrAssignedToTheCaller() throws Exception {
        UUID employee = UUID.randomUUID();
        UUID someoneElse = UUID.randomUUID();
        ReviewCycleDtos.Response cycle = createCycle("Self Scope Cycle");
        PerformanceReviewDtos.Response mine = createReviewAsAdmin(cycle.id(), employee, UUID.randomUUID());
        createReviewAsAdmin(cycle.id(), someoneElse, UUID.randomUUID());
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(employee));

        mockMvc.perform(get("/api/v1/performance/reviews").param("cycleId", cycle.id().toString())
                        .with(jwt().authorities(auth("performance.read.self"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(mine.id().toString()));
    }

    @Test
    void readAllScopeSeesEveryReviewAndGoal() throws Exception {
        UUID employeeA = UUID.randomUUID();
        UUID employeeB = UUID.randomUUID();
        ReviewCycleDtos.Response cycle = createCycle("Read All Cycle");
        createReviewAsAdmin(cycle.id(), employeeA, UUID.randomUUID());
        createReviewAsAdmin(cycle.id(), employeeB, UUID.randomUUID());
        createGoalAs(employeeA, "A goal");

        mockMvc.perform(get("/api/v1/performance/reviews").param("cycleId", cycle.id().toString())
                        .with(jwt().authorities(auth("performance.read.all"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.total").value(2));
        mockMvc.perform(get("/api/v1/performance/goals").param("size", "200")
                        .with(jwt().authorities(auth("performance.read.all"))))
                .andExpect(status().isOk())
                .andExpect(itemsWithEmployee(employeeA, 1));
    }

    @Test
    void goalListCanBeFilteredByStatus() throws Exception {
        UUID owner = UUID.randomUUID();
        createGoalAs(owner, "Open goal");
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(owner));

        mockMvc.perform(get("/api/v1/performance/goals").param("status", "COMPLETED")
                        .with(jwt().authorities(auth("performance.read.self"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.total").value(0));
        mockMvc.perform(get("/api/v1/performance/goals").param("status", "OPEN")
                        .with(jwt().authorities(auth("performance.read.self"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.total").value(1));
        mockMvc.perform(get("/api/v1/performance/goals").param("status", "NOT_A_STATUS")
                        .with(jwt().authorities(auth("performance.read.self"))))
                .andExpect(status().isBadRequest());
    }

    // ---- regression: an update could blank a goal title or cycle name that creation requires to be non-blank ----

    @Test
    void aSuppliedGoalTitleOrCycleNameMustNotBeBlankOnUpdate() throws Exception {
        UUID owner = UUID.randomUUID();
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(owner));
        MvcResult created = mockMvc.perform(post("/api/v1/performance/goals").with(jwt().authorities(auth("performance.goal.manage.self")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GoalDtos.CreateRequest("Keep this title", "d", "t"))))
                .andExpect(status().isCreated()).andReturn();
        GoalDtos.Response goal = objectMapper.readValue(created.getResponse().getContentAsString(), GoalDtos.Response.class);
        var manageGoal = jwt().authorities(auth("performance.goal.manage.self"));

        for (String blank : new String[] {"", "   ", "\\t"}) {
            mockMvc.perform(patch("/api/v1/performance/goals/" + goal.id()).with(manageGoal)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"" + blank + "\"}"))
                    .andExpect(status().isBadRequest());
        }
        // Omitting the title still leaves it unchanged, and a real title still updates it.
        mockMvc.perform(patch("/api/v1/performance/goals/" + goal.id()).with(manageGoal)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"description\":\"new\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.title").value("Keep this title"));
        mockMvc.perform(patch("/api/v1/performance/goals/" + goal.id()).with(manageGoal)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Better title\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.title").value("Better title"));

        ReviewCycleDtos.Response cycle = createCycle("Keep this cycle name");
        var manage = jwt().authorities(auth("performance.manage"));
        for (String blank : new String[] {"", "   "}) {
            mockMvc.perform(patch("/api/v1/performance/cycles/" + cycle.id()).with(manage)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"" + blank + "\"}"))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(patch("/api/v1/performance/cycles/" + cycle.id()).with(manage)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Keep this cycle name"));
    }

    // ---- regression: client-controlled paging input used to produce 500s ----

    @Test
    void unsupportedSortPropertyIsABadRequestNotAServerError() throws Exception {
        UUID owner = UUID.randomUUID();
        createGoalAs(owner, "Sortable goal");
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(owner));
        var self = jwt().authorities(auth("performance.read.self"));

        mockMvc.perform(get("/api/v1/performance/goals").param("sort", "bogus").with(self))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("Unsupported sort property")));
        mockMvc.perform(get("/api/v1/performance/reviews").param("sort", "bogus,desc").with(self))
                .andExpect(status().isBadRequest());
        // A property that exists on the entity but is not documented as sortable is refused too.
        mockMvc.perform(get("/api/v1/performance/goals").param("sort", "employeeRef").with(self))
                .andExpect(status().isBadRequest());

        // The supported properties still work, in both directions.
        for (String sort : new String[] {"createdAt", "updatedAt,desc", "title,desc", "status"}) {
            mockMvc.perform(get("/api/v1/performance/goals").param("sort", sort).with(self)).andExpect(status().isOk());
        }
        for (String sort : new String[] {"createdAt", "updatedAt,desc", "status", "submittedAt,desc"}) {
            mockMvc.perform(get("/api/v1/performance/reviews").param("sort", sort).with(self)).andExpect(status().isOk());
        }
    }

    @Test
    void anExtremelyLargePageNumberReturnsAnEmptyPageNotAServerError() throws Exception {
        UUID owner = UUID.randomUUID();
        createGoalAs(owner, "Paging goal");
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(owner));
        var self = jwt().authorities(auth("performance.read.self"));

        mockMvc.perform(get("/api/v1/performance/goals").param("page", "2147483647").param("size", "200").with(self))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", org.hamcrest.Matchers.hasSize(0)));
        mockMvc.perform(get("/api/v1/performance/reviews").param("page", "2147483647").param("size", "200").with(self))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", org.hamcrest.Matchers.hasSize(0)));
        // Out-of-range size and negative page are clamped, as documented.
        mockMvc.perform(get("/api/v1/performance/goals").param("page", "-3").param("size", "100000").with(self))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.number").value(0))
                .andExpect(jsonPath("$.page.size").value(200));
    }

    // ---- authentication and endpoint authorization ----

    @Test
    void unauthenticatedRequestsAreRejected() throws Exception {
        mockMvc.perform(get("/api/v1/performance/goals")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/performance/reviews")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/performance/cycles")).andExpect(status().isUnauthorized());
    }

    @Test
    void endpointsRequireTheirDocumentedAuthorities() throws Exception {
        // A caller without any performance authority is refused everywhere.
        mockMvc.perform(get("/api/v1/performance/goals").with(jwt().authorities(auth("leave.read.self"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/performance/reviews").with(jwt().authorities(auth("leave.read.self"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/performance/cycles").with(jwt().authorities(auth("leave.read.self"))))
                .andExpect(status().isForbidden());

        // Reading authority does not allow writing.
        mockMvc.perform(post("/api/v1/performance/goals").with(jwt().authorities(auth("performance.read.all")))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"x\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/performance/cycles").with(jwt().authorities(auth("performance.read.all")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"x\",\"startDate\":\"2026-01-01\",\"endDate\":\"2026-02-01\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/v1/performance/cycles/" + UUID.randomUUID()).with(jwt().authorities(auth("performance.review.submit.team")))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/performance/reviews").with(jwt().authorities(auth("performance.read.team")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PerformanceReviewDtos.CreateRequest(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/performance/reviews/" + UUID.randomUUID() + "/submit").with(jwt().authorities(auth("performance.read.all")))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        // Goal mutation is self-only: even performance.manage cannot edit goals.
        mockMvc.perform(patch("/api/v1/performance/goals/" + UUID.randomUUID()).with(jwt().authorities(auth("performance.manage")))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        // Anything outside the documented routes is denied by default.
        mockMvc.perform(get("/api/v1/performance/reviews/" + UUID.randomUUID()).with(jwt().authorities(auth("performance.manage"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void callerWithoutAnEmployeeProfileCannotCreateGoalsAndSeesNoSelfScope() throws Exception {
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.empty());

        mockMvc.perform(post("/api/v1/performance/goals").with(jwt().authorities(auth("performance.goal.manage.self")))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"x\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/performance/goals").with(jwt().authorities(auth("performance.read.self"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/performance/reviews").with(jwt().authorities(auth("performance.read.self"))))
                .andExpect(status().isForbidden());
    }

    // ---- review cycle rules ----

    @Test
    void reviewCycleValidationAndUpdateRules() throws Exception {
        // End before start is rejected on create ...
        mockMvc.perform(post("/api/v1/performance/cycles").with(jwt().authorities(auth("performance.manage")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Backwards\",\"startDate\":\"2026-05-01\",\"endDate\":\"2026-04-01\"}"))
                .andExpect(status().isUnprocessableEntity());
        // ... a blank name or a missing date is a validation failure ...
        mockMvc.perform(post("/api/v1/performance/cycles").with(jwt().authorities(auth("performance.manage")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\" \",\"startDate\":\"2026-05-01\",\"endDate\":\"2026-06-01\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/performance/cycles").with(jwt().authorities(auth("performance.manage")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"No end\",\"startDate\":\"2026-05-01\"}"))
                .andExpect(status().isBadRequest());

        // ... and so is an update that would leave the range backwards, or an unknown cycle.
        ReviewCycleDtos.Response cycle = createCycle("Update Rules Cycle");
        mockMvc.perform(patch("/api/v1/performance/cycles/" + cycle.id()).with(jwt().authorities(auth("performance.manage")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"endDate\":\"" + cycle.startDate().minusDays(1) + "\"}"))
                .andExpect(status().isUnprocessableEntity());
        mockMvc.perform(patch("/api/v1/performance/cycles/" + UUID.randomUUID()).with(jwt().authorities(auth("performance.manage")))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}"))
                .andExpect(status().isNotFound());

        // A valid partial update changes only what was sent.
        mockMvc.perform(patch("/api/v1/performance/cycles/" + cycle.id()).with(jwt().authorities(auth("performance.manage")))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Renamed\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Renamed"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.startDate").value(cycle.startDate().toString()));

        // Every read authority may list cycles.
        for (String authority : new String[] {"performance.read.self", "performance.read.team", "performance.read.all", "performance.manage"}) {
            mockMvc.perform(get("/api/v1/performance/cycles").with(jwt().authorities(auth(authority))))
                    .andExpect(status().isOk());
        }
    }

    // ---- review creation / submission rules ----

    @Test
    void onlyTheAssignedReviewerOrPerformanceManageCanSubmitAndFieldsAreValidated() throws Exception {
        UUID reviewer = UUID.randomUUID();
        UUID employee = UUID.randomUUID();
        ReviewCycleDtos.Response cycle = createCycle("Submit Rules Cycle");
        PerformanceReviewDtos.Response review = createReviewAsAdmin(cycle.id(), employee, reviewer);
        String submitPath = "/api/v1/performance/reviews/" + review.id() + "/submit";
        String body = objectMapper.writeValueAsString(new PerformanceReviewDtos.SubmitRequest("Meets", "Solid"));

        // The reviewed employee (a different person) cannot submit: indistinguishable from a missing review.
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(employee));
        mockMvc.perform(post(submitPath).with(jwt().authorities(auth("performance.review.submit.team")))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNotFound());
        // A caller with no employee profile gets the same answer.
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.empty());
        mockMvc.perform(post(submitPath).with(jwt().authorities(auth("performance.review.submit.team")))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNotFound());
        // An unknown review is a 404 too.
        mockMvc.perform(post("/api/v1/performance/reviews/" + UUID.randomUUID() + "/submit")
                        .with(jwt().authorities(auth("performance.manage"))).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNotFound());

        // Over-long rating / comments fail validation and leave the review a draft.
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(reviewer));
        mockMvc.perform(post(submitPath).with(jwt().authorities(auth("performance.review.submit.team")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PerformanceReviewDtos.SubmitRequest("r".repeat(101), "ok"))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post(submitPath).with(jwt().authorities(auth("performance.review.submit.team")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PerformanceReviewDtos.SubmitRequest("ok", "c".repeat(4001)))))
                .andExpect(status().isBadRequest());

        // The assigned reviewer can submit; the stored review is SUBMITTED with a submission time.
        mockMvc.perform(post(submitPath).with(jwt().authorities(auth("performance.review.submit.team")))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.submittedAt").isNotEmpty());
        // Submitting again - even as performance.manage - is a lifecycle error.
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.empty());
        mockMvc.perform(post(submitPath).with(jwt().authorities(auth("performance.manage")))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void performanceManageCanSubmitAnyDraftReview() throws Exception {
        ReviewCycleDtos.Response cycle = createCycle("Admin Submit Cycle");
        PerformanceReviewDtos.Response review = createReviewAsAdmin(cycle.id(), UUID.randomUUID(), UUID.randomUUID());
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.empty());

        mockMvc.perform(post("/api/v1/performance/reviews/" + review.id() + "/submit").with(jwt().authorities(auth("performance.manage")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PerformanceReviewDtos.SubmitRequest(null, null))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUBMITTED"));
    }

    @Test
    void reviewCreationRejectsUnknownCycleAndMissingFields() throws Exception {
        mockMvc.perform(post("/api/v1/performance/reviews").with(jwt().authorities(auth("performance.manage")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PerformanceReviewDtos.CreateRequest(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()))))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/performance/reviews").with(jwt().authorities(auth("performance.manage")))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"cycleId\":\"" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void managerCanCreateAndSubmitAReviewOfAReportAndTheReportSeesItButNotAnotherEmployee() throws Exception {
        UUID manager = UUID.randomUUID();
        UUID report = UUID.randomUUID();
        UUID otherEmployee = UUID.randomUUID();
        ReviewCycleDtos.Response cycle = createCycle("Team Flow Cycle");
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(manager));
        when(organizationClient.resolveTeamScope(manager)).thenReturn(Set.of(report));

        MvcResult created = mockMvc.perform(post("/api/v1/performance/reviews").with(jwt().authorities(auth("performance.review.submit.team")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PerformanceReviewDtos.CreateRequest(cycle.id(), report, manager))))
                .andExpect(status().isCreated()).andReturn();
        PerformanceReviewDtos.Response review = objectMapper.readValue(created.getResponse().getContentAsString(), PerformanceReviewDtos.Response.class);
        mockMvc.perform(post("/api/v1/performance/reviews/" + review.id() + "/submit").with(jwt().authorities(auth("performance.review.submit.team")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PerformanceReviewDtos.SubmitRequest("Exceeds", "Great"))))
                .andExpect(status().isOk());

        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(report));
        mockMvc.perform(get("/api/v1/performance/reviews").param("cycleId", cycle.id().toString())
                        .with(jwt().authorities(auth("performance.read.self"))))
                .andExpect(jsonPath("$.page.total").value(1))
                .andExpect(jsonPath("$.items[0].rating").value("Exceeds"));
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(otherEmployee));
        mockMvc.perform(get("/api/v1/performance/reviews").param("cycleId", cycle.id().toString())
                        .with(jwt().authorities(auth("performance.read.self"))))
                .andExpect(jsonPath("$.page.total").value(0));
    }

    // ---- goal rules ----

    @Test
    void goalValidationAndPartialUpdate() throws Exception {
        UUID owner = UUID.randomUUID();
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(owner));
        mockMvc.perform(post("/api/v1/performance/goals").with(jwt().authorities(auth("performance.goal.manage.self")))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\" \"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/v1/performance/goals").with(jwt().authorities(auth("performance.goal.manage.self")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GoalDtos.CreateRequest("t".repeat(201), null, null))))
                .andExpect(status().isBadRequest());

        MvcResult created = mockMvc.perform(post("/api/v1/performance/goals").with(jwt().authorities(auth("performance.goal.manage.self")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new GoalDtos.CreateRequest("Ship it", "desc", "target"))))
                .andExpect(status().isCreated()).andReturn();
        GoalDtos.Response goal = objectMapper.readValue(created.getResponse().getContentAsString(), GoalDtos.Response.class);

        // Only the title changes; description and target stay.
        mockMvc.perform(patch("/api/v1/performance/goals/" + goal.id()).with(jwt().authorities(auth("performance.goal.manage.self")))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Ship it v2\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Ship it v2"))
                .andExpect(jsonPath("$.description").value("desc"))
                .andExpect(jsonPath("$.target").value("target"))
                .andExpect(jsonPath("$.status").value("OPEN"));
        // An unknown goal is a 404.
        mockMvc.perform(patch("/api/v1/performance/goals/" + UUID.randomUUID()).with(jwt().authorities(auth("performance.goal.manage.self")))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"x\"}"))
                .andExpect(status().isNotFound());
    }
}
