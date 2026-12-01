package com.growdigitalbridge.attendance;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.growdigitalbridge.attendance.api.dto.AttendanceDtos;
import com.growdigitalbridge.attendance.api.dto.Decision;
import com.growdigitalbridge.attendance.api.dto.RegularizationDtos;
import com.growdigitalbridge.attendance.api.dto.WfhRequestDtos;
import com.growdigitalbridge.attendance.client.EmployeeClient;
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

    @MockitoBean
    private EmployeeClient employeeClient;

    @MockitoBean
    private OrganizationClient organizationClient;

    @Autowired
    private AttendanceRecordRepository recordRepository;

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

        mockMvc.perform(post("/api/v1/attendance/regularizations/" + regularization.id() + "/decisions")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.regularize.approve.all")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new RegularizationDtos.DecisionRequest(Decision.APPROVED))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));

        mockMvc.perform(get("/api/v1/attendance/me")
                        .with(jwt().authorities(new SimpleGrantedAuthority("attendance.read.self"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].checkInAt").exists())
                .andExpect(jsonPath("$.items[0].checkOutAt").exists());
    }
}
