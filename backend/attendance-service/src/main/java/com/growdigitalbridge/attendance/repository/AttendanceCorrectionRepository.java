package com.growdigitalbridge.attendance.repository;

import com.growdigitalbridge.attendance.domain.AttendanceCorrection;
import com.growdigitalbridge.attendance.domain.CorrectionStatus;
import java.util.Collection;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AttendanceCorrectionRepository extends JpaRepository<AttendanceCorrection, UUID> {

    Page<AttendanceCorrection> findByStatus(CorrectionStatus status, Pageable pageable);

    Page<AttendanceCorrection> findByEmployeeRefIn(Collection<UUID> employeeRefs, Pageable pageable);

    Page<AttendanceCorrection> findByEmployeeRefInAndStatus(Collection<UUID> employeeRefs, CorrectionStatus status, Pageable pageable);

    boolean existsByAttendanceIdAndStatus(UUID attendanceId, CorrectionStatus status);
}
