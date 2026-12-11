package com.growdigitalbridge.payroll.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Payroll's own record of one {@code attendance.correction-approved.v1} event: what the finalized day said before,
 * what it says now, and who approved the change. Written once and never updated. It is information for Finance only -
 * no salary is calculated or recalculated from it.
 */
@Entity
@Table(name = "payroll_attendance_corrections")
public class PayrollAttendanceCorrection {

    @Id
    private UUID id;

    @Column(name = "correction_ref", nullable = false, updatable = false)
    private UUID correctionRef;

    @Column(name = "source_event_id", nullable = false, updatable = false)
    private UUID sourceEventId;

    @Column(name = "attendance_ref", nullable = false, updatable = false)
    private UUID attendanceRef;

    @Column(name = "employee_ref", nullable = false, updatable = false)
    private UUID employeeRef;

    @Column(name = "work_date", nullable = false, updatable = false)
    private LocalDate workDate;

    @Column(name = "original_check_in_at", updatable = false)
    private Instant originalCheckInAt;

    @Column(name = "original_check_out_at", updatable = false)
    private Instant originalCheckOutAt;

    @Column(name = "corrected_check_in_at", updatable = false)
    private Instant correctedCheckInAt;

    @Column(name = "corrected_check_out_at", updatable = false)
    private Instant correctedCheckOutAt;

    @Column(name = "approved_by", length = 128, updatable = false)
    private String approvedBy;

    @Column(name = "approved_at", updatable = false)
    private Instant approvedAt;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    protected PayrollAttendanceCorrection() { }

    public PayrollAttendanceCorrection(UUID id, UUID correctionRef, UUID sourceEventId, UUID attendanceRef, UUID employeeRef,
                                        LocalDate workDate, Instant originalCheckInAt, Instant originalCheckOutAt,
                                        Instant correctedCheckInAt, Instant correctedCheckOutAt, String approvedBy,
                                        Instant approvedAt, Instant receivedAt) {
        this.id = id;
        this.correctionRef = correctionRef;
        this.sourceEventId = sourceEventId;
        this.attendanceRef = attendanceRef;
        this.employeeRef = employeeRef;
        this.workDate = workDate;
        this.originalCheckInAt = originalCheckInAt;
        this.originalCheckOutAt = originalCheckOutAt;
        this.correctedCheckInAt = correctedCheckInAt;
        this.correctedCheckOutAt = correctedCheckOutAt;
        this.approvedBy = approvedBy;
        this.approvedAt = approvedAt;
        this.receivedAt = receivedAt;
    }

    public UUID getId() { return id; }
    public UUID getCorrectionRef() { return correctionRef; }
    public UUID getSourceEventId() { return sourceEventId; }
    public UUID getAttendanceRef() { return attendanceRef; }
    public UUID getEmployeeRef() { return employeeRef; }
    public LocalDate getWorkDate() { return workDate; }
    public Instant getOriginalCheckInAt() { return originalCheckInAt; }
    public Instant getOriginalCheckOutAt() { return originalCheckOutAt; }
    public Instant getCorrectedCheckInAt() { return correctedCheckInAt; }
    public Instant getCorrectedCheckOutAt() { return correctedCheckOutAt; }
    public String getApprovedBy() { return approvedBy; }
    public Instant getApprovedAt() { return approvedAt; }
    public Instant getReceivedAt() { return receivedAt; }
}
