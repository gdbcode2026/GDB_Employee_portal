package com.growdigitalbridge.leave.repository;

import com.growdigitalbridge.leave.domain.LeaveRequest;
import com.growdigitalbridge.leave.domain.LeaveRequestStatus;
import java.time.LocalDate;
import java.util.Collection;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface LeaveRequestRepository extends JpaRepository<LeaveRequest, UUID> {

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
