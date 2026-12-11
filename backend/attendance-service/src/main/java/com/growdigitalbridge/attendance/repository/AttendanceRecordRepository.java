package com.growdigitalbridge.attendance.repository;

import com.growdigitalbridge.attendance.domain.AttendanceRecord;
import com.growdigitalbridge.attendance.domain.AttendanceStatus;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AttendanceRecordRepository extends JpaRepository<AttendanceRecord, UUID> {

    Optional<AttendanceRecord> findByEmployeeRefAndWorkDate(UUID employeeRef, LocalDate workDate);

    /** Locks the day while a correction is applied, so two approvals cannot both change it. */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from AttendanceRecord a where a.id = :id")
    Optional<AttendanceRecord> findForUpdate(@Param("id") UUID id);

    /*
     * The optional {@code from}/{@code to} bounds (both inclusive) are written as
     * {@code coalesce(:param, <sentinel date>)}, the same pattern as Expense Service's
     * {@code ExpenseClaimRepository}. The former {@code (:from is null or ...)} form left
     * PostgreSQL unable to determine a type for the standalone parameter, so any request that
     * supplied a date failed with "could not determine data type of parameter". An omitted bound
     * still filters nothing: {@code work_date} is NOT NULL and always lies within the sentinels.
     */
    @Query("""
            select a from AttendanceRecord a
            where a.employeeRef = :employeeRef
              and a.workDate >= coalesce(:from, cast('0001-01-01' as date))
              and a.workDate <= coalesce(:to, cast('9999-12-31' as date))
              and (:status is null or a.status = :status)
            """)
    Page<AttendanceRecord> searchForEmployee(@Param("employeeRef") UUID employeeRef, @Param("from") LocalDate from,
                                              @Param("to") LocalDate to, @Param("status") AttendanceStatus status, Pageable pageable);

    @Query("""
            select a from AttendanceRecord a
            where a.employeeRef in :allowedIds
              and a.workDate >= coalesce(:from, cast('0001-01-01' as date))
              and a.workDate <= coalesce(:to, cast('9999-12-31' as date))
              and (:status is null or a.status = :status)
            """)
    Page<AttendanceRecord> searchWithinScope(@Param("allowedIds") Collection<UUID> allowedIds, @Param("from") LocalDate from,
                                              @Param("to") LocalDate to, @Param("status") AttendanceStatus status, Pageable pageable);

    @Query("""
            select a from AttendanceRecord a
            where a.workDate >= coalesce(:from, cast('0001-01-01' as date))
              and a.workDate <= coalesce(:to, cast('9999-12-31' as date))
              and (:status is null or a.status = :status)
            """)
    Page<AttendanceRecord> searchAll(@Param("from") LocalDate from, @Param("to") LocalDate to,
                                      @Param("status") AttendanceStatus status, Pageable pageable);
}
