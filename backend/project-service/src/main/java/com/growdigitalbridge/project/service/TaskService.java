package com.growdigitalbridge.project.service;

import com.growdigitalbridge.project.api.dto.PageResponse;
import com.growdigitalbridge.project.api.dto.TaskDtos;
import com.growdigitalbridge.project.domain.Project;
import com.growdigitalbridge.project.domain.ProjectStatus;
import com.growdigitalbridge.project.domain.Task;
import com.growdigitalbridge.project.domain.TaskPriority;
import com.growdigitalbridge.project.domain.TaskStatus;
import com.growdigitalbridge.project.repository.ProjectRepository;
import com.growdigitalbridge.project.repository.TaskRepository;
import com.growdigitalbridge.project.service.exception.InvalidRequestException;
import com.growdigitalbridge.project.service.exception.ResourceNotFoundException;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owns tasks within a project. Visibility/authorization follows API.md's "Task read/manage
 * self/team; ... validate membership and state": nested project listing additionally
 * requires the caller to be a project member (unless they hold project.manage), and any
 * assignee supplied on create/update must itself be an active member of the task's project.
 * Which tasks a caller may see or change is decided by {@link ProjectAccessGuard}; without
 * project.manage they may assign only to themself or a report. An inactive project accepts no
 * new tasks and no reassignment; status and priority of existing tasks may still change.
 */
@Service
public class TaskService {

    /** Stands in for an empty report list, which a query's {@code in} clause cannot take. */
    private static final Set<UUID> NO_REPORTS = Set.of(new UUID(0L, 0L));

    private final TaskRepository repository;
    private final ProjectRepository projectRepository;
    private final ProjectAccessGuard accessGuard;
    private final OutboxEventWriter outboxEventWriter;

    public TaskService(TaskRepository repository, ProjectRepository projectRepository,
                        ProjectAccessGuard accessGuard, OutboxEventWriter outboxEventWriter) {
        this.repository = repository;
        this.projectRepository = projectRepository;
        this.accessGuard = accessGuard;
        this.outboxEventWriter = outboxEventWriter;
    }

    @Transactional
    public TaskDtos.Response create(Authentication authentication, UUID projectId, TaskDtos.CreateRequest request,
                                     String actor, UUID correlationId) {
        Project project = requireProject(projectId);
        ProjectAccessGuard.TaskScope scope = accessGuard.resolveTaskScope(authentication);
        if (!scope.unrestricted()) {
            if (!scope.allowed()) {
                throw new ResourceNotFoundException("No employee profile is linked to this identity.");
            }
            if (!accessGuard.isActiveMember(projectId, scope.self())) {
                throw new ResourceNotFoundException("Project " + projectId + " was not found.");
            }
        }
        requireActive(project, "Tasks cannot be created in an inactive project.");
        if (request.assigneeRef() != null) {
            requireValidAssignee(scope, projectId, request.assigneeRef());
        }

        Instant now = Instant.now();
        TaskPriority priority = request.priority() != null ? request.priority() : TaskPriority.MEDIUM;
        Task task = new Task(UUID.randomUUID(), projectId, request.assigneeRef(), request.title(), request.description(),
                priority, request.dueDate(), actor, now);
        repository.save(task);

        outboxEventWriter.write("task.created.v1", task.getId(), Map.of(
                "taskId", task.getId().toString(),
                "projectId", projectId.toString(),
                "assigneeId", request.assigneeRef() == null ? "" : request.assigneeRef().toString()), correlationId);

        return toResponse(task);
    }

    @Transactional(readOnly = true)
    public PageResponse<TaskDtos.Response> listInProject(Authentication authentication, UUID projectId, TaskStatus status,
                                                           TaskPriority priority, UUID assigneeId, Pageable pageable) {
        requireProject(projectId);
        if (accessGuard.canManageProjects(authentication)) {
            return PageResponse.of(repository.searchInProject(projectId, status, priority, assigneeId, pageable).map(this::toResponse));
        }
        UUID self = accessGuard.resolveSelf(authentication)
                .orElseThrow(() -> new ResourceNotFoundException("Project " + projectId + " was not found."));
        if (!accessGuard.isActiveMember(projectId, self)) {
            throw new ResourceNotFoundException("Project " + projectId + " was not found.");
        }
        ProjectAccessGuard.TaskScope scope = accessGuard.resolveTaskScope(authentication);
        if (!scope.allowed()) {
            throw new AccessDeniedException("Listing tasks requires self or team task authority.");
        }
        return listVisible(scope, projectId, status, priority, assigneeId, pageable);
    }

    @Transactional(readOnly = true)
    public PageResponse<TaskDtos.Response> listSelf(Authentication authentication, TaskStatus status, TaskPriority priority, Pageable pageable) {
        UUID self = accessGuard.resolveSelf(authentication)
                .orElseThrow(() -> new ResourceNotFoundException("No employee profile is linked to this identity."));
        return PageResponse.of(repository.searchForAssignee(self, status, priority, pageable).map(this::toResponse));
    }

