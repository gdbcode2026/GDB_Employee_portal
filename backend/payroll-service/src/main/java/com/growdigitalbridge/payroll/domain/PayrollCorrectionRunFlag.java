package com.growdigitalbridge.payroll.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** Marks a FINALIZED payroll run that covers a corrected day, for Finance to review. The run itself is never changed. */
@Entity
@Table(name = "payroll_correction_run_flags")
public class PayrollCorrectionRunFlag {

    @Id
    private UUID id;

    @Column(name = "correction_id", nullable = false, updatable = false)
    private UUID correctionId;

    @Column(name = "run_id", nullable = false, updatable = false)
    private UUID runId;

    @Column(name = "flagged_at", nullable = false, updatable = false)
    private Instant flaggedAt;

    protected PayrollCorrectionRunFlag() { }

    public PayrollCorrectionRunFlag(UUID id, UUID correctionId, UUID runId, Instant flaggedAt) {
        this.id = id;
        this.correctionId = correctionId;
        this.runId = runId;
        this.flaggedAt = flaggedAt;
    }

    public UUID getId() { return id; }
    public UUID getCorrectionId() { return correctionId; }
    public UUID getRunId() { return runId; }
    public Instant getFlaggedAt() { return flaggedAt; }
}
