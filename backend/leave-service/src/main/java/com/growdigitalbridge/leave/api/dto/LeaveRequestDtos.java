package com.growdigitalbridge.leave.api.dto;

import com.growdigitalbridge.leave.domain.DayPart;
import com.growdigitalbridge.leave.domain.EscalationStatus;
import com.growdigitalbridge.leave.domain.LeaveRequestStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public final class LeaveRequestDtos {

    private LeaveRequestDtos() { }

    public record CreateRequest(
            @NotNull UUID leaveTypeId,
            @NotNull LocalDate startDate,
            @NotNull LocalDate endDate,
            @Size(max = 500) String reason,
            /** Whole day when omitted (the original behaviour); MORNING or AFTERNOON for a half day on a single date. */
            DayPart dayPart) {

        public CreateRequest(UUID leaveTypeId, LocalDate startDate, LocalDate endDate, String reason) {
            this(leaveTypeId, startDate, endDate, reason, null);
        }
    }

    public record DecisionRequest(@NotNull Decision decision) { }

    public record Response(UUID id, UUID employeeRef, UUID leaveTypeId, LocalDate startDate, LocalDate endDate,
                            BigDecimal units, String reason, LeaveRequestStatus status, String decidedBy, Instant decidedAt,
                            EscalationStatus escalationStatus, DayPart dayPart) { }

    public record OverlapResponse(boolean overlaps, LocalDate startDate, LocalDate endDate) { }
}