    @Transactional(readOnly = true)
    public PageResponse<TaskDtos.Response> list(Authentication authentication, TaskStatus status, TaskPriority priority,
                                                 UUID assigneeId, Pageable pageable) {
        ProjectAccessGuard.TaskScope scope = accessGuard.resolveTaskScope(authentication);
        if (!scope.allowed()) {
            throw new AccessDeniedException("Listing tasks requires team task authority or project management.");
        }
        if (scope.unrestricted()) {
            Page<Task> page = assigneeId == null
                    ? repository.searchAll(status, priority, pageable)
                    : repository.searchWithinScope(Set.of(assigneeId), status, priority, pageable);
            return PageResponse.of(page.map(this::toResponse));
        }
        return listVisible(scope, null, status, priority, assigneeId, pageable);
    }

    /** A null {@code projectId} lists across projects; a null {@code assigneeId} applies no assignee filter. */
    private PageResponse<TaskDtos.Response> listVisible(ProjectAccessGuard.TaskScope scope, UUID projectId, TaskStatus status,
                                                          TaskPriority priority, UUID assigneeId, Pageable pageable) {
        Set<UUID> reports = scope.reportRefs().isEmpty() ? NO_REPORTS : scope.reportRefs();
        return PageResponse.of(repository.searchVisible(scope.self(), reports, scope.leadsTeam(), projectId, assigneeId,
                status, priority, pageable).map(this::toResponse));
    }

    @Transactional
    public TaskDtos.Response update(Authentication authentication, UUID id, TaskDtos.UpdateRequest request, String actor, UUID correlationId) {
        Task task = repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Task " + id + " was not found."));
        ProjectAccessGuard.TaskScope scope = accessGuard.resolveTaskScope(authentication);
        if (!accessGuard.canAccessTask(scope, task.getProjectId(), task.getAssigneeRef())) {
            throw new ResourceNotFoundException("Task " + id + " was not found.");
        }
        boolean fullAccess = accessGuard.canFullyManageTask(scope, task.getProjectId(), task.getAssigneeRef());
        if (!fullAccess && (request.assigneeRef() != null || request.title() != null
                || request.description() != null || request.dueDate() != null)) {
            throw new AccessDeniedException("Self-scoped task updates may only change status or priority.");
        }

        Instant now = Instant.now();
        boolean reassigned = false;
        if (fullAccess && request.assigneeRef() != null && !request.assigneeRef().equals(task.getAssigneeRef())) {
            requireActive(requireProject(task.getProjectId()), "Tasks cannot be reassigned in an inactive project.");
            requireValidAssignee(scope, task.getProjectId(), request.assigneeRef());
            task.reassign(request.assigneeRef(), actor, now);
            reassigned = true;
        }
        if (fullAccess && (request.title() != null || request.description() != null || request.dueDate() != null)) {
            task.updateDetails(request.title() != null ? request.title() : task.getTitle(),
                    request.description() != null ? request.description() : task.getDescription(),
                    request.dueDate() != null ? request.dueDate() : task.getDueDate(), actor, now);
        }
        boolean statusChanged = false;
        if (request.status() != null && request.status() != task.getStatus()) {
            task.changeStatus(request.status(), actor, now);
            statusChanged = true;
        }
        if (request.priority() != null && request.priority() != task.getPriority()) {
            task.changePriority(request.priority(), actor, now);
        }

        if (reassigned) {
            outboxEventWriter.write("task.assigned.v1", task.getId(), Map.of(
                    "taskId", task.getId().toString(), "projectId", task.getProjectId().toString(),
                    "assigneeId", task.getAssigneeRef().toString()), correlationId);
        }
        if (statusChanged) {
            outboxEventWriter.write("task.status-changed.v1", task.getId(), Map.of(
                    "taskId", task.getId().toString(), "projectId", task.getProjectId().toString(),
                    "status", task.getStatus().name()), correlationId);
        }

        return toResponse(task);
    }

    private Project requireProject(UUID projectId) {
        return projectRepository.findById(projectId)
                .orElseThrow(() -> new ResourceNotFoundException("Project " + projectId + " was not found."));
    }

    private static void requireActive(Project project, String message) {
        if (project.getStatus() != ProjectStatus.ACTIVE) {
            throw new InvalidRequestException(message);
        }
    }

    private void requireValidAssignee(ProjectAccessGuard.TaskScope scope, UUID projectId, UUID assigneeRef) {
        if (!accessGuard.mayAssignTo(scope, assigneeRef)) {
            throw new InvalidRequestException(
                    "Without project management authority a task may be assigned only to yourself or someone who reports to you.");
        }
        if (!accessGuard.isActiveMember(projectId, assigneeRef)) {
            throw new InvalidRequestException("Assignee " + assigneeRef + " is not an active member of this project.");
        }
    }

    private TaskDtos.Response toResponse(Task task) {
        return new TaskDtos.Response(task.getId(), task.getProjectId(), task.getAssigneeRef(), task.getTitle(),
                task.getDescription(), task.getStatus(), task.getPriority(), task.getDueDate(), task.getCreatedAt(), task.getUpdatedAt());
    }
}
