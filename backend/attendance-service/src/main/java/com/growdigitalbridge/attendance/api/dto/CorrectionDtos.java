package com.growdigitalbridge.attendance.api.dto;

import com.growdigitalbridge.attendance.domain.CorrectionStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public final class CorrectionDtos {

    private CorrectionDtos() { }

    /** A change to the employee's own FINALIZED day. A time left out stays as it is. */
    public record CreateRequest(
            @NotNull LocalDate workDate,
            Instant proposedCheckInAt,
            Instant proposedCheckOutAt,
            @NotBlank @Size(max = 500) String reason) { }

    /** A Super Admin's exceptional override of a finalized day. The reason is mandatory. */
    public record OverrideRequest(
            Instant correctedCheckInAt,
            Instant correctedCheckOutAt,
            @NotBlank @Size(max = 500) String reason) { }

    public record DecisionRequest(@NotNull Decision decision) { }

    public record Response(UUID id, UUID attendanceId, UUID employeeRef, LocalDate workDate,
                            Instant originalCheckInAt, Instant originalCheckOutAt,
                            Instant proposedCheckInAt, Instant proposedCheckOutAt, String reason,
                            CorrectionStatus status, String requestedBy, String decidedBy, Instant decidedAt, Instant createdAt,
                            boolean exceptionalOverride) { }
}
