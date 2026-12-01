package com.growdigitalbridge.leave;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.growdigitalbridge.leave.api.dto.Decision;
import com.growdigitalbridge.leave.api.dto.LeaveBalanceDtos;
import com.growdigitalbridge.leave.api.dto.LeaveRequestDtos;
import com.growdigitalbridge.leave.api.dto.LeaveTypeDtos;
import com.growdigitalbridge.leave.client.EmployeeClient;
import com.growdigitalbridge.leave.client.OrganizationClient;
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

        mockMvc.perform(post("/api/v1/leave/requests/" + leaveRequest.id() + "/decisions")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.approve.all")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LeaveRequestDtos.DecisionRequest(Decision.APPROVED))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));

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

        mockMvc.perform(post("/api/v1/leave/requests/" + request1.id() + "/decisions")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.approve.all")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LeaveRequestDtos.DecisionRequest(Decision.REJECTED))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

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

        mockMvc.perform(post("/api/v1/leave/requests/" + request.id() + "/decisions")
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.approve.team")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LeaveRequestDtos.DecisionRequest(Decision.APPROVED))))
                .andExpect(status().isOk());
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
}
