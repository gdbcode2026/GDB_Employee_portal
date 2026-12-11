package com.growdigitalbridge.payroll;

import com.growdigitalbridge.platform.common.event.DomainEvent;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * An approved attendance correction, published to a real broker: recorded once, the finalized runs covering that day
 * and employee are flagged, and no run, line or payslip changes.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class PayrollAttendanceCorrectionIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    @Container
    @ServiceConnection
    static RabbitMQContainer RABBITMQ = new RabbitMQContainer("rabbitmq:4.1-management-alpine");

    @Autowired private RabbitTemplate rabbitTemplate;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private MockMvc mockMvc;

    private UUID period(int year, int month) {
        UUID id = UUID.randomUUID();
        LocalDate start = LocalDate.of(year, month, 1);
        jdbc.update("insert into payroll_periods (id, year, month, start_date, end_date) values (?, ?, ?, ?, ?)",
                id, year, month, start, start.withDayOfMonth(start.lengthOfMonth()));
        return id;
    }

    private UUID run(UUID periodId, String status, String type, UUID corrects, UUID... employees) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into payroll_runs (id, period_id, run_type, corrects_run_id, status) values (?, ?, ?, ?, ?)",
                id, periodId, type, corrects, status);
        for (UUID employee : employees) {
            jdbc.update("insert into payroll_run_employees (run_id, employee_ref) values (?, ?)", id, employee);
        }
        return id;
    }

    private DomainEvent correctionEvent(UUID eventId, UUID correctionId, UUID employee, LocalDate day) {
        return new DomainEvent(eventId, "attendance.correction-approved.v1", 1, Instant.now(), UUID.randomUUID(), "attendance-service",
                correctionId, Map.of(
                        "correctionId", correctionId.toString(),
                        "attendanceId", UUID.randomUUID().toString(),
                        "employeeId", employee.toString(),
                        "workDate", day.toString(),
                        "originalCheckInAt", day + "T09:00:00Z",
                        "correctedCheckInAt", day + "T08:00:00Z",
                        "approvedBy", "manager-subject",
                        "approvedAt", Instant.now().toString()));
    }

    private void publish(DomainEvent event) {
        rabbitTemplate.convertAndSend("gdb.domain.events", "attendance.correction-approved.v1", event);
    }

    private void await(UUID eventId) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            if (count("select count(*) from processed_events where event_id = ?", eventId) == 1) {
                return;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("event " + eventId + " was not processed");
    }

    private String runsSnapshot() {
        return jdbc.queryForObject("select coalesce(string_agg(r::text, '|' order by r.id), '') from payroll_runs r", String.class);
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    @Test
    void aCorrectionFlagsOnlyTheFinalizedRunsThatCoverThatDayAndEmployee_andChangesNoRun() throws Exception {
        UUID employee = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID march = period(2031, 3);
        UUID april = period(2031, 4);
        UUID finalizedRegular = run(march, "FINALIZED", "REGULAR", null, employee, other);
        UUID finalizedAdjustment = run(march, "FINALIZED", "ADJUSTMENT", finalizedRegular, employee);
        UUID draftAdjustment = run(march, "DRAFT", "ADJUSTMENT", finalizedRegular, employee);
        UUID otherMonth = run(april, "FINALIZED", "REGULAR", null, employee);
        String before = runsSnapshot();
        int lines = count("select count(*) from payroll_run_lines");

        UUID eventId = UUID.randomUUID();
        UUID correctionId = UUID.randomUUID();
        publish(correctionEvent(eventId, correctionId, employee, LocalDate.of(2031, 3, 31)));
        await(eventId);

        String flagged = "select f.run_id from payroll_correction_run_flags f join payroll_attendance_corrections c"
                + " on c.id = f.correction_id where c.correction_ref = ?";
        assertThat(jdbc.queryForList(flagged, UUID.class, correctionId))
                .containsExactlyInAnyOrder(finalizedRegular, finalizedAdjustment)
                .doesNotContain(draftAdjustment, otherMonth);
        assertThat(runsSnapshot()).isEqualTo(before);
        assertThat(count("select count(*) from payroll_run_lines")).isEqualTo(lines);

        // delivered again, and again under a new event id: still one record and two flags
        publish(correctionEvent(eventId, correctionId, employee, LocalDate.of(2031, 3, 31)));
        UUID replay = UUID.randomUUID();
        publish(correctionEvent(replay, correctionId, employee, LocalDate.of(2031, 3, 31)));
        await(replay);
        assertThat(count("select count(*) from payroll_attendance_corrections where correction_ref = ?", correctionId)).isEqualTo(1);
        assertThat(jdbc.queryForList(flagged, UUID.class, correctionId)).hasSize(2);

        mockMvc.perform(get("/api/v1/payroll/attendance-corrections?affectingFinalizedOnly=true&size=200")
                        .with(jwt().authorities(new SimpleGrantedAuthority("payroll.read.all"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.correctionId=='" + correctionId + "')].affectedRuns[*].month").value(org.hamcrest.Matchers.contains(3, 3)));
    }

    @Test
    void aCorrectionOutsideAnyFinalizedRunIsRecordedWithoutAFlag() throws Exception {
        UUID employee = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID correctionId = UUID.randomUUID();
        publish(correctionEvent(eventId, correctionId, employee, LocalDate.of(2032, 1, 5)));
        await(eventId);

        assertThat(count("select count(*) from payroll_attendance_corrections where correction_ref = ?", correctionId)).isEqualTo(1);
        mockMvc.perform(get("/api/v1/payroll/attendance-corrections?size=200")
                        .with(jwt().authorities(new SimpleGrantedAuthority("payroll.read.all"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.correctionId=='" + correctionId + "')]").isNotEmpty());
        mockMvc.perform(get("/api/v1/payroll/attendance-corrections?affectingFinalizedOnly=true&size=200")
                        .with(jwt().authorities(new SimpleGrantedAuthority("payroll.read.all"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.correctionId=='" + correctionId + "')]").isEmpty());
    }

    @Test
    void onlyPayrollReadersMaySeeCorrections() throws Exception {
        mockMvc.perform(get("/api/v1/payroll/attendance-corrections")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/payroll/attendance-corrections").with(jwt().authorities(new SimpleGrantedAuthority("payslip.read.self"))))
                .andExpect(status().isForbidden());
    }
}
