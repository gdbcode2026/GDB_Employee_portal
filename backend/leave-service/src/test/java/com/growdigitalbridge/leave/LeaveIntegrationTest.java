package com.growdigitalbridge.leave;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.growdigitalbridge.leave.api.dto.Decision;
import com.growdigitalbridge.leave.api.dto.LeaveBalanceDtos;
import com.growdigitalbridge.leave.api.dto.LeaveRequestDtos;
import com.growdigitalbridge.leave.api.dto.LeaveTypeDtos;
import com.growdigitalbridge.leave.client.AttendanceClient;
import com.growdigitalbridge.leave.client.EmployeeClient;
import com.growdigitalbridge.leave.client.OrganizationClient;
import com.growdigitalbridge.leave.domain.DayPart;
import com.growdigitalbridge.leave.domain.EscalationStatus;
import com.growdigitalbridge.leave.domain.LeaveRequest;
import com.growdigitalbridge.leave.domain.LeaveRequestStatus;
import com.growdigitalbridge.leave.repository.LeaveRequestRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Year;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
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
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Exercises the real Flyway migration (including seeded leave types) and JPA mappings against
 * genuine PostgreSQL, and the real security filter chain, while mocking only Employee/
 * Organization Service (separate services, not something this test should stand up). Balance
 * amounts are asserted by deserializing the full response and comparing BigDecimal values
 * (isEqualByComparingTo), rather than jsonPath numeric literals, since JSON-number parsing
 * libraries do not reliably round-trip BigDecimal scale/type for direct literal equality.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class LeaveIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    /**
     * Required even though this class only exercises REST: the Spring context includes the
     * scheduled outbox relay, which publishes the events these tests create. Without an explicit
     * broker it would silently depend on whatever happens to be listening on the host's default
     * AMQP port.
     */
    @Container
    @ServiceConnection
    static RabbitMQContainer RABBITMQ = new RabbitMQContainer("rabbitmq:4.1-management-alpine");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private EmployeeClient employeeClient;

    @MockitoBean
    private OrganizationClient organizationClient;

    @MockitoBean
    private AttendanceClient attendanceClient;

    /**
     * All leave dates live in one fixed calendar year (always the year after the one the test runs
     * in) and the balance is allocated for that same year. LeaveRequestService looks the balance
     * up by the request's start year, so deriving both from the same constant keeps the tests
     * independent of today's date - including the December/January boundary - without touching
     * the production single-calendar-year rule.
     */
    private static final int LEAVE_YEAR = Year.now().getValue() + 1;

    private static LocalDate leaveDate(int dayOffset) {
        return LocalDate.of(LEAVE_YEAR, 3, 1).plusDays(dayOffset);
    }

    private UUID annualLeaveTypeId() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/leave/types")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.read.self"))))
                .andExpect(status().isOk()).andReturn();
        List<LeaveTypeDtos.Response> types = objectMapper.readValue(result.getResponse().getContentAsString(),
                objectMapper.getTypeFactory().constructCollectionType(List.class, LeaveTypeDtos.Response.class));
        return types.stream().filter(t -> t.code().equals("ANNUAL")).findFirst().orElseThrow().id();
    }

    private void allocate(UUID employeeId, UUID leaveTypeId, BigDecimal allocated) throws Exception {
        var request = new LeaveBalanceDtos.AllocateRequest(employeeId, leaveTypeId, LEAVE_YEAR, allocated);
        mockMvc.perform(post("/api/v1/leave/balances")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.approve.all")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated());
    }

    private LeaveBalanceDtos.Response fetchSelfBalance() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/leave/balances/me")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.read.self"))))
                .andExpect(status().isOk()).andReturn();
        List<LeaveBalanceDtos.Response> balances = objectMapper.readValue(result.getResponse().getContentAsString(),
                objectMapper.getTypeFactory().constructCollectionType(List.class, LeaveBalanceDtos.Response.class));
        return balances.get(0);
    }

    @Test
    void applyingLeaveReservesBalanceAndApprovalConsumesIt() throws Exception {
        UUID employeeId = UUID.randomUUID();
        UUID leaveTypeId = annualLeaveTypeId();
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(employeeId));
        allocate(employeeId, leaveTypeId, new BigDecimal("10"));

        LocalDate start = leaveDate(10);
        LocalDate end = start.plusDays(2);
        var createRequest = new LeaveRequestDtos.CreateRequest(leaveTypeId, start, end, "Family trip");
        MvcResult created = mockMvc.perform(post("/api/v1/leave/requests")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.create.self")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createRequest)))
                .andExpect(status().isCreated())
                .andReturn();
        LeaveRequestDtos.Response leaveRequest = objectMapper.readValue(created.getResponse().getContentAsString(), LeaveRequestDtos.Response.class);
        assertThat(leaveRequest.units()).isEqualByComparingTo("3");

        LeaveBalanceDtos.Response afterSubmit = fetchSelfBalance();
        assertThat(afterSubmit.reserved()).isEqualByComparingTo("3");
        assertThat(afterSubmit.available()).isEqualByComparingTo("7");

        // Nobody may decide their own request, so a different person is the caller for the decision.
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(UUID.randomUUID()));
        mockMvc.perform(post("/api/v1/leave/requests/" + leaveRequest.id() + "/decisions")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.approve.all")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LeaveRequestDtos.DecisionRequest(Decision.APPROVED))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));

        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(employeeId));
        LeaveBalanceDtos.Response afterApproval = fetchSelfBalance();
        assertThat(afterApproval.reserved()).isEqualByComparingTo("0");
        assertThat(afterApproval.used()).isEqualByComparingTo("3");
        assertThat(afterApproval.available()).isEqualByComparingTo("7");
    }

    @Test
    void insufficientBalanceIsRejectedWithUnprocessableEntity() throws Exception {
        UUID employeeId = UUID.randomUUID();
        UUID leaveTypeId = annualLeaveTypeId();
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(employeeId));
        allocate(employeeId, leaveTypeId, new BigDecimal("1"));

        LocalDate start = leaveDate(20);
        var createRequest = new LeaveRequestDtos.CreateRequest(leaveTypeId, start, start.plusDays(4), "Too long");

        mockMvc.perform(post("/api/v1/leave/requests")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.create.self")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createRequest)))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void rejectionAndCancellationBothReleaseTheReservedBalance() throws Exception {
        UUID employeeId = UUID.randomUUID();
        UUID leaveTypeId = annualLeaveTypeId();
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(employeeId));
        allocate(employeeId, leaveTypeId, new BigDecimal("10"));

        // Rejection releases the reservation.
        LocalDate start1 = leaveDate(30);
        MvcResult created1 = mockMvc.perform(post("/api/v1/leave/requests")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.create.self")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LeaveRequestDtos.CreateRequest(leaveTypeId, start1, start1.plusDays(1), null))))
                .andExpect(status().isCreated()).andReturn();
        LeaveRequestDtos.Response request1 = objectMapper.readValue(created1.getResponse().getContentAsString(), LeaveRequestDtos.Response.class);

        // Nobody may decide their own request, so a different person is the caller for the decision.
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(UUID.randomUUID()));
        mockMvc.perform(post("/api/v1/leave/requests/" + request1.id() + "/decisions")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.approve.all")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LeaveRequestDtos.DecisionRequest(Decision.REJECTED))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(employeeId));
        LeaveBalanceDtos.Response afterRejection = fetchSelfBalance();
        assertThat(afterRejection.reserved()).isEqualByComparingTo("0");
        assertThat(afterRejection.used()).isEqualByComparingTo("0");

        // Cancellation also releases the reservation.
        LocalDate start2 = leaveDate(40);
        MvcResult created2 = mockMvc.perform(post("/api/v1/leave/requests")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.create.self")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LeaveRequestDtos.CreateRequest(leaveTypeId, start2, start2, null))))
                .andExpect(status().isCreated()).andReturn();
        LeaveRequestDtos.Response request2 = objectMapper.readValue(created2.getResponse().getContentAsString(), LeaveRequestDtos.Response.class);

        mockMvc.perform(post("/api/v1/leave/requests/" + request2.id() + "/cancel")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.cancel.self"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertThat(fetchSelfBalance().reserved()).isEqualByComparingTo("0");

        // A cancelled request cannot be cancelled again.
        mockMvc.perform(post("/api/v1/leave/requests/" + request2.id() + "/cancel")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.cancel.self"))))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void teamScopedDecisionIsAuthorizedOnlyThroughOrganizationServiceResolution() throws Exception {
        UUID employeeId = UUID.randomUUID();
        UUID managerId = UUID.randomUUID();
        UUID leaveTypeId = annualLeaveTypeId();
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(employeeId));
        allocate(employeeId, leaveTypeId, new BigDecimal("10"));

        LocalDate start = leaveDate(50);
        MvcResult created = mockMvc.perform(post("/api/v1/leave/requests")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.create.self")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LeaveRequestDtos.CreateRequest(leaveTypeId, start, start, null))))
                .andExpect(status().isCreated()).andReturn();
        LeaveRequestDtos.Response request = objectMapper.readValue(created.getResponse().getContentAsString(), LeaveRequestDtos.Response.class);

        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(managerId));
        when(organizationClient.resolveTeamScope(managerId)).thenReturn(Set.of());

        mockMvc.perform(post("/api/v1/leave/requests/" + request.id() + "/decisions")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.approve.team")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LeaveRequestDtos.DecisionRequest(Decision.APPROVED))))
                .andExpect(status().isNotFound());

        when(organizationClient.resolveTeamScope(managerId)).thenReturn(Set.of(employeeId));
        // being in the team is no longer enough: only the DIRECT manager (as Organization Service names them) may decide
        mockMvc.perform(post("/api/v1/leave/requests/" + request.id() + "/decisions")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.approve.team")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LeaveRequestDtos.DecisionRequest(Decision.APPROVED))))
                .andExpect(status().isNotFound());
        when(organizationClient.resolveDirectManager(employeeId)).thenReturn(Optional.of(managerId));

        mockMvc.perform(post("/api/v1/leave/requests/" + request.id() + "/decisions")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.approve.team")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LeaveRequestDtos.DecisionRequest(Decision.APPROVED))))
                .andExpect(status().isOk());
    }

    /*
     * Phase A: approvers and self-approval.
     */

    private void actAs(UUID employeeRef) {
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(employeeRef));
    }

    private LeaveRequestDtos.Response submit(UUID requester, List<String> roles, UUID leaveTypeId, LocalDate day) throws Exception {
        actAs(requester);
        MvcResult created = mockMvc.perform(post("/api/v1/leave/requests")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.create.self")).jwt(token -> token.claim("roles", roles)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LeaveRequestDtos.CreateRequest(leaveTypeId, day, day, null))))
                .andExpect(status().isCreated()).andReturn();
        return objectMapper.readValue(created.getResponse().getContentAsString(), LeaveRequestDtos.Response.class);
    }

    private org.springframework.test.web.servlet.ResultActions decideAs(UUID approver, String authority, List<String> roles, UUID requestId, Decision decision) throws Exception {
        actAs(approver);
        return mockMvc.perform(post("/api/v1/leave/requests/" + requestId + "/decisions")
                .with(jwt().authorities(new SimpleGrantedAuthority(authority)).jwt(token -> token.claim("roles", roles)))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new LeaveRequestDtos.DecisionRequest(decision))));
    }

    private LeaveRequestDtos.Response fetchRequest(UUID id) {
        return requestRepository.findById(id).map(r -> new LeaveRequestDtos.Response(r.getId(), r.getEmployeeRef(), r.getLeaveTypeId(),
                r.getStartDate(), r.getEndDate(), r.getUnits(), r.getReason(), r.getStatus(), r.getDecidedBy(), r.getDecidedAt(),
                r.getEscalationStatus(), r.getDayPart())).orElseThrow();
    }

    @Test
    void nobodyCanDecideTheirOwnRequest_notEvenHrOrSuperAdmin() throws Exception {
        UUID leaveTypeId = annualLeaveTypeId();
        for (var who : List.of(List.of("HR"), List.of("SUPER_ADMIN"), List.of("MANAGER"))) {
            UUID me = UUID.randomUUID();
            allocate(me, leaveTypeId, new BigDecimal("10"));
            LeaveRequestDtos.Response request = submit(me, who, leaveTypeId, leaveDate(100 + who.get(0).length()));
            String authority = who.contains("MANAGER") ? "leave.approve.team" : "leave.approve.all";
            decideAs(me, authority, who, request.id(), Decision.APPROVED).andExpect(status().isForbidden());
            assertThat(fetchRequest(request.id()).status()).as("still pending for %s", who).isEqualTo(LeaveRequestStatus.SUBMITTED);
        }
    }

    @Test
    void aSkipLevelManagerCannotDecideButTheDirectManagerCan() throws Exception {
        UUID leaveTypeId = annualLeaveTypeId();
        UUID employee = UUID.randomUUID();
        UUID directManager = UUID.randomUUID();
        UUID skipLevelManager = UUID.randomUUID();
        allocate(employee, leaveTypeId, new BigDecimal("10"));
        when(organizationClient.resolveDirectManager(employee)).thenReturn(Optional.of(directManager));
        when(organizationClient.resolveTeamScope(skipLevelManager)).thenReturn(Set.of(employee, directManager));
        when(organizationClient.resolveTeamScope(directManager)).thenReturn(Set.of(employee));
        LeaveRequestDtos.Response request = submit(employee, List.of("EMPLOYEE"), leaveTypeId, leaveDate(120));
        assertThat(request.escalationStatus()).isEqualTo(EscalationStatus.NONE);

        decideAs(skipLevelManager, "leave.approve.team", List.of("MANAGER"), request.id(), Decision.APPROVED).andExpect(status().isNotFound());
        assertThat(fetchRequest(request.id()).status()).isEqualTo(LeaveRequestStatus.SUBMITTED);

        // the approvals inbox shows the request to the direct manager only
        actAs(skipLevelManager);
        mockMvc.perform(get("/api/v1/leave/requests/awaiting-my-decision")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.approve.team"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[?(@.id=='" + request.id() + "')]").isEmpty());
        actAs(directManager);
        mockMvc.perform(get("/api/v1/leave/requests/awaiting-my-decision")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.approve.team"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[?(@.id=='" + request.id() + "')]").isNotEmpty());

        decideAs(directManager, "leave.approve.team", List.of("MANAGER"), request.id(), Decision.APPROVED).andExpect(status().isOk());
        assertThat(fetchRequest(request.id()).status()).isEqualTo(LeaveRequestStatus.APPROVED);
    }

    @Test
    void hrRetainsOrganizationWideApprovalOfEmployeeLeave() throws Exception {
        UUID leaveTypeId = annualLeaveTypeId();
        UUID employee = UUID.randomUUID();
        allocate(employee, leaveTypeId, new BigDecimal("10"));
        when(organizationClient.resolveDirectManager(employee)).thenReturn(Optional.of(UUID.randomUUID()));
        LeaveRequestDtos.Response request = submit(employee, List.of("EMPLOYEE"), leaveTypeId, leaveDate(130));

        decideAs(UUID.randomUUID(), "leave.approve.all", List.of("HR"), request.id(), Decision.APPROVED).andExpect(status().isOk());
    }

    @Test
    void anHrRequestNeedsAnotherHrApproverOrASuperAdmin() throws Exception {
        UUID leaveTypeId = annualLeaveTypeId();
        UUID hrRequester = UUID.randomUUID();
        allocate(hrRequester, leaveTypeId, new BigDecimal("10"));
        LeaveRequestDtos.Response request = submit(hrRequester, List.of("HR"), leaveTypeId, leaveDate(140));
        assertThat(request.escalationStatus()).isEqualTo(EscalationStatus.AWAITING_PEER_APPROVER);

        UUID manager = UUID.randomUUID();
        when(organizationClient.resolveDirectManager(hrRequester)).thenReturn(Optional.of(manager));
        decideAs(manager, "leave.approve.team", List.of("MANAGER"), request.id(), Decision.APPROVED).andExpect(status().isNotFound());
        decideAs(UUID.randomUUID(), "leave.approve.all", List.of("ADMIN"), request.id(), Decision.APPROVED).andExpect(status().isNotFound());
        decideAs(hrRequester, "leave.approve.all", List.of("HR"), request.id(), Decision.APPROVED).andExpect(status().isForbidden());
        decideAs(UUID.randomUUID(), "leave.approve.all", List.of("HR"), request.id(), Decision.APPROVED).andExpect(status().isOk());
    }

    @Test
    void aSuperAdminRequestStaysPendingUntilAnotherSuperAdminDecides_andIsListedForEscalation() throws Exception {
        UUID leaveTypeId = annualLeaveTypeId();
        UUID superAdmin = UUID.randomUUID();
        allocate(superAdmin, leaveTypeId, new BigDecimal("10"));
        LeaveRequestDtos.Response request = submit(superAdmin, List.of("SUPER_ADMIN"), leaveTypeId, leaveDate(150));
        assertThat(request.escalationStatus()).isEqualTo(EscalationStatus.AWAITING_ANOTHER_SUPER_ADMIN);

        // HR cannot decide it, and it is not even offered to HR
        decideAs(UUID.randomUUID(), "leave.approve.all", List.of("HR"), request.id(), Decision.APPROVED).andExpect(status().isNotFound());
        actAs(UUID.randomUUID());
        mockMvc.perform(get("/api/v1/leave/requests/needs-escalation")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.approve.all")).jwt(t -> t.claim("roles", List.of("HR")))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[?(@.id=='" + request.id() + "')]").isEmpty());
        // the requester does not see their own request there either
        actAs(superAdmin);
        mockMvc.perform(get("/api/v1/leave/requests/needs-escalation")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.approve.all")).jwt(t -> t.claim("roles", List.of("SUPER_ADMIN")))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[?(@.id=='" + request.id() + "')]").isEmpty());
        assertThat(fetchRequest(request.id()).status()).isEqualTo(LeaveRequestStatus.SUBMITTED);

        // another Super Admin sees it, and can decide it
        actAs(UUID.randomUUID());
        mockMvc.perform(get("/api/v1/leave/requests/needs-escalation")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.approve.all")).jwt(t -> t.claim("roles", List.of("SUPER_ADMIN")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id=='" + request.id() + "')].escalationStatus").value("AWAITING_ANOTHER_SUPER_ADMIN"));
        decideAs(UUID.randomUUID(), "leave.approve.all", List.of("SUPER_ADMIN"), request.id(), Decision.APPROVED).andExpect(status().isOk());
    }

    @Test
    void anEmployeeWithNoDirectManagerIsFlaggedForHrAndManagersCannotUseTheEscalationList() throws Exception {
        UUID leaveTypeId = annualLeaveTypeId();
        UUID employee = UUID.randomUUID();
        allocate(employee, leaveTypeId, new BigDecimal("10"));
        when(organizationClient.lookupDirectManager(employee)).thenReturn(OrganizationClient.ManagerLookup.NO_MANAGER);
        LeaveRequestDtos.Response request = submit(employee, List.of("EMPLOYEE"), leaveTypeId, leaveDate(160));
        assertThat(request.escalationStatus()).isEqualTo(EscalationStatus.NO_DIRECT_MANAGER);

        actAs(UUID.randomUUID());
        mockMvc.perform(get("/api/v1/leave/requests/needs-escalation")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.approve.all")).jwt(t -> t.claim("roles", List.of("HR")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id=='" + request.id() + "')].escalationStatus").value("NO_DIRECT_MANAGER"));
        mockMvc.perform(get("/api/v1/leave/requests/needs-escalation")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.approve.team"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/leave/requests/needs-escalation")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.read.self"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/leave/requests/needs-escalation")).andExpect(status().isUnauthorized());
    }

    @Test
    void decidedRequestsLeaveTheNeedsEscalationList() throws Exception {
        UUID leaveTypeId = annualLeaveTypeId();
        UUID employee = UUID.randomUUID();
        allocate(employee, leaveTypeId, new BigDecimal("10"));
        when(organizationClient.lookupDirectManager(employee)).thenReturn(OrganizationClient.ManagerLookup.NO_MANAGER);
        LeaveRequestDtos.Response request = submit(employee, List.of("EMPLOYEE"), leaveTypeId, leaveDate(170));
        decideAs(UUID.randomUUID(), "leave.approve.all", List.of("HR"), request.id(), Decision.REJECTED).andExpect(status().isOk());

        actAs(UUID.randomUUID());
        mockMvc.perform(get("/api/v1/leave/requests/needs-escalation")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.approve.all")).jwt(t -> t.claim("roles", List.of("HR")))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[?(@.id=='" + request.id() + "')]").isEmpty());
    }

    /*
     * Date-range filtering. A request matches when it overlaps the window: endDate >= from and
     * startDate <= to, both inclusive. The rows are seeded straight through the repository, each
     * test in its own long-past year, so no balance or outbox state is involved.
     */

    @Autowired
    private LeaveRequestRepository requestRepository;

    @Test
    void ownRequestListHonoursEveryCombinationOfDateFilters() throws Exception {
        UUID otherTypeId = nonAnnualLeaveTypeId();
        History own = seedHistory(UUID.randomUUID(), 2001, otherTypeId);
        History outsider = seedHistory(UUID.randomUUID(), 2001, otherTypeId);
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(own.employeeId()));

        for (DateCase dates : dateCases(2001)) {
            assertThat(listIds("leave.read.self", dates.query()))
                    .as("self %s", dates)
                    .containsExactlyElementsOf(own.ids(dates.expected()));
            assertThat(listIds("leave.read.self", dates.query() + "&employeeId=" + own.employeeId()))
                    .as("self by own id %s", dates)
                    .containsExactlyElementsOf(own.ids(dates.expected()));
            assertThat(listIds("leave.read.self", dates.query() + "&employeeId=" + outsider.employeeId()))
                    .as("self asking for another employee %s", dates)
                    .isEmpty();
        }

        // Status and leave type keep working alone and combined with either or both dates.
        assertThat(listIds("leave.read.self", "&status=APPROVED")).containsExactlyElementsOf(own.ids(List.of("FEB")));
        assertThat(listIds("leave.read.self", "&status=APPROVED&from=2001-03-01")).isEmpty();
        assertThat(listIds("leave.read.self", "&status=SUBMITTED&from=2001-02-01"))
                .containsExactlyElementsOf(own.ids(List.of("MAR")));
        assertThat(listIds("leave.read.self", "&leaveTypeId=" + otherTypeId)).containsExactlyElementsOf(own.ids(List.of("FEB")));
        assertThat(listIds("leave.read.self", "&leaveTypeId=" + annualLeaveTypeId() + "&to=2001-02-28"))
                .containsExactlyElementsOf(own.ids(List.of("JAN")));
        assertThat(listIds("leave.read.self",
                "&status=APPROVED&leaveTypeId=" + otherTypeId + "&from=2001-02-01&to=2001-02-28"))
                .containsExactlyElementsOf(own.ids(List.of("FEB")));
    }

    @Test
    void teamScopedListWithDateFiltersNeverReturnsEmployeesOutsideTheTeam() throws Exception {
        UUID otherTypeId = nonAnnualLeaveTypeId();
        UUID managerId = UUID.randomUUID();
        History first = seedHistory(UUID.randomUUID(), 2002, otherTypeId);
        History second = seedHistory(UUID.randomUUID(), 2002, otherTypeId);
        History outsider = seedHistory(UUID.randomUUID(), 2002, otherTypeId);
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(managerId));
        when(organizationClient.resolveTeamScope(managerId)).thenReturn(Set.of(first.employeeId(), second.employeeId()));

        for (DateCase dates : dateCases(2002)) {
            List<UUID> team = new ArrayList<>(first.ids(dates.expected()));
            team.addAll(second.ids(dates.expected()));
            assertThat(listIds("leave.read.team", dates.query()))
                    .as("team %s", dates)
                    .containsExactlyInAnyOrderElementsOf(team);
            assertThat(listIds("leave.read.team", dates.query() + "&employeeId=" + first.employeeId()))
                    .as("team member %s", dates)
                    .containsExactlyElementsOf(first.ids(dates.expected()));
            assertThat(listIds("leave.read.team", dates.query() + "&employeeId=" + outsider.employeeId()))
                    .as("outsider %s", dates)
                    .isEmpty();
        }

        // An empty reporting subtree stays empty, and dates do not bypass the read-authority check.
        when(organizationClient.resolveTeamScope(managerId)).thenReturn(Set.of());
        assertThat(listIds("leave.read.team", "&from=2002-01-01&to=2002-12-31")).isEmpty();
        mockMvc.perform(get("/api/v1/leave/requests?from=2002-01-01&to=2002-12-31")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.create.self"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void organisationWideListHonoursEveryCombinationOfDateFilters() throws Exception {
        UUID otherTypeId = nonAnnualLeaveTypeId();
        History first = seedHistory(UUID.randomUUID(), 2003, otherTypeId);
        History second = seedHistory(UUID.randomUUID(), 2003, otherTypeId);
        Set<UUID> seeded = new java.util.HashSet<>(first.ids(List.of("JAN", "FEB", "MAR")));
        seeded.addAll(second.ids(List.of("JAN", "FEB", "MAR")));

        for (DateCase dates : dateCases(2003)) {
            List<UUID> both = new ArrayList<>(first.ids(dates.expected()));
            both.addAll(second.ids(dates.expected()));
            // Other tests share this database, so only this test's rows are compared.
            assertThat(listIds("leave.read.all", dates.query()).stream().filter(seeded::contains))
                    .as("all %s", dates)
                    .containsExactlyInAnyOrderElementsOf(both);
            assertThat(listIds("leave.read.all", dates.query() + "&employeeId=" + first.employeeId()))
                    .as("all, one employee %s", dates)
                    .containsExactlyElementsOf(first.ids(dates.expected()));
        }

        assertThat(listIds("leave.read.all",
                "&status=APPROVED&leaveTypeId=" + otherTypeId + "&from=2003-02-01&to=2003-02-28"))
                .containsExactlyInAnyOrder(first.feb(), second.feb());
    }

    /** No service method calls this query today, so it is exercised directly on the repository. */
    @Test
    void searchForEmployeeQueryHonoursEveryCombinationOfDateFilters() throws Exception {
        UUID otherTypeId = nonAnnualLeaveTypeId();
        History own = seedHistory(UUID.randomUUID(), 2004, otherTypeId);
        seedHistory(UUID.randomUUID(), 2004, otherTypeId);
        var newestFirst = PageRequest.of(0, 200, Sort.by("createdAt").descending());

        for (DateCase dates : dateCases(2004)) {
            assertThat(requestRepository.searchForEmployee(own.employeeId(), null, null, dates.from(), dates.to(), newestFirst)
                    .getContent())
                    .as("searchForEmployee %s", dates)
                    .extracting(LeaveRequest::getId)
                    .containsExactlyElementsOf(own.ids(dates.expected()));
        }

        assertThat(requestRepository.searchForEmployee(own.employeeId(), LeaveRequestStatus.APPROVED, otherTypeId,
                LocalDate.of(2004, 2, 1), LocalDate.of(2004, 2, 28), newestFirst).getContent())
                .extracting(LeaveRequest::getId)
                .containsExactly(own.feb());
    }

    private record DateCase(LocalDate from, LocalDate to, List<String> expected) {
        String query() {
            return (from == null ? "" : "&from=" + from) + (to == null ? "" : "&to=" + to);
        }
    }

    /** One employee's three requests. Newest-created first is JAN, MAR, FEB - deliberately not date order. */
    private record History(UUID employeeId, UUID jan, UUID feb, UUID mar) {
        List<UUID> ids(List<String> labels) {
            return labels.stream().map(label -> switch (label) {
                case "JAN" -> jan;
                case "FEB" -> feb;
                case "MAR" -> mar;
                default -> throw new IllegalArgumentException(label);
            }).toList();
        }
    }

    /** Every from/to combination against requests on 10-12 January, February and March of {@code year}. */
    private static List<DateCase> dateCases(int year) {
        return List.of(
                new DateCase(null, null, List.of("JAN", "MAR", "FEB")),
                new DateCase(LocalDate.of(year, 2, 1), LocalDate.of(year, 2, 28), List.of("FEB")),
                new DateCase(LocalDate.of(year, 2, 12), null, List.of("MAR", "FEB")),   // from == an end date
                new DateCase(LocalDate.of(year, 2, 13), null, List.of("MAR")),
                new DateCase(null, LocalDate.of(year, 2, 10), List.of("JAN", "FEB")),   // to == a start date
                new DateCase(null, LocalDate.of(year, 2, 9), List.of("JAN")),
                new DateCase(LocalDate.of(year, 1, 12), LocalDate.of(year, 2, 10), List.of("JAN", "FEB")), // partial overlaps
                new DateCase(LocalDate.of(year, 2, 11), LocalDate.of(year, 2, 11), List.of("FEB")),        // inside a request
                new DateCase(LocalDate.of(year, 1, 13), LocalDate.of(year, 2, 9), List.of()),              // gap
                new DateCase(LocalDate.of(year, 3, 1), LocalDate.of(year, 2, 1), List.of()));              // reversed
    }

    private History seedHistory(UUID employeeId, int year, UUID otherTypeId) throws Exception {
        UUID annualTypeId = annualLeaveTypeId();
        UUID jan = seedRequest(employeeId, annualTypeId, LocalDate.of(year, 1, 10), 3, LeaveRequestStatus.SUBMITTED);
        UUID feb = seedRequest(employeeId, otherTypeId, LocalDate.of(year, 2, 10), 1, LeaveRequestStatus.APPROVED);
        UUID mar = seedRequest(employeeId, annualTypeId, LocalDate.of(year, 3, 10), 2, LeaveRequestStatus.SUBMITTED);
        return new History(employeeId, jan, feb, mar);
    }

    private UUID seedRequest(UUID employeeId, UUID leaveTypeId, LocalDate start, int createdOrder,
                             LeaveRequestStatus requestStatus) {
        Instant createdAt = Instant.parse("2000-01-01T00:00:00Z").plusSeconds(createdOrder);
        LeaveRequest seededRequest = new LeaveRequest(UUID.randomUUID(), employeeId, leaveTypeId, start, start.plusDays(2),
                new BigDecimal("3"), null, "test", createdAt);
        if (requestStatus != LeaveRequestStatus.SUBMITTED) {
            seededRequest.decide(requestStatus, "test", createdAt);
        }
        return requestRepository.save(seededRequest).getId();
    }

    private UUID nonAnnualLeaveTypeId() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/leave/types")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.read.self"))))
                .andExpect(status().isOk()).andReturn();
        List<LeaveTypeDtos.Response> types = objectMapper.readValue(result.getResponse().getContentAsString(),
                objectMapper.getTypeFactory().constructCollectionType(List.class, LeaveTypeDtos.Response.class));
        return types.stream().filter(t -> !t.code().equals("ANNUAL")).findFirst().orElseThrow().id();
    }

    /** Real GET through the security chain; returns the listed request ids in response order. */
    private List<UUID> listIds(String authority, String query) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/leave/requests?size=200" + query)
                        .with(jwt().authorities(new SimpleGrantedAuthority(authority))))
                .andExpect(status().isOk()).andReturn();
        List<UUID> ids = new ArrayList<>();
        for (JsonNode item : objectMapper.readTree(result.getResponse().getContentAsString()).get("items")) {
            ids.add(UUID.fromString(item.get("id").asText()));
        }
        return ids;
    }

    @Test
    void anEmployeeWhoseManagerCouldNotBeLookedUpAtSubmissionIsStillFoundByTheEscalationList() throws Exception {
        UUID leaveTypeId = annualLeaveTypeId();
        UUID employee = UUID.randomUUID();
        allocate(employee, leaveTypeId, new BigDecimal("10"));
        // a plain employee token cannot read reporting relations: the answer is unknown, so nothing is flagged
        when(organizationClient.lookupDirectManager(employee)).thenReturn(OrganizationClient.ManagerLookup.UNKNOWN);
        LeaveRequestDtos.Response request = submit(employee, List.of("EMPLOYEE"), leaveTypeId, leaveDate(180));
        assertThat(request.escalationStatus()).isEqualTo(EscalationStatus.NONE);

        // the HR token can read them, and finds that the employee has no manager
        when(organizationClient.lookupDirectManager(employee)).thenReturn(OrganizationClient.ManagerLookup.NO_MANAGER);
        actAs(UUID.randomUUID());
        mockMvc.perform(get("/api/v1/leave/requests/needs-escalation")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.approve.all")).jwt(t -> t.claim("roles", List.of("HR")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id=='" + request.id() + "')].escalationStatus").value("NO_DIRECT_MANAGER"));

        // an employee who does have a manager is not listed
        UUID other = UUID.randomUUID();
        allocate(other, leaveTypeId, new BigDecimal("10"));
        when(organizationClient.lookupDirectManager(other)).thenReturn(OrganizationClient.ManagerLookup.UNKNOWN);
        LeaveRequestDtos.Response normal = submit(other, List.of("EMPLOYEE"), leaveTypeId, leaveDate(181));
        when(organizationClient.lookupDirectManager(other)).thenReturn(OrganizationClient.ManagerLookup.of(UUID.randomUUID()));
        actAs(UUID.randomUUID());
        mockMvc.perform(get("/api/v1/leave/requests/needs-escalation")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.approve.all")).jwt(t -> t.claim("roles", List.of("HR")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id=='" + normal.id() + "')]").isEmpty());
    }

    /*
     * Phase B: overlap and half-day rules.
     */

    private org.springframework.test.web.servlet.ResultActions submitRaw(UUID requester, UUID leaveTypeId, LocalDate start, LocalDate end, DayPart part) throws Exception {
        actAs(requester);
        return mockMvc.perform(post("/api/v1/leave/requests")
                .with(jwt().authorities(new SimpleGrantedAuthority("leave.create.self")).jwt(token -> token.claim("roles", List.of("EMPLOYEE"))))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new LeaveRequestDtos.CreateRequest(leaveTypeId, start, end, "Phase B", part))));
    }

    private LeaveRequestDtos.Response read(org.springframework.test.web.servlet.ResultActions actions) throws Exception {
        return objectMapper.readValue(actions.andReturn().getResponse().getContentAsString(), LeaveRequestDtos.Response.class);
    }

    @Test
    void overlappingLeaveForTheSameEmployeeIsRefused_butOtherEmployeesAndFreeDaysAreNot() throws Exception {
        UUID type = annualLeaveTypeId();
        UUID employee = UUID.randomUUID();
        allocate(employee, type, new BigDecimal("30"));
        submitRaw(employee, type, leaveDate(200), leaveDate(202), null).andExpect(status().isCreated());

        // same days, partly the same days, one day inside: all refused with a clear message
        submitRaw(employee, type, leaveDate(200), leaveDate(202), null).andExpect(status().isConflict());
        submitRaw(employee, type, leaveDate(202), leaveDate(204), null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("overlaps another leave request")));
        submitRaw(employee, type, leaveDate(201), leaveDate(201), null).andExpect(status().isConflict());
        // touching but not overlapping is fine
        submitRaw(employee, type, leaveDate(203), leaveDate(203), null).andExpect(status().isCreated());
        submitRaw(employee, type, leaveDate(199), leaveDate(199), null).andExpect(status().isCreated());

        // another employee may take the same days
        UUID other = UUID.randomUUID();
        allocate(other, type, new BigDecimal("30"));
        submitRaw(other, type, leaveDate(200), leaveDate(202), null).andExpect(status().isCreated());
        // the refused attempts reserved nothing: 3 + 1 + 1 days
        actAs(employee);
        assertThat(fetchSelfBalance().reserved()).isEqualByComparingTo("5");
    }

    @Test
    void rejectedAndCancelledRequestsDoNotBlockNewOnes() throws Exception {
        UUID type = annualLeaveTypeId();
        UUID employee = UUID.randomUUID();
        allocate(employee, type, new BigDecimal("30"));
        LeaveRequestDtos.Response first = read(submitRaw(employee, type, leaveDate(210), leaveDate(211), null).andExpect(status().isCreated()));
        decideAs(UUID.randomUUID(), "leave.approve.all", List.of("HR"), first.id(), Decision.REJECTED).andExpect(status().isOk());
        LeaveRequestDtos.Response second = read(submitRaw(employee, type, leaveDate(210), leaveDate(211), null).andExpect(status().isCreated()));
        actAs(employee);
        mockMvc.perform(post("/api/v1/leave/requests/" + second.id() + "/cancel")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.cancel.self"))))
                .andExpect(status().isOk());
        submitRaw(employee, type, leaveDate(210), leaveDate(211), null).andExpect(status().isCreated());
    }

    @Test
    void halfDaysAreMorningOrAfternoonOnASingleDate_andTwoHalvesMakeAWholeDay() throws Exception {
        UUID type = annualLeaveTypeId();
        UUID employee = UUID.randomUUID();
        allocate(employee, type, new BigDecimal("10"));
        LeaveRequestDtos.Response morning = read(submitRaw(employee, type, leaveDate(220), leaveDate(220), DayPart.MORNING).andExpect(status().isCreated()));
        assertThat(morning.dayPart()).isEqualTo(DayPart.MORNING);
        assertThat(morning.units()).isEqualByComparingTo("0.5");

        // the afternoon of the same date is free; a second morning and a whole day are not
        LeaveRequestDtos.Response afternoon = read(submitRaw(employee, type, leaveDate(220), leaveDate(220), DayPart.AFTERNOON).andExpect(status().isCreated()));
        assertThat(afternoon.units()).isEqualByComparingTo("0.5");
        submitRaw(employee, type, leaveDate(220), leaveDate(220), DayPart.MORNING).andExpect(status().isConflict());
        submitRaw(employee, type, leaveDate(220), leaveDate(220), null).andExpect(status().isConflict());
        submitRaw(employee, type, leaveDate(219), leaveDate(221), DayPart.FULL).andExpect(status().isConflict());

        // only a single date can be a half day
        submitRaw(employee, type, leaveDate(230), leaveDate(231), DayPart.MORNING).andExpect(status().isUnprocessableEntity());
        // the balance counts half days as 0.5
        actAs(employee);
        assertThat(fetchSelfBalance().reserved()).isEqualByComparingTo("1");
    }

    @Test
    void aRequestWithNoDayPartStaysAWholeDayRequest() throws Exception {
        UUID type = annualLeaveTypeId();
        UUID employee = UUID.randomUUID();
        allocate(employee, type, new BigDecimal("10"));
        LeaveRequestDtos.Response whole = read(submitRaw(employee, type, leaveDate(240), leaveDate(242), null).andExpect(status().isCreated()));
        assertThat(whole.dayPart()).isEqualTo(DayPart.FULL);
        assertThat(whole.units()).isEqualByComparingTo("3");
    }

    @Test
    void simultaneousRequestsForTheSameDaysLetExactlyOneThrough() throws Exception {
        UUID type = annualLeaveTypeId();
        UUID employee = UUID.randomUUID();
        allocate(employee, type, new BigDecimal("10"));
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.of(employee));
        var pool = java.util.concurrent.Executors.newFixedThreadPool(6);
        try {
            List<java.util.concurrent.Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                results.add(pool.submit(() -> submitRaw(employee, type, leaveDate(250), leaveDate(250), null).andReturn().getResponse().getStatus()));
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
        actAs(employee);
        assertThat(fetchSelfBalance().reserved()).isEqualByComparingTo("1");
    }

    @Test
    void leaveOnApprovedWorkFromHomeDaysIsRefusedAtSubmissionAndAtApproval() throws Exception {
        UUID type = annualLeaveTypeId();
        UUID employee = UUID.randomUUID();
        allocate(employee, type, new BigDecimal("10"));
        when(attendanceClient.approvedWfhOverlap(org.mockito.ArgumentMatchers.eq(employee), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(new AttendanceClient.WfhOverlap(true, true, leaveDate(260), leaveDate(262)));
        submitRaw(employee, type, leaveDate(261), leaveDate(261), null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("approved work-from-home")));

        // while Attendance cannot answer, fail-closed: submission is refused
        when(attendanceClient.approvedWfhOverlap(org.mockito.ArgumentMatchers.eq(employee), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(AttendanceClient.WfhOverlap.UNKNOWN);
        submitRaw(employee, type, leaveDate(261), leaveDate(261), null).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("Attendance service is unavailable")));

        // when Attendance is reachable and returns no overlap, submission succeeds
        when(attendanceClient.approvedWfhOverlap(org.mockito.ArgumentMatchers.eq(employee), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(AttendanceClient.WfhOverlap.NONE);
        LeaveRequestDtos.Response request = read(submitRaw(employee, type, leaveDate(261), leaveDate(261), null).andExpect(status().isCreated()));

        // work from home is approved afterwards: the approval is refused, the request stays pending
        when(attendanceClient.approvedWfhOverlap(org.mockito.ArgumentMatchers.eq(employee), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(new AttendanceClient.WfhOverlap(true, true, leaveDate(260), leaveDate(262)));
        decideAs(UUID.randomUUID(), "leave.approve.all", List.of("HR"), request.id(), Decision.APPROVED).andExpect(status().isConflict());
        assertThat(fetchRequest(request.id()).status()).isEqualTo(LeaveRequestStatus.SUBMITTED);
        // rejecting is still possible
        decideAs(UUID.randomUUID(), "leave.approve.all", List.of("HR"), request.id(), Decision.REJECTED).andExpect(status().isOk());
    }

    @Test
    void approvalRechecksOverlapAgainstOtherActiveRequests() throws Exception {
        UUID type = annualLeaveTypeId();
        UUID employee = UUID.randomUUID();
        allocate(employee, type, new BigDecimal("10"));
        LeaveRequestDtos.Response first = read(submitRaw(employee, type, leaveDate(270), leaveDate(271), null).andExpect(status().isCreated()));
        // a second request for the same days that got in some other way (for example data from before this rule)
        LeaveRequest sneaked = new LeaveRequest(UUID.randomUUID(), employee, type, leaveDate(271), leaveDate(272), new BigDecimal("2"),
                "legacy", "test", Instant.now());
        sneaked.route(com.growdigitalbridge.leave.domain.RequesterTier.STANDARD, EscalationStatus.NONE);
        requestRepository.save(sneaked);

        decideAs(UUID.randomUUID(), "leave.approve.all", List.of("HR"), sneaked.getId(), Decision.APPROVED).andExpect(status().isConflict());
        assertThat(fetchRequest(sneaked.getId()).status()).isEqualTo(LeaveRequestStatus.SUBMITTED);
        // the same clash is seen from the other side: the first request overlaps the pending second one
        decideAs(UUID.randomUUID(), "leave.approve.all", List.of("HR"), first.id(), Decision.APPROVED).andExpect(status().isConflict());
    }
}
