package com.growdigitalbridge.attendance.client;

import com.growdigitalbridge.attendance.security.CurrentBearerToken;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Calls Organization Service directly (bounded, synchronous, one hop) to resolve the
 * authoritative set of employees reporting to a manager. This is the ONLY source of team
 * scope used anywhere in Attendance Service - no endpoint accepts a client-supplied team or
 * department identifier as an authorization input.
 *
 * The caller's own validated bearer token is relayed unmodified (on-behalf-of), never a
 * service credential or bypass. If Organization Service is unreachable or denies the
 * request, this fails closed (empty scope) rather than granting access.
 */
@Component
public class OrganizationClient {

    private static final Logger log = LoggerFactory.getLogger(OrganizationClient.class);

    private final RestClient restClient;

    public OrganizationClient(RestClient organizationRestClient) {
        this.restClient = organizationRestClient;
    }

    public Set<UUID> resolveTeamScope(UUID managerEmployeeRef) {
        String token = CurrentBearerToken.resolve();
        if (token == null) {
            return Set.of();
        }
        try {
            ScopeResponse response = restClient.get()
                    .uri("/api/v1/organization/reporting-relations/scope/{managerEmployeeRef}", managerEmployeeRef)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .body(ScopeResponse.class);
            return response == null || response.employeeRefs() == null ? Set.of() : Set.copyOf(response.employeeRefs());
        } catch (RestClientException e) {
            log.warn("Failed to resolve team scope from Organization Service for manager {}: {}", managerEmployeeRef, e.getMessage());
            return Set.of();
        }
    }

    /** Whether {@code managerEmployeeRef} is the employee's direct manager. Fails closed: false if unknown. */
    public boolean isDirectManager(UUID managerEmployeeRef, UUID employeeRef) {
        String token = CurrentBearerToken.resolve();
        if (token == null) {
            return false;
        }
        try {
            ManagerResponse response = restClient.get()
                    .uri("/api/v1/organization/reporting-relations/manager-of/{employeeRef}", employeeRef)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .body(ManagerResponse.class);
            return response != null && managerEmployeeRef.equals(response.managerEmployeeRef());
        } catch (RestClientException e) {
            log.warn("Failed to resolve the direct manager from Organization Service for employee {}: {}", employeeRef, e.getMessage());
            return false;
        }
    }

    private record ManagerResponse(UUID employeeRef, UUID managerEmployeeRef) { }

    private record ScopeResponse(UUID managerEmployeeRef, List<UUID> employeeRefs) { }
}
