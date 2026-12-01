package com.growdigitalbridge.project.repository;

import com.growdigitalbridge.project.domain.Task;
import com.growdigitalbridge.project.domain.TaskPriority;
import com.growdigitalbridge.project.domain.TaskStatus;
import java.util.Collection;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TaskRepository extends JpaRepository<Task, UUID> {

    @Query("""
            select t from Task t
            where t.projectId = :projectId
              and (:status is null or t.status = :status)
              and (:priority is null or t.priority = :priority)
              and (:assigneeRef is null or t.assigneeRef = :assigneeRef)
            """)
    Page<Task> searchInProject(@Param("projectId") UUID projectId, @Param("status") TaskStatus status,
                                @Param("priority") TaskPriority priority, @Param("assigneeRef") UUID assigneeRef, Pageable pageable);

    /**
     * The tasks a caller without {@code project.manage} may see, in one project or (with a null
     * {@code projectId}) across all of them. It states the same rule as
     * {@code ProjectAccessGuard#canAccessTask}, which applies it to a single task:
     * <ul>
     * <li>a report's task, unless the caller has been removed from that task's project;</li>
     * <li>the caller's own task, and, for a team lead, an unassigned task, only while the caller
     * is an active member of that task's project.</li>
     * </ul>
     * {@code reportRefs} must not be empty.
     */
    @Query("""
            select t from Task t
            where (:projectId is null or t.projectId = :projectId)
              and (:assigneeRef is null or t.assigneeRef = :assigneeRef)
              and (:status is null or t.status = :status)
              and (:priority is null or t.priority = :priority)
              and ((t.assigneeRef in :reportRefs
                      and not exists (select m.id from ProjectMembership m
                                      where m.projectId = t.projectId and m.employeeRef = :self
                                        and m.status = com.growdigitalbridge.project.domain.MembershipStatus.REMOVED))
                   or ((t.assigneeRef = :self or (:includeUnassigned = true and t.assigneeRef is null))
                      and exists (select m.id from ProjectMembership m
                                  where m.projectId = t.projectId and m.employeeRef = :self
                                    and m.status = com.growdigitalbridge.project.domain.MembershipStatus.ACTIVE)))
            """)
    Page<Task> searchVisible(@Param("self") UUID self, @Param("reportRefs") Collection<UUID> reportRefs,
                              @Param("includeUnassigned") boolean includeUnassigned, @Param("projectId") UUID projectId,
                              @Param("assigneeRef") UUID assigneeRef, @Param("status") TaskStatus status,
                              @Param("priority") TaskPriority priority, Pageable pageable);

    /** An employee's own tasks, limited to projects they are still an active member of. */
    @Query("""
            select t from Task t
            where t.assigneeRef = :assigneeRef
              and exists (select m.id from ProjectMembership m
                          where m.projectId = t.projectId and m.employeeRef = :assigneeRef
                            and m.status = com.growdigitalbridge.project.domain.MembershipStatus.ACTIVE)
              and (:status is null or t.status = :status)
              and (:priority is null or t.priority = :priority)
            """)
    Page<Task> searchForAssignee(@Param("assigneeRef") UUID assigneeRef, @Param("status") TaskStatus status,
                                  @Param("priority") TaskPriority priority, Pageable pageable);

    @Query("""
            select t from Task t
            where t.assigneeRef in :assigneeRefs
              and (:status is null or t.status = :status)
              and (:priority is null or t.priority = :priority)
            """)
    Page<Task> searchWithinScope(@Param("assigneeRefs") Collection<UUID> assigneeRefs, @Param("status") TaskStatus status,
                                  @Param("priority") TaskPriority priority, Pageable pageable);

    @Query("""
            select t from Task t
            where (:status is null or t.status = :status)
              and (:priority is null or t.priority = :priority)
            """)
    Page<Task> searchAll(@Param("status") TaskStatus status, @Param("priority") TaskPriority priority, Pageable pageable);
}
