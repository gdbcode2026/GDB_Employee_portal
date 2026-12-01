package com.growdigitalbridge.project.service;

import com.growdigitalbridge.project.api.dto.ProjectMembershipDtos;
import com.growdigitalbridge.project.domain.MembershipRole;
import com.growdigitalbridge.project.domain.MembershipStatus;
import com.growdigitalbridge.project.domain.Project;
import com.growdigitalbridge.project.domain.ProjectMembership;
import com.growdigitalbridge.project.domain.ProjectStatus;
import com.growdigitalbridge.project.repository.ProjectMembershipRepository;
import com.growdigitalbridge.project.repository.ProjectRepository;
import com.growdigitalbridge.project.service.exception.ConflictException;
import com.growdigitalbridge.project.service.exception.InvalidRequestException;
import com.growdigitalbridge.project.service.exception.ResourceNotFoundException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owns project membership. Business rules: an inactive project accepts removals only; the project
 * owner stays an active LEAD (there is no ownership transfer); a removed membership's role changes
 * only as part of reactivating it; and every actual role change is published as
 * {@code project.member-role-changed.v1} in the same transaction.
 */
@Service
public class ProjectMembershipService {

    private final ProjectMembershipRepository repository;
    private final ProjectRepository projectRepository;
    private final ProjectAccessGuard accessGuard;
    private final OutboxEventWriter outboxEventWriter;

    public ProjectMembershipService(ProjectMembershipRepository repository, ProjectRepository projectRepository,
                                     ProjectAccessGuard accessGuard, OutboxEventWriter outboxEventWriter) {
        this.repository = repository;
        this.projectRepository = projectRepository;
        this.accessGuard = accessGuard;
        this.outboxEventWriter = outboxEventWriter;
    }

