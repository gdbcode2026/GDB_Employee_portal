package com.growdigitalbridge.leave.service;

import com.growdigitalbridge.leave.client.EmployeeClient;
import com.growdigitalbridge.leave.client.OrganizationClient;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * The single place that decides whether a caller may see or act on a given employee's leave
 * data. {@code team} visibility is always resolved by asking Organization Service for the
 * caller's reporting subtree, and "self" is always resolved by asking Employee Service for
 * the caller's own employee reference - there is no code path anywhere that accepts a
 * client-supplied employee, team, or department identifier for these decisions.
 */
@Component
public class LeaveAccessGuard {

    private final EmployeeClient employeeClient;
    private final OrganizationClient organizationClient;

    public LeaveAccessGuard(EmployeeClient employeeClient, OrganizationClient organizationClient) {
        this.employeeClient = employeeClient;
        this.organizationClient = organizationClient;
    }

    public Optional<UUID> resolveSelf(Authentication authentication) {
        return employeeClient.resolveSelfEmployeeRef();
    }

    /** Whether {@code targetEmployeeRef} is in the caller's own reporting subtree per Organization Service. */
    public boolean isWithinCallersTeamScope(Authentication authentication, UUID targetEmployeeRef) {
        return resolveSelf(authentication)
                .map(self -> organizationClient.resolveTeamScope(self).contains(targetEmployeeRef))
                .orElse(false);
    }

    /** Shared "team or all" authorization check for approval-style actions (see OrganizationScopeChecker in Attendance Service). */
    public boolean canActOnBehalfOf(Authentication authentication, UUID targetEmployeeRef, String teamAuthority, String allAuthority) {
        if (hasAuthority(authentication, allAuthority)) {
            return true;
        }
        return hasAuthority(authentication, teamAuthority) && isWithinCallersTeamScope(authentication, targetEmployeeRef);
    }

    /** The caller's realm roles from the validated token (HR, SUPER_ADMIN, ...). Empty when the token carries none. */
    public Set<String> rolesOf(Authentication authentication) {
        if (authentication instanceof JwtAuthenticationToken token) {
            List<String> roles = token.getToken().getClaimAsStringList("roles");
            return roles == null ? Set.of() : Set.copyOf(roles);
        }
        return Set.of();
    }

    /** The employee's direct manager (one level). Empty if none, or if Organization Service cannot be reached. */
    public Optional<UUID> directManagerOf(UUID employeeRef) {
        return organizationClient.resolveDirectManager(employeeRef);
    }

    /** Never null: a missing answer is "unknown". */
    public OrganizationClient.ManagerLookup directManagerLookupOf(UUID employeeRef) {
        OrganizationClient.ManagerLookup lookup = organizationClient.lookupDirectManager(employeeRef);
        return lookup == null ? OrganizationClient.ManagerLookup.UNKNOWN : lookup;
    }

    public Set<UUID> teamScopeOf(UUID managerRef) {
        return organizationClient.resolveTeamScope(managerRef);
    }

    public ApprovalPolicy.Approver approverOf(Authentication authentication) {
        return new ApprovalPolicy.Approver(resolveSelf(authentication).orElse(null),
                hasAuthority(authentication, "leave.approve.all"), hasAuthority(authentication, "leave.approve.team"),
                rolesOf(authentication));
    }

    public ListScope resolveListScope(Authentication authentication) {
        if (hasAuthority(authentication, "leave.read.all")) {
            return ListScope.all();
        }
        if (hasAuthority(authentication, "leave.read.team")) {
            Optional<UUID> self = resolveSelf(authentication);
            if (self.isEmpty()) {
                return ListScope.denied();
            }
            return ListScope.restrictedTo(organizationClient.resolveTeamScope(self.get()));
        }
        if (hasAuthority(authentication, "leave.read.self")) {
            Optional<UUID> self = resolveSelf(authentication);
            return self.map(id -> ListScope.restrictedTo(Set.of(id))).orElseGet(ListScope::denied);
        }
        return ListScope.denied();
    }

    private boolean hasAuthority(Authentication authentication, String authority) {
        return authentication.getAuthorities().stream().anyMatch(granted -> granted.getAuthority().equals(authority));
    }

    public record ListScope(boolean allowed, boolean unrestricted, Set<UUID> allowedIds) {
        public static ListScope all() { return new ListScope(true, true, Set.of()); }
        public static ListScope restrictedTo(Set<UUID> ids) { return new ListScope(true, false, ids); }
        public static ListScope denied() { return new ListScope(false, false, Set.of()); }
    }
}
