package com.growdigitalbridge.organization;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.growdigitalbridge.organization.api.dto.DepartmentDtos;
import com.growdigitalbridge.organization.api.dto.ReportingRelationDtos;
import com.growdigitalbridge.organization.api.dto.TeamDtos;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Runs the real Flyway migration and JPA mappings against a genuine PostgreSQL instance,
 * verifying the partial-unique-index, cycle-protection, and recursive scope-resolution
 * behavior that a mocked repository cannot prove.
 */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class OrganizationIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    /**
     * Required even though this class only exercises REST: the Spring context includes a real
     * {@code @RabbitListener} bean that connects at startup. Without an explicit broker it would
     * silently depend on whatever happens to be listening on the host's default AMQP port.
     */
    @Container
    @ServiceConnection
    static RabbitMQContainer RABBITMQ = new RabbitMQContainer("rabbitmq:4.1-management-alpine");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void departmentAndTeamLifecycleWorksEndToEnd() throws Exception {
        MvcResult createResult = mockMvc.perform(post("/api/v1/organization/departments")
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.manage")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DepartmentDtos.CreateRequest("Engineering", "ENG"))))
                .andExpect(status().isCreated())
                .andReturn();
        DepartmentDtos.Response department = objectMapper.readValue(
                createResult.getResponse().getContentAsString(), DepartmentDtos.Response.class);

        mockMvc.perform(post("/api/v1/organization/departments")
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.manage")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DepartmentDtos.CreateRequest("Engineering Again", "ENG"))))
                .andExpect(status().isConflict());

        mockMvc.perform(post("/api/v1/organization/teams")
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.manage")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new TeamDtos.CreateRequest(department.id(), "Platform", "PLAT"))))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/v1/organization/chart")
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.read"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.departments[0].code").value("ENG"))
                .andExpect(jsonPath("$.departments[0].teams[0].code").value("PLAT"));
    }

    @Test
    void reportingScopeAndCycleProtectionHoldAgainstRealDatabase() throws Exception {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();

        createRelation(b, a, LocalDate.now().minusDays(2));
        createRelation(c, b, LocalDate.now().minusDays(1));

        mockMvc.perform(get("/api/v1/organization/reporting-relations/scope/" + a)
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.read"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.employeeRefs", containsInAnyOrder(b.toString(), c.toString())));

        // a reporting to c would close the loop a -> b -> c -> a.
        mockMvc.perform(post("/api/v1/organization/reporting-relations")
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.manage")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ReportingRelationDtos.CreateRequest(a, c, LocalDate.now()))))
                .andExpect(status().isUnprocessableEntity());

        // b already has an active manager (a); a second active assignment must be rejected.
        mockMvc.perform(post("/api/v1/organization/reporting-relations")
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.manage")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ReportingRelationDtos.CreateRequest(b, c, LocalDate.now()))))
                .andExpect(status().isConflict());
    }

    @Test
    void managerOfReturnsOnlyTheDirectManagerNeverASkipLevelManager() throws Exception {
        UUID director = UUID.randomUUID();
        UUID manager = UUID.randomUUID();
        UUID employee = UUID.randomUUID();
        UUID nobody = UUID.randomUUID();
        createRelation(manager, director, LocalDate.now().minusDays(3));
        createRelation(employee, manager, LocalDate.now().minusDays(2));

        mockMvc.perform(get("/api/v1/organization/reporting-relations/manager-of/" + employee)
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.scope.read"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.managerEmployeeRef").value(manager.toString()));
        mockMvc.perform(get("/api/v1/organization/reporting-relations/manager-of/" + manager)
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.scope.read"))))
                .andExpect(jsonPath("$.managerEmployeeRef").value(director.toString()));
        // an employee with no active manager answers 200 with a null manager, not an error
        mockMvc.perform(get("/api/v1/organization/reporting-relations/manager-of/" + director)
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.scope.read"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.managerEmployeeRef").doesNotExist());
        mockMvc.perform(get("/api/v1/organization/reporting-relations/manager-of/" + nobody)
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.scope.read"))))
                .andExpect(jsonPath("$.managerEmployeeRef").doesNotExist());
        // the lookup is not open to callers without an organization capability
        mockMvc.perform(get("/api/v1/organization/reporting-relations/manager-of/" + employee)
                        .with(jwt().authorities(new SimpleGrantedAuthority("leave.read.self"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/organization/reporting-relations/manager-of/" + employee))
                .andExpect(status().isUnauthorized());
    }

    /**
     * Regression coverage for the least-privilege fix: Manager is granted
     * {@code organization.scope.read}, not {@code organization.read}/{@code manage}, so the
     * on-behalf-of team-scope relay (e.g. {@code OrganizationClient.resolveTeamScope} in
     * Employee/Leave/Attendance services) succeeds without exposing department/team/chart/
     * reporting-relation management data. Covers: team access (positive), an unrelated employee
     * correctly excluded from scope, and unauthorized callers denied.
     */
    @Test
    void organizationScopeReadResolvesTeamAccessWithoutExposingOrganizationManagementData() throws Exception {
        UUID manager = UUID.randomUUID();
        UUID directReport = UUID.randomUUID();
        UUID unrelatedEmployee = UUID.randomUUID();

        createRelation(directReport, manager, LocalDate.now().minusDays(1));
        // unrelatedEmployee has no reporting relation to manager at all.

        // Positive: organization.scope.read alone is sufficient to resolve team scope, and the
        // result correctly includes the real report and excludes the unrelated employee.
        mockMvc.perform(get("/api/v1/organization/reporting-relations/scope/" + manager)
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.scope.read"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.employeeRefs", containsInAnyOrder(directReport.toString())))
                .andExpect(jsonPath("$.employeeRefs").value(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.hasItem(unrelatedEmployee.toString()))));

        // Negative (least-privilege containment): organization.scope.read must not unlock any
        // organization-management endpoint - departments, teams, the chart, or the full
        // reporting-relations list all still require organization.read/manage.
        mockMvc.perform(get("/api/v1/organization/departments")
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.scope.read"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/organization/teams")
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.scope.read"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/organization/chart")
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.scope.read"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/organization/reporting-relations")
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.scope.read"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/organization/departments")
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.scope.read")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DepartmentDtos.CreateRequest("Should Not Create", "NOPE"))))
                .andExpect(status().isForbidden());

        // Negative (unauthorized users): a caller with neither organization.scope.read nor
        // organization.read/manage is denied, and an unauthenticated caller gets 401.
        mockMvc.perform(get("/api/v1/organization/reporting-relations/scope/" + manager)
                        .with(jwt().authorities(new SimpleGrantedAuthority("employee.read.self"))))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/organization/reporting-relations/scope/" + manager))
                .andExpect(status().isUnauthorized());

        // organization.read/manage holders (HR, Admin, Super Admin) keep working unaffected.
        mockMvc.perform(get("/api/v1/organization/reporting-relations/scope/" + manager)
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.read"))))
                .andExpect(status().isOk());
    }

    @Test
    void departmentSearchWithNoFiltersDoesNotFailOnParameterTypeInference() throws Exception {
        // Regression test for a real production bug: PostgreSQL's extended query protocol could
        // not infer a type for the standalone ":query is null"/":status is null" checks in
        // DepartmentRepository.search when both filters are omitted - the exact call every real
        // "GET /organization/departments" caller makes - causing a 500 with
        // "function lower(bytea) does not exist" against genuine PostgreSQL (never reproduced by
        // a mocked repository). This must return 200 with no filters applied.
        createDepartment("Engineering", "ENG-" + UUID.randomUUID());
        createDepartment("Finance", "FIN-" + UUID.randomUUID());

        mockMvc.perform(get("/api/v1/organization/departments")
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.read"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.total", greaterThanOrEqualTo(2)));
    }

    @Test
    void departmentSearchFiltersByQueryAndStatusAndPaginatesCorrectly() throws Exception {
        String uniqueMarker = UUID.randomUUID().toString().substring(0, 8);
        createDepartment("Engineering " + uniqueMarker, "ENG-" + uniqueMarker);
        createDepartment("Finance " + uniqueMarker, "FIN-" + uniqueMarker);
        createDepartment("Other " + UUID.randomUUID(), "OTH-" + UUID.randomUUID());

        // query filters by name/code, case-insensitively, without disturbing unrelated rows.
        mockMvc.perform(get("/api/v1/organization/departments")
                        .param("query", "engineering " + uniqueMarker)
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.read"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.total").value(1))
                .andExpect(jsonPath("$.items[0].code").value("ENG-" + uniqueMarker));

        // status filters independently of query.
        mockMvc.perform(get("/api/v1/organization/departments")
                        .param("status", "ACTIVE")
                        .param("query", uniqueMarker)
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.read"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.total").value(2));

        // pagination still works with filters applied.
        mockMvc.perform(get("/api/v1/organization/departments")
                        .param("query", uniqueMarker)
                        .param("page", "0")
                        .param("size", "1")
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.read"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.page.total").value(2));

        // a query that matches nothing returns an empty page, not an error.
        mockMvc.perform(get("/api/v1/organization/departments")
                        .param("query", "no-such-department-" + UUID.randomUUID())
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.read"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.total").value(0));
    }

    private void createDepartment(String name, String code) throws Exception {
        mockMvc.perform(post("/api/v1/organization/departments")
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.manage")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new DepartmentDtos.CreateRequest(name, code))))
                .andExpect(status().isCreated());
    }

    private void createRelation(UUID employeeRef, UUID managerRef, LocalDate start) throws Exception {
        mockMvc.perform(post("/api/v1/organization/reporting-relations")
                        .with(jwt().authorities(new SimpleGrantedAuthority("organization.manage")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ReportingRelationDtos.CreateRequest(employeeRef, managerRef, start))))
                .andExpect(status().isCreated());
    }
}
