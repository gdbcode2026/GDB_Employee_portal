package com.growdigitalbridge.attendance.repository;

import com.growdigitalbridge.attendance.domain.WfhRequest;
import com.growdigitalbridge.attendance.domain.WfhRequestStatus;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WfhRequestRepository extends JpaRepository<WfhRequest, UUID> {

    @Query("select w from WfhRequest w where w.employeeRef = :employeeRef")
    Page<WfhRequest> searchForEmployee(@Param("employeeRef") UUID employeeRef, Pageable pageable);

    Page<WfhRequest> findByStatus(com.growdigitalbridge.attendance.domain.WfhRequestStatus status, Pageable pageable);

    Page<WfhRequest> findByEmployeeRefInAndStatus(Collection<UUID> employeeRefs,
                                                   com.growdigitalbridge.attendance.domain.WfhRequestStatus status, Pageable pageable);

    /** Requests of one employee, in any of the given states, that share at least one day with from..to (inclusive). */
    @Query("select w from WfhRequest w where w.employeeRef = :employeeRef and w.status in :statuses"
            + " and w.startDate <= :to and w.endDate >= :from order by w.startDate")
    List<WfhRequest> findOverlapping(@Param("employeeRef") UUID employeeRef, @Param("statuses") Collection<WfhRequestStatus> statuses,
                                      @Param("from") LocalDate from, @Param("to") LocalDate to);

    /**
     * Serializes work on one employee's requests until the transaction ends, so two requests submitted at the same
     * moment cannot both pass the overlap check. Must be called inside a transaction.
     */
    @Query(value = "select cast(pg_advisory_xact_lock(hashtextextended(:key, 0)) as text)", nativeQuery = true)
    String lockEmployee(@Param("key") String key);

    @Query("select w from WfhRequest w where w.employeeRef in :allowedIds")
    Page<WfhRequest> searchWithinScope(@Param("allowedIds") Collection<UUID> allowedIds, Pageable pageable);
}
