package com.growdigitalbridge.leave.client;

import com.growdigitalbridge.leave.security.CurrentBearerToken;
import java.util.List;
import java.util.Optional;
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
 * scope used anywhere in Leave Service - no endpoint accepts a client-supplied team or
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

    /**
     * The employee's current DIRECT manager (one level only). Empty when the employee has no active
     * manager - and also when Organization Service cannot be reached, which fails closed: nobody is
     * then treated as the manager.
     */
    public Optional<UUID> resolveDirectManager(UUID employeeRef) {
        return lookupDirectManager(employeeRef).manager();
    }

    /**
     * Like {@link #resolveDirectManager}, but says whether the answer is actually known. A caller whose
     * token is not allowed to read reporting relations (for example a plain employee) gets "unknown",
     * which must never be mistaken for "this employee has no manager".
     */
    public ManagerLookup lookupDirectManager(UUID employeeRef) {
        String token = CurrentBearerToken.resolve();
        if (token == null) {
            return ManagerLookup.UNKNOWN;
        }
        try {
            ManagerResponse response = restClient.get()
                    .uri("/api/v1/organization/reporting-relations/manager-of/{employeeRef}", employeeRef)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .body(ManagerResponse.class);
            if (response == null) {
                return ManagerLookup.UNKNOWN;
            }
            return response.managerEmployeeRef() == null ? ManagerLookup.NO_MANAGER : ManagerLookup.of(response.managerEmployeeRef());
        } catch (RestClientException e) {
            log.warn("Failed to resolve the direct manager of employee {} from Organization Service: {}", employeeRef, e.getMessage());
            return ManagerLookup.UNKNOWN;
        }
    }

    /** known=false means Organization Service could not (or would not) answer. */
    public record ManagerLookup(boolean known, Optional<UUID> manager) {
        public static final ManagerLookup UNKNOWN = new ManagerLookup(false, Optional.empty());
        public static final ManagerLookup NO_MANAGER = new ManagerLookup(true, Optional.empty());

        public static ManagerLookup of(UUID manager) {
            return new ManagerLookup(true, Optional.of(manager));
        }

        public boolean confirmedNoManager() {
            return known && manager.isEmpty();
        }
    }

    private record ManagerResponse(UUID employeeRef, UUID managerEmployeeRef) { }

    private record ScopeResponse(UUID managerEmployeeRef, List<UUID> employeeRefs) { }
}
