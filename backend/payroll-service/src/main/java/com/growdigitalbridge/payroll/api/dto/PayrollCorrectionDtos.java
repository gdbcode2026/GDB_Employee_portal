package com.growdigitalbridge.payroll.api.dto;

import com.growdigitalbridge.payroll.domain.PayrollRunType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class PayrollCorrectionDtos {

    private PayrollCorrectionDtos() { }

    /** A finalized run that covers the corrected day. Finance raises an adjustment run if pay needs to change. */
    public record AffectedRun(UUID runId, PayrollRunType runType, int year, int month, Instant flaggedAt) { }

    public record Response(UUID id, UUID correctionId, UUID attendanceId, UUID employeeRef, LocalDate workDate,
                            Instant originalCheckInAt, Instant originalCheckOutAt,
                            Instant correctedCheckInAt, Instant correctedCheckOutAt,
                            String approvedBy, Instant approvedAt, Instant receivedAt, List<AffectedRun> affectedRuns) { }
}
