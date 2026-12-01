package com.growdigitalbridge.project.service;

import com.growdigitalbridge.project.client.EmployeeClient;
import com.growdigitalbridge.project.client.OrganizationClient;
import com.growdigitalbridge.project.domain.MembershipStatus;
import com.growdigitalbridge.project.repository.ProjectMembershipRepository;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * The single place that decides whether a caller may see or act on a given project/task.
 * "self" is always resolved by asking Employee Service for the caller's own employee
 * reference, and "team" is always resolved by asking Organization Service for the caller's
 * reporting subtree - there is no code path anywhere that accepts a client-supplied
 * employee, team, or project-membership identifier for these decisions.
 *
 * {@code project.manage} is treated as authority over every project (including its tasks),
 * since API.md's "Read/manage per membership" wording only qualifies plain {@code
 * project.read}, and RBAC.md defines no separate {@code task.manage.all} permission for an
 * administrator to fall back on.
 */
@Component
public class ProjectAccessGuard {

    private final EmployeeClient employeeClient;
    private final OrganizationClient organizationClient;
    private final ProjectMembershipRepository membershipRepository;

    public ProjectAccessGuard(EmployeeClient employeeClient, OrganizationClient organizationClient,
                               ProjectMembershipRepository membershipRepository) {
        this.employeeClient = employeeClient;
        this.organizationClient = organizationClient;
        this.membershipRepository = membershipRepository;
    }

    public Optional<UUID> resolveSelf(Authentication authentication) {
        return employeeClient.resolveSelfEmployeeRef();
    }

    public boolean canManageProjects(Authentication authentication) {
        return hasAuthority(authentication, "project.manage");
    }

    public boolean isActiveMember(UUID projectId, UUID employeeRef) {
        return membershipRepository.existsByProjectIdAndEmployeeRefAndStatus(projectId, employeeRef, MembershipStatus.ACTIVE);
    }

    /** Whether the caller may view a specific project: project.manage sees everything, project.read requires membership. */
    public boolean canViewProject(Authentication authentication, UUID projectId) {
        if (canManageProjects(authentication)) {
            return true;
        }
        if (!hasAuthority(authentication, "project.read")) {
            return false;
        }
        return resolveSelf(authentication).map(self -> isActiveMember(projectId, self)).orElse(false);
    }

    public ProjectListScope resolveProjectListScope(Authentication authentication) {
        if (canManageProjects(authentication)) {
            return ProjectListScope.all();
        }
        if (hasAuthority(authentication, "project.read")) {
            Optional<UUID> self = resolveSelf(authentication);
            if (self.isEmpty()) {
                return ProjectListScope.denied();
            }
            return ProjectListScope.restrictedTo(membershipRepository.findProjectIdsByEmployeeRefAndStatus(self.get(), MembershipStatus.ACTIVE));
        }
        return ProjectListScope.denied();
    }

    public boolean isRemovedMember(UUID projectId, UUID employeeRef) {
        return membershipRepository.existsByProjectIdAndEmployeeRefAndStatus(projectId, employeeRef, MembershipStatus.REMOVED);
    }

    /**
     * Resolves who the caller is and whose tasks their authorities reach: themself
     * (task.manage.self or task.manage.team) and, with task.manage.team, the employees reporting
     * to them. Project membership is applied per task by {@link #canAccessTask}.
     * {@code project.manage} bypasses this entirely (unrestricted).
     */
    public TaskScope resolveTaskScope(Authentication authentication) {
        if (canManageProjects(authentication)) {
            return TaskScope.all();
        }
        boolean hasSelf = hasAuthority(authentication, "task.manage.self");
        boolean hasTeam = hasAuthority(authentication, "task.manage.team");
        if (!hasSelf && !hasTeam) {
            return TaskScope.denied();
        }
        Optional<UUID> self = resolveSelf(authentication);
        if (self.isEmpty()) {
            return TaskScope.denied();
        }
        Set<UUID> reportRefs = new HashSet<>();
        if (hasTeam) {
            reportRefs.addAll(organizationClient.resolveTeamScope(self.get()));
            reportRefs.remove(self.get());
        }
        return TaskScope.restrictedTo(self.get(), reportRefs, hasTeam);
    }

    /**
     * Whether the caller may see and update a task of {@code projectId} assigned to
     * {@code assigneeRef} (null for an unassigned task):
     * <ul>
     * <li>their own task, only while an active member of that project;</li>
     * <li>an unassigned task, only as a team lead who is an active member of that project;</li>
     * <li>a report's task, unless they have been removed from that project. Reporting line is
     * enough here even for a lead who never joined, but confers nothing else.</li>
     * </ul>
     * The project membership role ({@code LEAD}/{@code MEMBER}) is not consulted.
     * {@code TaskRepository#searchVisible} applies the same rule to listings.
     */
    public boolean canAccessTask(TaskScope scope, UUID projectId, UUID assigneeRef) {
        if (!scope.allowed()) {
            return false;
        }
        if (scope.unrestricted()) {
            return true;
        }
        if (assigneeRef == null) {
            return scope.leadsTeam() && isActiveMember(projectId, scope.self());
        }
        if (assigneeRef.equals(scope.self())) {
            return isActiveMember(projectId, scope.self());
        }
        return scope.reportRefs().contains(assigneeRef) && !isRemovedMember(projectId, scope.self());
    }

    /**
     * Whether the caller may change any field of the task: project.manage, or a team lead who may
     * access it. With only task.manage.self, TaskService limits the caller to status and priority.
     */
    public boolean canFullyManageTask(TaskScope scope, UUID projectId, UUID assigneeRef) {
        return (scope.unrestricted() || scope.leadsTeam()) && canAccessTask(scope, projectId, assigneeRef);
    }

    /** Whom the caller may give a task to: without project.manage, only themself or a report. */
    public boolean mayAssignTo(TaskScope scope, UUID assigneeRef) {
        return scope.unrestricted()
                || (scope.allowed() && (assigneeRef.equals(scope.self()) || scope.reportRefs().contains(assigneeRef)));
    }

    private boolean hasAuthority(Authentication authentication, String authority) {
        return authentication.getAuthorities().stream().anyMatch(granted -> granted.getAuthority().equals(authority));
    }

    public record ProjectListScope(boolean allowed, boolean unrestricted, Set<UUID> allowedProjectIds) {
        public static ProjectListScope all() { return new ProjectListScope(true, true, Set.of()); }
        public static ProjectListScope restrictedTo(Set<UUID> ids) { return new ProjectListScope(true, false, ids); }
        public static ProjectListScope denied() { return new ProjectListScope(false, false, Set.of()); }
    }

    /** {@code self} is null when unrestricted or denied; {@code leadsTeam} means task.manage.team or unrestricted. */
    public record TaskScope(boolean allowed, boolean unrestricted, UUID self, Set<UUID> reportRefs, boolean leadsTeam) {
        public static TaskScope all() { return new TaskScope(true, true, null, Set.of(), true); }
        public static TaskScope restrictedTo(UUID self, Set<UUID> reportRefs, boolean leadsTeam) {
            return new TaskScope(true, false, self, Set.copyOf(reportRefs), leadsTeam);
        }
        public static TaskScope denied() { return new TaskScope(false, false, null, Set.of(), false); }

        /** Employees whose assigned tasks the caller's authorities reach, before project membership is applied. */
        public Set<UUID> assigneeRefs() {
            Set<UUID> refs = new HashSet<>(reportRefs);
            if (self != null) {
                refs.add(self);
            }
            return refs;
        }
    }
}
