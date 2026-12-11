package com.growdigitalbridge.payroll.repository;

import com.growdigitalbridge.payroll.domain.PayrollAttendanceCorrection;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PayrollAttendanceCorrectionRepository extends JpaRepository<PayrollAttendanceCorrection, UUID> {

    boolean existsByCorrectionRef(UUID correctionRef);

    /** Only the corrections that touch at least one finalized run. */
    @Query("select c from PayrollAttendanceCorrection c where exists "
            + "(select f.id from PayrollCorrectionRunFlag f where f.correctionId = c.id)")
    Page<PayrollAttendanceCorrection> findAffectingFinalizedRuns(Pageable pageable);

    /** Corrections for employees in the snapshot whose work date falls within the period, not yet flagged for this run. */
    @Query("select c from PayrollAttendanceCorrection c"
            + " where c.employeeRef in :employeeRefs"
            + " and c.workDate >= :periodStart and c.workDate <= :periodEnd"
            + " and not exists (select f from PayrollCorrectionRunFlag f where f.correctionId = c.id and f.runId = :runId)")
    List<PayrollAttendanceCorrection> findUnflaggedForRun(
            @Param("employeeRefs") Collection<UUID> employeeRefs,
            @Param("periodStart") LocalDate periodStart,
            @Param("periodEnd") LocalDate periodEnd,
            @Param("runId") UUID runId);
}
