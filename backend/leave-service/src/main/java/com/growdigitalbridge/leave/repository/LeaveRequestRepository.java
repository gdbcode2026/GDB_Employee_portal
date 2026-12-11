package com.growdigitalbridge.leave.repository;

import com.growdigitalbridge.leave.domain.EscalationStatus;
import com.growdigitalbridge.leave.domain.LeaveRequest;
import com.growdigitalbridge.leave.domain.LeaveRequestStatus;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LeaveRequestRepository extends JpaRepository<LeaveRequest, UUID> {

    /** Pending requests that cannot follow the normal manager route (the manual "Needs escalation" list). */
    Page<LeaveRequest> findByStatusAndEscalationStatus(LeaveRequestStatus status, EscalationStatus escalationStatus, Pageable pageable);

    Page<LeaveRequest> findByStatusAndEscalationStatusNot(LeaveRequestStatus status, EscalationStatus escalationStatus, Pageable pageable);

    /** Active (submitted or approved) requests of one employee sharing at least one calendar day with from..to. */
    @Query("select r from LeaveRequest r where r.employeeRef = :employeeRef and r.status in :statuses"
            + " and r.startDate <= :to and r.endDate >= :from order by r.startDate")
    List<LeaveRequest> findOverlapping(@Param("employeeRef") UUID employeeRef, @Param("statuses") Collection<LeaveRequestStatus> statuses,
                                        @Param("from") LocalDate from, @Param("to") LocalDate to);

    /**
     * Makes work on one employee's requests take turns until the transaction ends, so two requests submitted at the
     * same moment cannot both pass the overlap check. Must be called inside a transaction.
     */
    @Query(value = "select cast(pg_advisory_xact_lock(hashtextextended(:key, 0)) as text)", nativeQuery = true)
    String lockEmployee(@Param("key") String key);

    /*
     * A request matches the optional {@code from}/{@code to} window when it overlaps it (both
     * bounds inclusive). The bounds are written as {@code coalesce(:param, <sentinel date>)}, the
     * same pattern as Expense Service's {@code ExpenseClaimRepository}. The former
     * {@code (:from is null or ...)} form left PostgreSQL unable to determine a type for the
     * standalone parameter, so any request that supplied a date failed with "could not determine
     * data type of parameter". An omitted bound still filters nothing: {@code start_date} and
     * {@code end_date} are NOT NULL and lie within the sentinels.
     */
    @Query("""
            select r from LeaveRequest r
            where r.employeeRef = :employeeRef
              and (:status is null or r.status = :status)
              and (:leaveTypeId is null or r.leaveTypeId = :leaveTypeId)
              and r.endDate >= coalesce(:from, cast('0001-01-01' as date))
              and r.startDate <= coalesce(:to, cast('9999-12-31' as date))
            """)
    Page<LeaveRequest> searchForEmployee(@Param("employeeRef") UUID employeeRef, @Param("status") LeaveRequestStatus status,
                                          @Param("leaveTypeId") UUID leaveTypeId, @Param("from") LocalDate from,
                                          @Param("to") LocalDate to, Pageable pageable);

    @Query("""
            select r from LeaveRequest r
            where r.employeeRef in :allowedIds
              and (:status is null or r.status = :status)
              and (:leaveTypeId is null or r.leaveTypeId = :leaveTypeId)
              and r.endDate >= coalesce(:from, cast('0001-01-01' as date))
              and r.startDate <= coalesce(:to, cast('9999-12-31' as date))
            """)
    Page<LeaveRequest> searchWithinScope(@Param("allowedIds") Collection<UUID> allowedIds, @Param("status") LeaveRequestStatus status,
                                          @Param("leaveTypeId") UUID leaveTypeId, @Param("from") LocalDate from,
                                          @Param("to") LocalDate to, Pageable pageable);

    @Query("""
            select r from LeaveRequest r
            where (:status is null or r.status = :status)
              and (:leaveTypeId is null or r.leaveTypeId = :leaveTypeId)
              and r.endDate >= coalesce(:from, cast('0001-01-01' as date))
              and r.startDate <= coalesce(:to, cast('9999-12-31' as date))
            """)
    Page<LeaveRequest> searchAll(@Param("status") LeaveRequestStatus status, @Param("leaveTypeId") UUID leaveTypeId,
                                  @Param("from") LocalDate from, @Param("to") LocalDate to, Pageable pageable);
}
