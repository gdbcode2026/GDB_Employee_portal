package com.growdigitalbridge.project;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.growdigitalbridge.project.client.EmployeeClient;
import com.growdigitalbridge.project.client.OrganizationClient;
import com.growdigitalbridge.project.domain.OutboxEvent;
import com.growdigitalbridge.project.repository.OutboxEventRepository;
import com.growdigitalbridge.project.repository.ProjectMembershipRepository;
import com.growdigitalbridge.project.repository.ProjectRepository;
import com.growdigitalbridge.project.repository.TaskRepository;
import com.growdigitalbridge.project.service.OutboxEventWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.lifecycle.Startables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Shared base for the Project API tests: real Flyway schema, JPA, security filter chain and
 * transactions against throwaway PostgreSQL and RabbitMQ containers. Only the other services
 * (Employee, Organization) and the token decoder are mocked. The containers are started once
 * for all subclasses so that one Spring context is reused; every test therefore uses its own
 * random employees and project codes.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
abstract class AbstractProjectApiTest {

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    @ServiceConnection
    static final RabbitMQContainer RABBITMQ = new RabbitMQContainer("rabbitmq:4.1-management-alpine");

    static {
        Startables.deepStart(POSTGRES, RABBITMQ).join();
    }

    static final String MANAGE = "project.manage";
    static final String READ = "project.read";
    static final String TASK_SELF = "task.manage.self";
    static final String TASK_TEAM = "task.manage.team";
    static final String SUBJECT = "subject-under-test";

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired ProjectRepository projectRepository;
    @Autowired ProjectMembershipRepository membershipRepository;
    @Autowired TaskRepository taskRepository;
    @Autowired OutboxEventRepository outboxRepository;

    @MockitoBean EmployeeClient employeeClient;
    @MockitoBean OrganizationClient organizationClient;
    @MockitoBean JwtDecoder jwtDecoder;
    @MockitoSpyBean OutboxEventWriter outboxEventWriter;

    /** Signs in as {@code self} (null: identity without an employee profile) holding {@code authorities}. */
    RequestPostProcessor as(UUID self, String... authorities) {
        when(employeeClient.resolveSelfEmployeeRef()).thenReturn(Optional.ofNullable(self));
        return caller(authorities);
    }

    static RequestPostProcessor caller(String... authorities) {
        return jwt().jwt(token -> token.subject(SUBJECT))
                .authorities(Arrays.stream(authorities).map(SimpleGrantedAuthority::new).toArray(SimpleGrantedAuthority[]::new));
    }

    RequestPostProcessor admin() {
        return caller(MANAGE);
    }

    static String uniqueCode() {
        return "C-" + UUID.randomUUID().toString().substring(0, 12);
    }

    /** Builds a JSON object from key/value pairs; a null value is sent as JSON null. */
    String body(Object... keysAndValues) throws Exception {
        Map<String, Object> values = new HashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            values.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return objectMapper.writeValueAsString(values);
    }

    MvcResult perform(MockHttpServletRequestBuilder request, RequestPostProcessor who) throws Exception {
        return mockMvc.perform(request.with(who)).andReturn();
    }

    MvcResult send(MockHttpServletRequestBuilder request, RequestPostProcessor who, String json) throws Exception {
        return perform(request.contentType(MediaType.APPLICATION_JSON).content(json), who);
    }

    /** Asserts the status (showing the response body on failure) and returns the parsed body. */
    JsonNode expect(int status, MvcResult result) throws Exception {
        String content = result.getResponse().getContentAsString();
        // The cause comes first: the response body deliberately hides it.
        assertThat(result.getResponse().getStatus())
                .as("cause: %s | %s %s -> %s", result.getResolvedException(),
                        result.getRequest().getMethod(), result.getRequest().getRequestURI(), content)
                .isEqualTo(status);
        return content.isBlank() ? objectMapper.nullNode() : objectMapper.readTree(content);
    }

    UUID createProject(UUID owner, String code, String name) throws Exception {
        return id(expect(201, send(post("/api/v1/projects"), as(owner, MANAGE), body("code", code, "name", name))));
    }

    UUID createProject(UUID owner) throws Exception {
        String code = uniqueCode();
        return createProject(owner, code, "Project " + code);
    }

    UUID addMember(UUID projectId, UUID employee) throws Exception {
        return id(expect(201, send(post("/api/v1/projects/" + projectId + "/members"), admin(), body("employeeRef", employee))));
    }

    MvcResult updateMember(UUID projectId, UUID memberId, String json) throws Exception {
        return send(patch("/api/v1/projects/" + projectId + "/members/" + memberId), admin(), json);
    }

    UUID createTask(UUID projectId, UUID assignee, String title) throws Exception {
        return id(expect(201, send(post("/api/v1/projects/" + projectId + "/tasks"), admin(),
                body("assigneeRef", assignee, "title", title))));
    }

    JsonNode task(UUID projectId, UUID taskId) throws Exception {
        for (JsonNode item : expect(200, perform(get("/api/v1/projects/" + projectId + "/tasks?size=200"), admin())).get("items")) {
            if (item.get("id").asText().equals(taskId.toString())) {
                return item;
            }
        }
        throw new AssertionError("Task " + taskId + " is not listed in project " + projectId);
    }

    static UUID id(JsonNode node) {
        return UUID.fromString(node.get("id").asText());
    }

    /** Ids from a collection response ({@code items}) in response order. */
    List<UUID> listIds(String url, RequestPostProcessor who) throws Exception {
        List<UUID> ids = new ArrayList<>();
        expect(200, perform(get(url), who)).get("items").forEach(item -> ids.add(id(item)));
        return ids;
    }

    List<OutboxEvent> events(UUID aggregateId) {
        return outboxRepository.findAll().stream()
                .filter(event -> event.getAggregateId().equals(aggregateId))
                .sorted(Comparator.comparing(OutboxEvent::getOccurredAt))
                .toList();
    }

    List<String> eventTypes(UUID aggregateId) {
        return events(aggregateId).stream().map(OutboxEvent::getEventType).toList();
    }

    JsonNode payload(OutboxEvent event) throws Exception {
        return objectMapper.readTree(event.getPayload());
    }

    /**
     * Makes a second transaction commit a change to the same row while the request under test
     * is still open (just before it writes its outbox event), so that request is working from a
     * stale version.
     */
    void modifyConcurrently(String table, UUID rowId) {
        TransactionTemplate competing = new TransactionTemplate(transactionManager);
        competing.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        doAnswer(invocation -> {
            competing.executeWithoutResult(status ->
                    jdbc.update("update " + table + " set version = version + 1 where id = ?", rowId));
            return invocation.callRealMethod();
        }).when(outboxEventWriter).write(anyString(), any(), any(), any());
    }
}
