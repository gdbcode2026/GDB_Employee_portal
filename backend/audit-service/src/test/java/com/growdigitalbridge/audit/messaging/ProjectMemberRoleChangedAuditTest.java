package com.growdigitalbridge.audit.messaging;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.growdigitalbridge.audit.domain.AuditEntry;
import com.growdigitalbridge.audit.repository.AuditEntryRepository;
import com.growdigitalbridge.audit.repository.ProcessedEventRepository;
import com.growdigitalbridge.platform.common.event.DomainEvent;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * Compatibility check for Project Service's {@code project.member-role-changed.v1}: the catch-all
 * consumer records it from the shared envelope without any change to Audit Service. The payload
 * mirrors what Project Service writes.
 */
@Testcontainers
@SpringBootTest
class ProjectMemberRoleChangedAuditTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    @Container
    @ServiceConnection
    static RabbitMQContainer RABBITMQ = new RabbitMQContainer("rabbitmq:4.1-management-alpine");

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private AuditEntryRepository auditEntryRepository;

    @Autowired
    private ProcessedEventRepository processedEventRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void recordsAProjectMemberRoleChangeWithItsActorInTheMetadata() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID employeeId = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();
        Map<String, Object> payload = Map.of("projectId", projectId.toString(), "employeeId", employeeId.toString(),
                "oldRole", "MEMBER", "newRole", "LEAD", "actorId", "manager-subject");
        DomainEvent event = new DomainEvent(eventId, "project.member-role-changed.v1", 1, Instant.now(), correlationId,
                "project-service", projectId, payload);

        rabbitTemplate.convertAndSend("gdb.domain.events", "project.member-role-changed.v1", event);
        awaitProcessed(eventId);

        assertThat(auditEntryRepository.findAll())
                .filteredOn(entry -> entry.getResourceRef().equals(projectId.toString()))
                .singleElement()
                .satisfies(entry -> {
                    assertThat(entry.getAction()).isEqualTo("project.member-role-changed.v1");
                    assertThat(entry.getResourceType()).isEqualTo("Project");
                    assertThat(entry.getOutcome()).isEqualTo("SUCCESS");
                    assertThat(entry.getCorrelationId()).isEqualTo(correlationId);
                    // Existing consumer behaviour for every event: actor_ref holds the producing service.
                    assertThat(entry.getActorRef()).isEqualTo("project-service");
                    assertMetadata(entry, payload);
                });
    }

    private void assertMetadata(AuditEntry entry, Map<String, Object> payload) throws Exception {
        JsonNode metadata = objectMapper.readTree(entry.getMetadataJson());
        assertThat(metadata).isEqualTo(objectMapper.valueToTree(payload));
    }

    private void awaitProcessed(UUID eventId) throws InterruptedException {
        for (int attempt = 0; attempt < 30; attempt++) {
            if (processedEventRepository.existsById(eventId)) {
                return;
            }
            Thread.sleep(300);
        }
        fail("Event " + eventId + " was not processed in time");
    }
}
