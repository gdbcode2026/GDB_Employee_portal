package com.growdigitalbridge.attendance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.growdigitalbridge.attendance.api.dto.AttendanceDtos;
import com.growdigitalbridge.attendance.api.dto.CorrectionDtos;
import com.growdigitalbridge.attendance.domain.CorrectionStatus;
import com.growdigitalbridge.attendance.repository.WfhRequestRepository;
import com.growdigitalbridge.attendance.api.dto.Decision;
import com.growdigitalbridge.attendance.api.dto.RegularizationDtos;
import com.growdigitalbridge.attendance.api.dto.WfhRequestDtos;
import com.growdigitalbridge.attendance.client.EmployeeClient;
import com.growdigitalbridge.attendance.client.LeaveClient;
import com.growdigitalbridge.attendance.client.OrganizationClient;
import com.growdigitalbridge.attendance.domain.AttendanceRecord;
import com.growdigitalbridge.attendance.repository.AttendanceRecordRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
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
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Exercises the real Flyway migration and JPA mappings against genuine PostgreSQL, and the
 * real security filter chain, while mocking only Employee/Organization Service (separate
 * services, not something this test should stand up). A real RabbitMQ container is required
 * too - not just Postgres - because the Spring context here includes a real
 * {@code @RabbitListener} bean ({@code LeaveEventListener}), which connects at context startup;
 * without an explicit broker, it would silently depend on whatever happens to be listening on
 * the host's default AMQP port, which is exactly the kind of environment-dependent flakiness
 * Testcontainers exists to avoid.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class AttendanceIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    @Container
    @ServiceConnection
    static RabbitMQContainer RABBITMQ = new RabbitMQContainer("rabbitmq:4.1-management-alpine");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private WfhRequestRepository wfhRepository;

    @MockitoBean
    private EmployeeClient employeeClient;

    @MockitoBean
    private OrganizationClient organizationClient;

    @MockitoBean
    private LeaveClient leaveClient;

    @Autowired
    private AttendanceRecordRepository recordRepository;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        when(leaveClient.approvedLeaveOverlap(any(), any(), any()))
                .thenReturn(LeaveClient.LeaveOverlap.NONE);
    }

    /*
     * Date-filter regression tests. A supplied from/to used to fail on real PostgreSQL with
     * "could not determine data type of parameter $2" (HTTP 500). Each test below owns a distinct
     * historical or far-future year, so records created by the other tests in this class (all on
     * or near today) can never fall inside an asserted range.
     */

    @Test
    void ownHistoryHonoursEveryCombinationOfDateAndStatusFilters() throws Exception {
        UUID self = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        for (int day = 1; day <= 5; day++) {
            AttendanceRecord record = seedRecord(self, LocalDate.of(2001, 3, day));
            if (day == 3) {
                record.finalizeRecord("test", Instant.now());
                recordRepository.save(record);
            }
        }
        seedRecord(other, LocalDate.of(2001, 3, 3));
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(self));
        String me = "/api/v1/attendance/me";

        // Neither bound: unchanged behaviour, newest first.
        assertThat(search("attendance.read.self", me))
                .containsExactly(row(self, "2001-03-05"), row(self, "2001-03-04"), row(self, "2001-03-03"),
                        row(self, "2001-03-02"), row(self, "2001-03-01"));
        // Both bounds, inclusive on each side.
        assertThat(search("attendance.read.self", me + "?from=2001-03-02&to=2001-03-04"))
                .containsExactly(row(self, "2001-03-04"), row(self, "2001-03-03"), row(self, "2001-03-02"));
        assertThat(search("attendance.read.self", me + "?from=2001-03-04"))
                .containsExactly(row(self, "2001-03-05"), row(self, "2001-03-04"));
        assertThat(search("attendance.read.self", me + "?to=2001-03-02"))
                .containsExactly(row(self, "2001-03-02"), row(self, "2001-03-01"));
        assertThat(search("attendance.read.self", me + "?from=2001-03-03&to=2001-03-03"))
                .containsExactly(row(self, "2001-03-03"));
        assertThat(search("attendance.read.self", me + "?from=2001-03-04&to=2001-03-02")).isEmpty();
        // Status filter, alone and combined with dates.
        assertThat(search("attendance.read.self", me + "?status=FINALIZED"))
                .containsExactly(row(self, "2001-03-03"));
        assertThat(search("attendance.read.self", me + "?status=DRAFT&from=2001-03-02&to=2001-03-04"))
                .containsExactly(row(self, "2001-03-04"), row(self, "2001-03-02"));
        assertThat(search("attendance.read.self", me + "?status=FINALIZED&from=2001-03-04")).isEmpty();

        // The collection endpoint with self scope stays restricted to the caller when dates are used.
        String list = "/api/v1/attendance";
        assertThat(search("attendance.read.self", list + "?from=2001-03-03&to=2001-03-03"))
                .containsExactly(row(self, "2001-03-03"));
        assertThat(search("attendance.read.self", list + "?employeeId=" + other + "&from=2001-03-01&to=2001-03-05"))
                .isEmpty();
    }

    @Test
    void teamScopedSearchWithDatesNeverReturnsEmployeesOutsideTheTeam() throws Exception {
        UUID manager = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        UUID outsider = UUID.randomUUID();
        for (int day = 1; day <= 3; day++) {
            seedRecord(member, LocalDate.of(2002, 5, day));
        }
        seedRecord(outsider, LocalDate.of(2002, 5, 2));
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(manager));
        when(organizationClient.resolveTeamScope(manager)).thenReturn(Set.of(member));
        String list = "/api/v1/attendance";

        assertThat(search("attendance.read.team", list))
                .containsExactly(row(member, "2002-05-03"), row(member, "2002-05-02"), row(member, "2002-05-01"));
        assertThat(search("attendance.read.team", list + "?from=2002-05-01&to=2002-05-02"))
                .containsExactly(row(member, "2002-05-02"), row(member, "2002-05-01"));
        assertThat(search("attendance.read.team", list + "?from=2002-05-02"))
                .containsExactly(row(member, "2002-05-03"), row(member, "2002-05-02"));
        assertThat(search("attendance.read.team", list + "?to=2002-05-01"))
                .containsExactly(row(member, "2002-05-01"));
        assertThat(search("attendance.read.team", list + "?employeeId=" + member + "&from=2002-05-02&to=2002-05-02"))
                .containsExactly(row(member, "2002-05-02"));
        assertThat(search("attendance.read.team", list + "?employeeId=" + outsider + "&from=2002-05-01&to=2002-05-03"))
                .isEmpty();
    }

    @Test
    void organisationWideSearchHonoursEveryCombinationOfDateFilters() throws Exception {
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        seedRecord(first, LocalDate.of(1990, 1, 1));
        seedRecord(first, LocalDate.of(1990, 1, 2));
        seedRecord(second, LocalDate.of(1990, 1, 3));
        seedRecord(first, LocalDate.of(2090, 1, 1));
        seedRecord(second, LocalDate.of(2090, 1, 2));
        String list = "/api/v1/attendance";

        assertThat(search("attendance.read.all", list + "?size=200"))
                .contains(row(first, "1990-01-01"), row(first, "1990-01-02"), row(second, "1990-01-03"),
                        row(first, "2090-01-01"), row(second, "2090-01-02"));
        assertThat(search("attendance.read.all", list + "?from=1990-01-02&to=1990-01-03"))
                .containsExactly(row(second, "1990-01-03"), row(first, "1990-01-02"));
        assertThat(search("attendance.read.all", list + "?from=2090-01-01"))
                .containsExactly(row(second, "2090-01-02"), row(first, "2090-01-01"));
        assertThat(search("attendance.read.all", list + "?to=1990-01-02"))
                .containsExactly(row(first, "1990-01-02"), row(first, "1990-01-01"));
        assertThat(search("attendance.read.all", list + "?status=DRAFT&to=1990-01-03"))
                .containsExactly(row(second, "1990-01-03"), row(first, "1990-01-02"), row(first, "1990-01-01"));
        // read.all with an employeeId goes through the scoped query.
        assertThat(search("attendance.read.all", list + "?employeeId=" + second + "&from=1990-01-01&to=2090-12-31"))
                .containsExactly(row(second, "2090-01-02"), row(second, "1990-01-03"));
    }

    private AttendanceRecord seedRecord(UUID employeeRef, LocalDate workDate) {
        Instant checkIn = workDate.atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(9 * 3600);
        return recordRepository.save(new AttendanceRecord(UUID.randomUUID(), employeeRef, workDate, checkIn, "test", Instant.now()));
    }

    private static String row(UUID employeeRef, String workDate) {
        return employeeRef + "|" + workDate;
    }

    /** Performs a real GET through the security chain and returns each item as "employeeRef|workDate". */
    private List<String> search(String authority, String url) throws Exception {
        MvcResult result = mockMvc.perform(get(url).with(jwt().authorities(new SimpleGrantedAuthority(authority))))
                .andExpect(status().isOk())
                .andReturn();
        List<String> rows = new ArrayList<>();
        objectMapper.readTree(result.getResponse().getContentAsString()).get("items")
                .forEach(item -> rows.add(item.get("employeeRef").asText() + "|" + item.get("workDate").asText()));
        return rows;
    }

    @Test
    void checkInThenCheckOutLifecycleAndDuplicateGuardsWorkEndToEnd() throws Exception {
        UUID employeeId = UUID.randomUUID();
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(employeeId));

        mockMvc.perform(post("/api/v1/attendance/check-ins")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.create.self"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.employeeRef").value(employeeId.toString()))
                .andExpect(jsonPath("$.checkOutAt").doesNotExist());

        mockMvc.perform(post("/api/v1/attendance/check-ins")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.create.self"))))
                .andExpect(status().isConflict());

        mockMvc.perform(post("/api/v1/attendance/check-outs")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.create.self"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.checkOutAt").exists());

        mockMvc.perform(post("/api/v1/attendance/check-outs")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.create.self"))))
                .andExpect(status().isConflict());
    }

    @Test
    void finalizeIsAuthorizedOnlyThroughOrganizationServiceTeamScope() throws Exception {
        UUID employeeId = UUID.randomUUID();
        UUID managerId = UUID.randomUUID();
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(employeeId));

        MvcResult created = mockMvc.perform(post("/api/v1/attendance/check-ins")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.create.self"))))
                .andExpect(status().isOk()).andReturn();
        AttendanceDtos.Response record = objectMapper.readValue(created.getResponse().getContentAsString(), AttendanceDtos.Response.class);

        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(managerId));
        when(organizationClient.resolveTeamScope(managerId)).thenReturn(Set.of());

        // Organization Service does not include this employee in the manager's scope, so
        // finalize must be denied (masked as not-found) even though the caller holds the
        // finalize authority - proving scope comes only from Organization Service.
        mockMvc.perform(post("/api/v1/attendance/" + record.id() + "/finalize")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.finalize.team"))))
                .andExpect(status().isNotFound());

        when(organizationClient.resolveTeamScope(managerId)).thenReturn(Set.of(employeeId));

        mockMvc.perform(post("/api/v1/attendance/" + record.id() + "/finalize")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.finalize.team"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FINALIZED"));

        mockMvc.perform(post("/api/v1/attendance/" + record.id() + "/finalize")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.finalize.team"))))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void wfhRequestCreateAndDirectDecisionLifecycle() throws Exception {
        UUID employeeId = UUID.randomUUID();
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(employeeId));

        var createRequest = new WfhRequestDtos.CreateRequest(LocalDate.now(), LocalDate.now().plusDays(1), "Home network setup");
        MvcResult created = mockMvc.perform(post("/api/v1/attendance/wfh-requests")
                        .with(jwt().authorities(new SimpleGrantedAuthority("wfh.create.self")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createRequest)))
                .andExpect(status().isCreated()).andReturn();
        WfhRequestDtos.Response wfh = objectMapper.readValue(created.getResponse().getContentAsString(), WfhRequestDtos.Response.class);

        // Nobody may decide their own request, so a different person is the caller for the decision.
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(UUID.randomUUID()));
        mockMvc.perform(post("/api/v1/attendance/wfh-requests/" + wfh.id() + "/decisions")
                        .with(jwt().authorities(new SimpleGrantedAuthority("wfh.approve.all")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new WfhRequestDtos.DecisionRequest(Decision.APPROVED))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));

        mockMvc.perform(post("/api/v1/attendance/wfh-requests/" + wfh.id() + "/decisions")
                        .with(jwt().authorities(new SimpleGrantedAuthority("wfh.approve.all")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new WfhRequestDtos.DecisionRequest(Decision.APPROVED))))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void regularizationApprovalCorrectsTheUnderlyingAttendanceRecordEvenWhenNoneExisted() throws Exception {
        UUID employeeId = UUID.randomUUID();
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(employeeId));
        LocalDate workDate = LocalDate.now().minusDays(3);
        Instant correctedCheckIn = workDate.atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(9 * 3600);
        Instant correctedCheckOut = workDate.atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(18 * 3600);

        var createRequest = new RegularizationDtos.CreateRequest(workDate, correctedCheckIn, correctedCheckOut, "Forgot to check in");
        MvcResult created = mockMvc.perform(post("/api/v1/attendance/regularizations")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.regularize.self")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createRequest)))
                .andExpect(status().isCreated()).andReturn();
        RegularizationDtos.Response regularization = objectMapper.readValue(created.getResponse().getContentAsString(), RegularizationDtos.Response.class);

        // Nobody may decide their own request, so a different person is the caller for the decision.
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(UUID.randomUUID()));
        mockMvc.perform(post("/api/v1/attendance/regularizations/" + regularization.id() + "/decisions")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.regularize.approve.all")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegularizationDtos.DecisionRequest(Decision.APPROVED))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));

        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(employeeId));
        mockMvc.perform(get("/api/v1/attendance/me")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.read.self"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].checkInAt").exists())
                .andExpect(jsonPath("$.items[0].checkOutAt").exists());
    }

    /*
     * Phase A: nobody approves or finalizes their own request or record.
     */

    private void actAs(UUID employeeRef) {
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(employeeRef));
    }

    private RegularizationDtos.Response submitRegularization(UUID employee, LocalDate workDate) throws Exception {
        actAs(employee);
        MvcResult created = mockMvc.perform(post("/api/v1/attendance/regularizations")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.regularize.self")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegularizationDtos.CreateRequest(workDate,
                                workDate.atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(9 * 3600), null, "Phase A self-approval test"))))
                .andExpect(status().isCreated()).andReturn();
        return objectMapper.readValue(created.getResponse().getContentAsString(), RegularizationDtos.Response.class);
    }

    @Test
    void nobodyCanDecideTheirOwnRegularization_evenWithOrganizationWideApproval() throws Exception {
        UUID employee = UUID.randomUUID();
        RegularizationDtos.Response request = submitRegularization(employee, LocalDate.now().minusDays(20));

        actAs(employee);
        for (String authority : new String[] {"attendance.regularize.approve.all", "attendance.regularize.approve.team"}) {
            mockMvc.perform(post("/api/v1/attendance/regularizations/" + request.id() + "/decisions")
                            .with(jwt().authorities(new SimpleGrantedAuthority(authority)))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(new RegularizationDtos.DecisionRequest(Decision.APPROVED))))
                    .andExpect(status().isForbidden());
        }
        // someone else can
        actAs(UUID.randomUUID());
        mockMvc.perform(post("/api/v1/attendance/regularizations/" + request.id() + "/decisions")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.regularize.approve.all")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegularizationDtos.DecisionRequest(Decision.APPROVED))))
                .andExpect(status().isOk());
    }

    @Test
    void nobodyCanDecideTheirOwnWfhRequest() throws Exception {
        UUID employee = UUID.randomUUID();
        actAs(employee);
        MvcResult created = mockMvc.perform(post("/api/v1/attendance/wfh-requests")
                        .with(jwt().authorities(new SimpleGrantedAuthority("wfh.create.self")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new WfhRequestDtos.CreateRequest(LocalDate.now().plusDays(40), LocalDate.now().plusDays(41), "Phase A"))))
                .andExpect(status().isCreated()).andReturn();
        WfhRequestDtos.Response wfh = objectMapper.readValue(created.getResponse().getContentAsString(), WfhRequestDtos.Response.class);

        mockMvc.perform(post("/api/v1/attendance/wfh-requests/" + wfh.id() + "/decisions")
                        .with(jwt().authorities(new SimpleGrantedAuthority("wfh.approve.all")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new WfhRequestDtos.DecisionRequest(Decision.APPROVED))))
                .andExpect(status().isForbidden());
    }

    @Test
    void nobodyCanFinalizeTheirOwnAttendanceRecord() throws Exception {
        UUID employee = UUID.randomUUID();
        actAs(employee);
        MvcResult checkedIn = mockMvc.perform(post("/api/v1/attendance/check-ins")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.create.self"))))
                .andExpect(status().isOk()).andReturn();
        AttendanceDtos.Response record = objectMapper.readValue(checkedIn.getResponse().getContentAsString(), AttendanceDtos.Response.class);

        mockMvc.perform(post("/api/v1/attendance/" + record.id() + "/finalize")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.finalize.team"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void theStatusFilterListsOnlyPendingRequestsForTheApprovalsPage() throws Exception {
        UUID employee = UUID.randomUUID();
        RegularizationDtos.Response pending = submitRegularization(employee, LocalDate.now().minusDays(30));
        RegularizationDtos.Response decided = submitRegularization(employee, LocalDate.now().minusDays(31));
        actAs(UUID.randomUUID());
        mockMvc.perform(post("/api/v1/attendance/regularizations/" + decided.id() + "/decisions")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.regularize.approve.all")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegularizationDtos.DecisionRequest(Decision.REJECTED))))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/attendance/regularizations?status=SUBMITTED&size=200")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.read.all"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id=='" + pending.id() + "')]").isNotEmpty())
                .andExpect(jsonPath("$.items[?(@.id=='" + decided.id() + "')]").isEmpty())
                .andExpect(jsonPath("$.items[?(@.status!='SUBMITTED')]").isEmpty());
        mockMvc.perform(get("/api/v1/attendance/regularizations?status=BOGUS")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.read.all"))))
                .andExpect(status().isBadRequest());
    }

    /*
     * Phase B: overlapping work-from-home requests.
     */

    private org.springframework.test.web.servlet.ResultActions submitWfh(UUID employee, LocalDate start, LocalDate end) throws Exception {
        actAs(employee);
        return mockMvc.perform(post("/api/v1/attendance/wfh-requests")
                .with(jwt().authorities(new SimpleGrantedAuthority("wfh.create.self")))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new WfhRequestDtos.CreateRequest(start, end, "Phase B"))));
    }

    private WfhRequestDtos.Response readWfh(org.springframework.test.web.servlet.ResultActions actions) throws Exception {
        return objectMapper.readValue(actions.andReturn().getResponse().getContentAsString(), WfhRequestDtos.Response.class);
    }

    private org.springframework.test.web.servlet.ResultActions decideWfh(UUID approver, UUID id, Decision decision) throws Exception {
        actAs(approver);
        return mockMvc.perform(post("/api/v1/attendance/wfh-requests/" + id + "/decisions")
                .with(jwt().authorities(new SimpleGrantedAuthority("wfh.approve.all")))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new WfhRequestDtos.DecisionRequest(decision))));
    }

    @Test
    void overlappingWfhRequestsForOneEmployeeAreRefused_butOthersAndFreeDaysAreNot() throws Exception {
        UUID employee = UUID.randomUUID();
        LocalDate day = LocalDate.now().plusDays(300);
        submitWfh(employee, day, day.plusDays(2)).andExpect(status().isCreated());
        submitWfh(employee, day, day.plusDays(2)).andExpect(status().isConflict());
        submitWfh(employee, day.plusDays(2), day.plusDays(4)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("already covers")));
        submitWfh(employee, day.plusDays(1), day.plusDays(1)).andExpect(status().isConflict());
        submitWfh(employee, day.plusDays(3), day.plusDays(3)).andExpect(status().isCreated());
        submitWfh(employee, day.minusDays(1), day.minusDays(1)).andExpect(status().isCreated());
        submitWfh(UUID.randomUUID(), day, day.plusDays(2)).andExpect(status().isCreated());
    }

    @Test
    void rejectedWfhRequestsDoNotBlockNewOnes() throws Exception {
        UUID employee = UUID.randomUUID();
        LocalDate day = LocalDate.now().plusDays(320);
        WfhRequestDtos.Response first = readWfh(submitWfh(employee, day, day).andExpect(status().isCreated()));
        decideWfh(UUID.randomUUID(), first.id(), Decision.REJECTED).andExpect(status().isOk());
        submitWfh(employee, day, day).andExpect(status().isCreated());
    }

    @Test
    void simultaneousWfhRequestsForTheSameDaysLetExactlyOneThrough() throws Exception {
        UUID employee = UUID.randomUUID();
        LocalDate day = LocalDate.now().plusDays(330);
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(employee));
        var pool = java.util.concurrent.Executors.newFixedThreadPool(6);
        try {
            List<java.util.concurrent.Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                results.add(pool.submit(() -> submitWfh(employee, day, day).andReturn().getResponse().getStatus()));
            }
            List<Integer> statuses = new ArrayList<>();
            for (var result : results) {
                statuses.add(result.get());
            }
            assertThat(statuses).filteredOn(code -> code == 201).hasSize(1);
            assertThat(statuses).filteredOn(code -> code == 409).hasSize(5);
        } finally {
            pool.shutdown();
        }
    }

    @Test
    void approvingAWfhRequestRechecksOverlap() throws Exception {
        UUID employee = UUID.randomUUID();
        LocalDate day = LocalDate.now().plusDays(340);
        WfhRequestDtos.Response first = readWfh(submitWfh(employee, day, day.plusDays(1)).andExpect(status().isCreated()));
        // a second request for the same days that got in some other way (for example data from before this rule)
        com.growdigitalbridge.attendance.domain.WfhRequest sneaked = new com.growdigitalbridge.attendance.domain.WfhRequest(
                UUID.randomUUID(), employee, day.plusDays(1), day.plusDays(2), "legacy", "test", java.time.Instant.now());
        wfhRepository.save(sneaked);

        decideWfh(UUID.randomUUID(), sneaked.getId(), Decision.APPROVED).andExpect(status().isConflict());
        decideWfh(UUID.randomUUID(), first.id(), Decision.REJECTED).andExpect(status().isOk());
        decideWfh(UUID.randomUUID(), sneaked.getId(), Decision.APPROVED).andExpect(status().isOk());
    }

    @Test
    void approvedOverlapEndpointAnswersOnlyForAuthorizedCallers() throws Exception {
        UUID employee = UUID.randomUUID();
        LocalDate day = LocalDate.now().plusDays(350);
        WfhRequestDtos.Response wfh = readWfh(submitWfh(employee, day, day.plusDays(1)).andExpect(status().isCreated()));
        String query = "?employeeId=" + employee + "&from=" + day.plusDays(1) + "&to=" + day.plusDays(3);

        // a SUBMITTED request is not approved work from home yet
        actAs(employee);
        mockMvc.perform(get("/api/v1/attendance/wfh-requests/approved-overlap" + query)
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.create.self"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.overlaps").value(false));

        decideWfh(UUID.randomUUID(), wfh.id(), Decision.APPROVED).andExpect(status().isOk());
        actAs(employee);
        mockMvc.perform(get("/api/v1/attendance/wfh-requests/approved-overlap" + query)
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.create.self"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.overlaps").value(true))
                .andExpect(jsonPath("$.startDate").value(day.toString()));
        mockMvc.perform(get("/api/v1/attendance/wfh-requests/approved-overlap?employeeId=" + employee + "&from=" + day.plusDays(5) + "&to=" + day.plusDays(6))
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.create.self"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.overlaps").value(false));

        // someone else may not ask about this employee, unless they approve leave for everyone
        actAs(UUID.randomUUID());
        mockMvc.perform(get("/api/v1/attendance/wfh-requests/approved-overlap" + query)
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.create.self"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/attendance/wfh-requests/approved-overlap" + query)
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.approve.all"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.overlaps").value(true));
        // no permission at all, and no login
        mockMvc.perform(get("/api/v1/attendance/wfh-requests/approved-overlap" + query)
                        .with(jwt().authorities(new SimpleGrantedAuthority("expense.read.self"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/attendance/wfh-requests/approved-overlap" + query)).andExpect(status().isUnauthorized());
        // an upside-down range is refused
        actAs(employee);
        mockMvc.perform(get("/api/v1/attendance/wfh-requests/approved-overlap?employeeId=" + employee + "&from=" + day.plusDays(3) + "&to=" + day)
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.create.self"))))
                .andExpect(status().isUnprocessableEntity());
    }

    /*
     * Phase C: finalized attendance is changed only by an approved correction.
     */

    private static Instant at(LocalDate day, int hour) {
        return day.atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(hour * 3600L);
    }

    private AttendanceRecord finalizedDay(UUID employee, LocalDate day) {
        AttendanceRecord record = new AttendanceRecord(UUID.randomUUID(), employee, day, at(day, 9), "test", Instant.now());
        record.checkOut(at(day, 18), "test", Instant.now());
        record.finalizeRecord("test", Instant.now());
        return recordRepository.save(record);
    }

    private org.springframework.test.web.servlet.ResultActions requestCorrection(UUID employee, LocalDate day, Instant in, Instant out) throws Exception {
        actAs(employee);
        return mockMvc.perform(post("/api/v1/attendance/corrections")
                .with(jwt().authorities(new SimpleGrantedAuthority("attendance.regularize.self")))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new CorrectionDtos.CreateRequest(day, in, out, "Badge reader was down"))));
    }

    private CorrectionDtos.Response readCorrection(org.springframework.test.web.servlet.ResultActions actions) throws Exception {
        return objectMapper.readValue(actions.andReturn().getResponse().getContentAsString(), CorrectionDtos.Response.class);
    }

    private org.springframework.test.web.servlet.ResultActions decideCorrection(UUID approver, String authority, UUID id, Decision decision) throws Exception {
        actAs(approver);
        return mockMvc.perform(post("/api/v1/attendance/corrections/" + id + "/decisions")
                .with(jwt().authorities(new SimpleGrantedAuthority(authority)))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new CorrectionDtos.DecisionRequest(decision))));
    }

    private int correctionEvents(UUID correctionId) {
        return jdbc.queryForObject("select count(*) from outbox_events where event_type = 'attendance.correction-approved.v1' and aggregate_id = ?",
                Integer.class, correctionId);
    }

    @Test
    void aFinalizedDayCannotBeChangedByRegularizationOrCheckOut() throws Exception {
        UUID employee = UUID.randomUUID();
        LocalDate day = LocalDate.of(2002, 4, 1);
        finalizedDay(employee, day);

        actAs(employee);
        mockMvc.perform(post("/api/v1/attendance/regularizations")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.regularize.self")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegularizationDtos.CreateRequest(day, at(day, 10), null, "late"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("attendance correction")));

        // a regularization sent before the day was finalized cannot be approved afterwards
        LocalDate later = LocalDate.of(2002, 4, 2);
        AttendanceRecord draft = seedRecord(employee, later);
        RegularizationDtos.Response pending = submitRegularization(employee, later);
        draft = recordRepository.findById(draft.getId()).orElseThrow();
        draft.finalizeRecord("test", Instant.now());
        recordRepository.save(draft);
        Instant before = recordRepository.findById(draft.getId()).orElseThrow().getCheckInAt();
        actAs(UUID.randomUUID());
        mockMvc.perform(post("/api/v1/attendance/regularizations/" + pending.id() + "/decisions")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.regularize.approve.all")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegularizationDtos.DecisionRequest(Decision.APPROVED))))
                .andExpect(status().isConflict());
        assertThat(recordRepository.findById(draft.getId()).orElseThrow().getCheckInAt()).isEqualTo(before);

        // today's record, finalized before check-out, cannot be checked out any more
        UUID today = UUID.randomUUID();
        AttendanceRecord open = new AttendanceRecord(UUID.randomUUID(), today, LocalDate.now(ZoneOffset.UTC), Instant.now(), "test", Instant.now());
        open.finalizeRecord("test", Instant.now());
        recordRepository.save(open);
        actAs(today);
        mockMvc.perform(post("/api/v1/attendance/check-outs")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.create.self"))))
                .andExpect(status().isConflict());
        assertThat(recordRepository.findById(open.getId()).orElseThrow().getCheckOutAt()).isNull();
    }

    @Test
    void anApprovedCorrectionKeepsTheOriginalValuesUpdatesTheDayAndPublishesOneEvent() throws Exception {
        UUID employee = UUID.randomUUID();
        UUID manager = UUID.randomUUID();
        LocalDate day = LocalDate.of(2002, 5, 1);
        AttendanceRecord record = finalizedDay(employee, day);
        when(organizationClient.resolveTeamScope(manager)).thenReturn(Set.of(employee));
        when(organizationClient.isDirectManager(manager, employee)).thenReturn(true);

        CorrectionDtos.Response correction = readCorrection(requestCorrection(employee, day, at(day, 8), null).andExpect(status().isCreated()));
        assertThat(correction.status()).isEqualTo(CorrectionStatus.SUBMITTED);
        assertThat(correction.originalCheckInAt()).isEqualTo(at(day, 9));
        assertThat(correction.originalCheckOutAt()).isEqualTo(at(day, 18));
        assertThat(correction.requestedBy()).isNotBlank();
        // asking changes nothing yet
        assertThat(recordRepository.findById(record.getId()).orElseThrow().getCheckInAt()).isEqualTo(at(day, 9));
        // only one correction can wait per day
        requestCorrection(employee, day, at(day, 7), null).andExpect(status().isConflict());

        // nobody approves their own, not even with organization-wide approval
        decideCorrection(employee, "attendance.regularize.approve.all", correction.id(), Decision.APPROVED).andExpect(status().isForbidden());
        // someone who does not manage the employee cannot see it
        decideCorrection(UUID.randomUUID(), "attendance.regularize.approve.team", correction.id(), Decision.APPROVED).andExpect(status().isNotFound());

        CorrectionDtos.Response approved = readCorrection(
                decideCorrection(manager, "attendance.regularize.approve.team", correction.id(), Decision.APPROVED).andExpect(status().isOk()));
        assertThat(approved.status()).isEqualTo(CorrectionStatus.APPROVED);
        assertThat(approved.decidedBy()).isNotBlank();
        assertThat(approved.decidedAt()).isNotNull();
        assertThat(approved.originalCheckInAt()).isEqualTo(at(day, 9));

        AttendanceRecord corrected = recordRepository.findById(record.getId()).orElseThrow();
        assertThat(corrected.getCheckInAt()).isEqualTo(at(day, 8));
        assertThat(corrected.getCheckOutAt()).isEqualTo(at(day, 18));
        assertThat(corrected.getStatus().name()).isEqualTo("FINALIZED");

        assertThat(correctionEvents(correction.id())).isEqualTo(1);
        var payload = objectMapper.readTree(jdbc.queryForObject("select payload::text from outbox_events where aggregate_id = ?", String.class, correction.id()));
        assertThat(payload.get("employeeId").asText()).isEqualTo(employee.toString());
        assertThat(payload.get("attendanceId").asText()).isEqualTo(record.getId().toString());
        assertThat(payload.get("workDate").asText()).isEqualTo(day.toString());
        assertThat(payload.get("originalCheckInAt").asText()).isEqualTo(at(day, 9).toString());
        assertThat(payload.get("correctedCheckInAt").asText()).isEqualTo(at(day, 8).toString());

        // decided once only
        decideCorrection(manager, "attendance.regularize.approve.team", correction.id(), Decision.APPROVED).andExpect(status().isUnprocessableEntity());
        assertThat(correctionEvents(correction.id())).isEqualTo(1);

        // a second correction starts from the corrected values; the first one still holds the very first values
        CorrectionDtos.Response second = readCorrection(requestCorrection(employee, day, null, at(day, 19)).andExpect(status().isCreated()));
        assertThat(second.originalCheckInAt()).isEqualTo(at(day, 8));
        decideCorrection(UUID.randomUUID(), "attendance.regularize.approve.all", second.id(), Decision.APPROVED).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select original_check_in_at = ? from attendance_corrections where id = ?", Boolean.class,
                java.sql.Timestamp.from(at(day, 9)), correction.id())).isTrue();
    }

    @Test
    void rejectedCorrectionsLeaveTheDayUntouched_andOnlyFinalizedDaysCanBeCorrected() throws Exception {
        UUID employee = UUID.randomUUID();
        LocalDate day = LocalDate.of(2002, 6, 1);
        AttendanceRecord record = finalizedDay(employee, day);

        CorrectionDtos.Response correction = readCorrection(requestCorrection(employee, day, at(day, 8), at(day, 17)).andExpect(status().isCreated()));
        decideCorrection(UUID.randomUUID(), "attendance.regularize.approve.all", correction.id(), Decision.REJECTED).andExpect(status().isOk());
        AttendanceRecord after = recordRepository.findById(record.getId()).orElseThrow();
        assertThat(after.getCheckInAt()).isEqualTo(at(day, 9));
        assertThat(after.getCheckOutAt()).isEqualTo(at(day, 18));
        assertThat(correctionEvents(correction.id())).isZero();

        // not finalized yet, no record at all, and no time given
        LocalDate draftDay = LocalDate.of(2002, 6, 2);
        seedRecord(employee, draftDay);
        requestCorrection(employee, draftDay, at(draftDay, 8), null).andExpect(status().isUnprocessableEntity());
        requestCorrection(employee, LocalDate.of(2002, 6, 3), at(day, 8), null).andExpect(status().isNotFound());
        requestCorrection(employee, day, null, null).andExpect(status().isUnprocessableEntity());
    }

    @Test
    void aCorrectionIsRefusedWhenTheDayChangedAfterItWasRequested() throws Exception {
        UUID employee = UUID.randomUUID();
        LocalDate day = LocalDate.of(2002, 7, 1);
        AttendanceRecord record = finalizedDay(employee, day);
        CorrectionDtos.Response correction = readCorrection(requestCorrection(employee, day, at(day, 8), null).andExpect(status().isCreated()));

        jdbc.execute("alter table attendance_records disable trigger trg_attendance_records_finalized_guard");
        try {
            jdbc.update("update attendance_records set check_out_at = ?, version = version + 1 where id = ?", java.sql.Timestamp.from(at(day, 20)), record.getId());
        } finally {
            jdbc.execute("alter table attendance_records enable trigger trg_attendance_records_finalized_guard");
        }
        decideCorrection(UUID.randomUUID(), "attendance.regularize.approve.all", correction.id(), Decision.APPROVED).andExpect(status().isConflict());
        assertThat(recordRepository.findById(record.getId()).orElseThrow().getCheckInAt()).isEqualTo(at(day, 9));
        assertThat(correctionEvents(correction.id())).isZero();
    }

    @Test
    void theDatabaseItselfRefusesToEditOrDeleteTheCorrectionLedger() throws Exception {
        UUID employee = UUID.randomUUID();
        LocalDate day = LocalDate.of(2002, 8, 1);
        finalizedDay(employee, day);
        CorrectionDtos.Response correction = readCorrection(requestCorrection(employee, day, at(day, 8), null).andExpect(status().isCreated()));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update("update attendance_corrections set original_check_in_at = now() where id = ?", correction.id()))
                .hasMessageContaining("cannot be changed after submission");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update("delete from attendance_corrections where id = ?", correction.id()))
                .hasMessageContaining("cannot be deleted");
        decideCorrection(UUID.randomUUID(), "attendance.regularize.approve.all", correction.id(), Decision.REJECTED).andExpect(status().isOk());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update("update attendance_corrections set status = 'APPROVED' where id = ?", correction.id()))
                .hasMessageContaining("decided attendance correction cannot be changed");
    }

    @Test
    void correctionEndpointsEnforcePermissionsAndListingScope() throws Exception {
        UUID employee = UUID.randomUUID();
        LocalDate day = LocalDate.of(2002, 9, 1);
        finalizedDay(employee, day);
        CorrectionDtos.Response correction = readCorrection(requestCorrection(employee, day, at(day, 8), null).andExpect(status().isCreated()));
        String body = objectMapper.writeValueAsString(new CorrectionDtos.CreateRequest(day, at(day, 8), null, "x"));

        mockMvc.perform(post("/api/v1/attendance/corrections").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/attendance/corrections").with(jwt().authorities(new SimpleGrantedAuthority("attendance.read.self")))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        decideCorrection(UUID.randomUUID(), "attendance.regularize.self", correction.id(), Decision.APPROVED).andExpect(status().isForbidden());

        actAs(employee);
        mockMvc.perform(get("/api/v1/attendance/corrections?status=SUBMITTED&size=200")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.read.self"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id=='" + correction.id() + "')]").isNotEmpty());
        actAs(UUID.randomUUID());
        mockMvc.perform(get("/api/v1/attendance/corrections").with(jwt().authorities(new SimpleGrantedAuthority("attendance.read.self"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        mockMvc.perform(get("/api/v1/attendance/corrections").with(jwt().authorities(new SimpleGrantedAuthority("expense.read.self"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void organisationWideFinalizersCoverEveryoneButThemselves() throws Exception {
        UUID employee = UUID.randomUUID();
        UUID hr = UUID.randomUUID();
        AttendanceRecord record = seedRecord(employee, LocalDate.of(2003, 1, 1));
        AttendanceRecord own = seedRecord(hr, LocalDate.of(2003, 1, 1));

        // team permission does not reach someone outside the reporting subtree
        finalizeAs(hr, "attendance.finalize.team", record.getId()).andExpect(status().isNotFound());
        finalizeAs(hr, "attendance.finalize.all", own.getId()).andExpect(status().isForbidden());
        finalizeAs(hr, "attendance.read.all", record.getId()).andExpect(status().isForbidden());
        finalizeAs(hr, "attendance.finalize.all", record.getId()).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FINALIZED"));
        assertThat(recordRepository.findById(own.getId()).orElseThrow().getStatus().name()).isEqualTo("DRAFT");
    }

    @Test
    void anExceptionalOverrideNeedsAReasonKeepsTheOriginalValuesAndIsAudited() throws Exception {
        UUID employee = UUID.randomUUID();
        UUID superAdmin = UUID.randomUUID();
        LocalDate day = LocalDate.of(2003, 2, 1);
        AttendanceRecord record = finalizedDay(employee, day);

        overrideAs(superAdmin, "attendance.finalize.all", record.getId(), at(day, 8), null, "x").andExpect(status().isForbidden());
        overrideAs(superAdmin, "attendance.override.all", record.getId(), at(day, 8), null, "  ").andExpect(status().isBadRequest());
        overrideAs(superAdmin, "attendance.override.all", record.getId(), null, null, "x").andExpect(status().isUnprocessableEntity());
        overrideAs(superAdmin, "attendance.override.all", record.getId(), null, at(day, 8), "x").andExpect(status().isUnprocessableEntity());
        overrideAs(employee, "attendance.override.all", record.getId(), at(day, 8), null, "own day").andExpect(status().isForbidden());
        overrideAs(superAdmin, "attendance.override.all", UUID.randomUUID(), at(day, 8), null, "x").andExpect(status().isNotFound());
        AttendanceRecord draft = seedRecord(employee, LocalDate.of(2003, 2, 2));
        overrideAs(superAdmin, "attendance.override.all", draft.getId(), at(day, 8), null, "x").andExpect(status().isUnprocessableEntity());
        assertThat(recordRepository.findById(record.getId()).orElseThrow().getCheckInAt()).isEqualTo(at(day, 9));

        CorrectionDtos.Response override = readCorrection(
                overrideAs(superAdmin, "attendance.override.all", record.getId(), at(day, 8), null, "badge reader fault").andExpect(status().isOk()));
        assertThat(override.exceptionalOverride()).isTrue();
        assertThat(override.status()).isEqualTo(CorrectionStatus.APPROVED);
        assertThat(override.originalCheckInAt()).isEqualTo(at(day, 9));
        assertThat(override.reason()).isEqualTo("badge reader fault");
        AttendanceRecord after = recordRepository.findById(record.getId()).orElseThrow();
        assertThat(after.getCheckInAt()).isEqualTo(at(day, 8));
        assertThat(after.getCheckOutAt()).isEqualTo(at(day, 18));
        assertThat(after.getStatus().name()).isEqualTo("FINALIZED");

        assertThat(correctionEvents(override.id())).isEqualTo(1);
        var audit = objectMapper.readTree(jdbc.queryForObject(
                "select payload::text from outbox_events where aggregate_id = ? and event_type = 'attendance.override-applied.v1'",
                String.class, override.id()));
        assertThat(audit.get("reason").asText()).isEqualTo("badge reader fault");
        assertThat(audit.get("approvedBy").asText()).isNotBlank();
        assertThat(audit.get("originalCheckInAt").asText()).isEqualTo(at(day, 9).toString());
        assertThat(audit.get("correctedCheckInAt").asText()).isEqualTo(at(day, 8).toString());

        // a waiting correction must be decided before the day can be overridden
        requestCorrection(employee, day, null, at(day, 19)).andExpect(status().isCreated());
        overrideAs(superAdmin, "attendance.override.all", record.getId(), at(day, 7), null, "x").andExpect(status().isConflict());
    }

    @Test
    void theDatabaseItselfProtectsFinalizedDays() {
        UUID employee = UUID.randomUUID();
        LocalDate day = LocalDate.of(2003, 3, 1);
        AttendanceRecord record = finalizedDay(employee, day);

        for (String statement : new String[] {
                "update attendance_records set check_in_at = now() where id = ?",
                "update attendance_records set status = 'DRAFT' where id = ?",
                "delete from attendance_records where id = ?"}) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(statement, record.getId()))
                    .hasMessageContaining("finalized attendance record");
        }
        AttendanceRecord after = recordRepository.findById(record.getId()).orElseThrow();
        assertThat(after.getCheckInAt()).isEqualTo(at(day, 9));
        assertThat(after.getStatus().name()).isEqualTo("FINALIZED");
    }

    @Test
    void aSkipLevelManagerCannotDecideACorrection() throws Exception {
        UUID employee = UUID.randomUUID();
        UUID skipLevel = UUID.randomUUID();
        LocalDate day = LocalDate.of(2003, 4, 1);
        finalizedDay(employee, day);
        when(organizationClient.resolveTeamScope(skipLevel)).thenReturn(Set.of(employee));
        CorrectionDtos.Response correction = readCorrection(requestCorrection(employee, day, at(day, 8), null).andExpect(status().isCreated()));

        decideCorrection(skipLevel, "attendance.regularize.approve.team", correction.id(), Decision.APPROVED).andExpect(status().isForbidden());
        assertThat(correctionEvents(correction.id())).isZero();
    }

    private org.springframework.test.web.servlet.ResultActions finalizeAs(UUID actor, String authority, UUID recordId) throws Exception {
        actAs(actor);
        return mockMvc.perform(post("/api/v1/attendance/" + recordId + "/finalize")
                .with(jwt().authorities(new SimpleGrantedAuthority(authority))));
    }

    private org.springframework.test.web.servlet.ResultActions overrideAs(UUID actor, String authority, UUID recordId,
                                                                           Instant checkIn, Instant checkOut, String reason) throws Exception {
        actAs(actor);
        return mockMvc.perform(post("/api/v1/attendance/" + recordId + "/override")
                .with(jwt().authorities(new SimpleGrantedAuthority(authority)))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new CorrectionDtos.OverrideRequest(checkIn, checkOut, reason))));
    }
}