    /** A project's team is visible to the same callers as the project itself; others get the same 404 as for no project. */
    @Transactional(readOnly = true)
    public List<ProjectMembershipDtos.Response> list(Authentication authentication, UUID projectId) {
        requireProject(projectId);
        if (!accessGuard.canViewProject(authentication, projectId)) {
            throw new ResourceNotFoundException("Project " + projectId + " was not found.");
        }
        return repository.findByProjectId(projectId).stream()
                .filter(membership -> membership.getStatus() == MembershipStatus.ACTIVE)
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public ProjectMembershipDtos.Response add(UUID projectId, ProjectMembershipDtos.AddRequest request, String actor, UUID correlationId) {
        Project project = requireProject(projectId);
        if (project.getStatus() != ProjectStatus.ACTIVE) {
            throw new InvalidRequestException("Members cannot be added or reactivated in an inactive project.");
        }
        MembershipRole role = request.role() != null ? request.role() : MembershipRole.MEMBER;
        Instant now = Instant.now();

        ProjectMembership membership = repository.findByProjectIdAndEmployeeRef(projectId, request.employeeRef()).orElse(null);
        if (membership != null && membership.getStatus() == MembershipStatus.ACTIVE) {
            throw new ConflictException("Employee " + request.employeeRef() + " is already an active member of this project.");
        }
        if (isOwner(project, request.employeeRef()) && role != MembershipRole.LEAD) {
            throw new InvalidRequestException("The project owner must keep the LEAD role.");
        }
        MembershipRole previousRole = null;
        if (membership != null) {
            previousRole = membership.getRole();
            membership.reactivate(role, actor, now);
        } else {
            membership = new ProjectMembership(UUID.randomUUID(), projectId, request.employeeRef(), role, actor, now);
            repository.save(membership);
        }

        publishMemberAdded(membership, correlationId);
        if (previousRole != null && previousRole != role) {
            publishRoleChanged(membership, previousRole, actor, correlationId);
        }
        return toResponse(membership);
    }

    @Transactional
    public ProjectMembershipDtos.Response update(UUID projectId, UUID memberId, ProjectMembershipDtos.UpdateRequest request,
                                                  String actor, UUID correlationId) {
        Project project = requireProject(projectId);
        ProjectMembership membership = repository.findById(memberId)
                .filter(candidate -> candidate.getProjectId().equals(projectId))
                .orElseThrow(() -> new ResourceNotFoundException("Project member " + memberId + " was not found."));
        if (request.role() == null && request.status() == null) {
            throw new InvalidRequestException("Either role or status must be provided.");
        }

        boolean removed = membership.getStatus() == MembershipStatus.REMOVED;
        if (request.status() == MembershipStatus.REMOVED && request.role() != null) {
            throw new InvalidRequestException("A role cannot be sent together with a removal.");
        }
        if (removed && request.role() != null && request.status() != MembershipStatus.ACTIVE) {
            throw new InvalidRequestException("The role of a removed membership can be changed only while reactivating it.");
        }

        boolean removing = !removed && request.status() == MembershipStatus.REMOVED;
        boolean reactivating = removed && request.status() == MembershipStatus.ACTIVE;
        MembershipRole previousRole = membership.getRole();
        MembershipRole role = request.role() != null ? request.role() : previousRole;
        boolean changingRole = role != previousRole;

        if (isOwner(project, membership.getEmployeeRef())) {
            if (request.status() == MembershipStatus.REMOVED) {
                throw new InvalidRequestException("The project owner cannot be removed from the project.");
            }
            if (role != MembershipRole.LEAD) {
                throw new InvalidRequestException("The project owner must keep the LEAD role.");
            }
        }
        if (project.getStatus() != ProjectStatus.ACTIVE && (reactivating || changingRole)) {
            throw new InvalidRequestException("Members cannot be reactivated or change role in an inactive project.");
        }

        Instant now = Instant.now();
        if (removing) {
            membership.remove(actor, now);
            outboxEventWriter.write("project.member-removed.v1", projectId, Map.of(
                    "projectId", projectId.toString(), "employeeId", membership.getEmployeeRef().toString()), correlationId);
        } else if (reactivating) {
            membership.reactivate(role, actor, now);
            publishMemberAdded(membership, correlationId);
        } else if (changingRole) {
            membership.changeRole(role, actor, now);
        }
        if (changingRole) {
            publishRoleChanged(membership, previousRole, actor, correlationId);
        }

        return toResponse(membership);
    }

    private void publishMemberAdded(ProjectMembership membership, UUID correlationId) {
        outboxEventWriter.write("project.member-added.v1", membership.getProjectId(), Map.of(
                "projectId", membership.getProjectId().toString(),
                "employeeId", membership.getEmployeeRef().toString(),
                "role", membership.getRole().name()), correlationId);
    }

    private void publishRoleChanged(ProjectMembership membership, MembershipRole previousRole, String actor, UUID correlationId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("projectId", membership.getProjectId().toString());
        payload.put("employeeId", membership.getEmployeeRef().toString());
        payload.put("oldRole", previousRole.name());
        payload.put("newRole", membership.getRole().name());
        // The validated token subject, as recorded in the row's updated_by column.
        payload.put("actorId", actor);
        outboxEventWriter.write("project.member-role-changed.v1", membership.getProjectId(), payload, correlationId);
    }

    private static boolean isOwner(Project project, UUID employeeRef) {
        return project.getOwnerRef().equals(employeeRef);
    }

    private Project requireProject(UUID projectId) {
        return projectRepository.findById(projectId)
                .orElseThrow(() -> new ResourceNotFoundException("Project " + projectId + " was not found."));
    }

    private ProjectMembershipDtos.Response toResponse(ProjectMembership membership) {
        return new ProjectMembershipDtos.Response(membership.getId(), membership.getProjectId(), membership.getEmployeeRef(),
                membership.getRole(), membership.getStatus(), membership.getCreatedAt(), membership.getUpdatedAt());
    }
}
