package com.growdigitalbridge.attendance.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A request to change a FINALIZED attendance day. The original values are copied in when the request is made and can
 * never change afterwards (the database refuses it); the day itself is only updated when the correction is approved.
 */
@Entity
@Table(name = "attendance_corrections")
public class AttendanceCorrection {

    @Id
    private UUID id;

    @Column(name = "attendance_id", nullable = false, updatable = false)
    private UUID attendanceId;

    @Column(name = "employee_ref", nullable = false, updatable = false)
    private UUID employeeRef;

    @Column(name = "work_date", nullable = false, updatable = false)
    private LocalDate workDate;

    @Column(name = "original_check_in_at", updatable = false)
    private Instant originalCheckInAt;

    @Column(name = "original_check_out_at", updatable = false)
    private Instant originalCheckOutAt;

    @Column(name = "proposed_check_in_at", updatable = false)
    private Instant proposedCheckInAt;

    @Column(name = "proposed_check_out_at", updatable = false)
    private Instant proposedCheckOutAt;

    @Column(nullable = false, length = 500, updatable = false)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private CorrectionStatus status;

    @Column(name = "exceptional_override", nullable = false, updatable = false)
    private boolean exceptionalOverride;

    @Column(name = "requested_by", length = 128, updatable = false)
    private String requestedBy;

    @Column(name = "decided_by", length = 128)
    private String decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    @Column(length = 128)
    private String updatedBy;

    @Version
    private long version;

    protected AttendanceCorrection() { }

    public AttendanceCorrection(UUID id, AttendanceRecord record, Instant proposedCheckInAt, Instant proposedCheckOutAt,
                                String reason, String actor, Instant now) {
        this.id = id;
        this.attendanceId = record.getId();
        this.employeeRef = record.getEmployeeRef();
        this.workDate = record.getWorkDate();
        this.originalCheckInAt = record.getCheckInAt();
        this.originalCheckOutAt = record.getCheckOutAt();
        this.proposedCheckInAt = proposedCheckInAt;
        this.proposedCheckOutAt = proposedCheckOutAt;
        this.reason = reason;
        this.status = CorrectionStatus.SUBMITTED;
        this.requestedBy = actor;
        this.createdAt = now;
        this.updatedAt = now;
        this.updatedBy = actor;
    }

    /** A Super Admin's one-step override: recorded as already approved by the same person, and flagged as such. */
    public static AttendanceCorrection exceptionalOverride(UUID id, AttendanceRecord record, Instant proposedCheckInAt,
                                                           Instant proposedCheckOutAt, String reason, String actor, Instant now) {
        AttendanceCorrection correction = new AttendanceCorrection(id, record, proposedCheckInAt, proposedCheckOutAt, reason, actor, now);
        correction.exceptionalOverride = true;
        correction.decide(CorrectionStatus.APPROVED, actor, now);
        return correction;
    }

    public void decide(CorrectionStatus decision, String actor, Instant now) {
        this.status = decision;
        this.decidedBy = actor;
        this.decidedAt = now;
        this.updatedBy = actor;
        this.updatedAt = now;
    }

    public UUID getId() { return id; }
    public UUID getAttendanceId() { return attendanceId; }
    public UUID getEmployeeRef() { return employeeRef; }
    public LocalDate getWorkDate() { return workDate; }
    public Instant getOriginalCheckInAt() { return originalCheckInAt; }
    public Instant getOriginalCheckOutAt() { return originalCheckOutAt; }
    public Instant getProposedCheckInAt() { return proposedCheckInAt; }
    public Instant getProposedCheckOutAt() { return proposedCheckOutAt; }
    public String getReason() { return reason; }
    public CorrectionStatus getStatus() { return status; }
    public String getRequestedBy() { return requestedBy; }
    public String getDecidedBy() { return decidedBy; }
    public Instant getDecidedAt() { return decidedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public boolean isExceptionalOverride() { return exceptionalOverride; }
}
