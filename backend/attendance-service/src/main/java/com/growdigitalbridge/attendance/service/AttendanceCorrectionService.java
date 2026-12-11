package com.growdigitalbridge.attendance.service;

import com.growdigitalbridge.attendance.api.dto.CorrectionDtos;
import com.growdigitalbridge.attendance.client.OrganizationClient;
import com.growdigitalbridge.attendance.api.dto.Decision;
import com.growdigitalbridge.attendance.api.dto.PageResponse;
import com.growdigitalbridge.attendance.domain.AttendanceCorrection;
import com.growdigitalbridge.attendance.domain.AttendanceRecord;
import com.growdigitalbridge.attendance.domain.AttendanceStatus;
import com.growdigitalbridge.attendance.domain.CorrectionStatus;
import com.growdigitalbridge.attendance.repository.AttendanceCorrectionRepository;
import com.growdigitalbridge.attendance.repository.AttendanceRecordRepository;
import com.growdigitalbridge.attendance.service.exception.ConflictException;
import com.growdigitalbridge.attendance.service.exception.InvalidLifecycleTransitionException;
import com.growdigitalbridge.attendance.service.exception.InvalidRequestException;
import com.growdigitalbridge.attendance.service.exception.ResourceNotFoundException;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Corrections to FINALIZED attendance. A finalized day is never changed by a regularization or any other direct
 * edit; the only way to change it is a correction that someone else approves. The original values are kept in the
 * correction for good, and approval publishes {@code attendance.correction-approved.v1} so Payroll learns about it.
 * The direct reporting manager (not a skip-level manager) decides for their team and HR (organization-wide approval)
 * for everyone, using the same {@code attendance.regularize.approve.*} permissions as regularization; nobody decides
 * their own correction. A Super Admin holding {@code attendance.override.all} can apply an exceptional override in one
 * step; it needs a reason, goes into the same ledger and publishes an audit event. Nobody can override their own day.
 */
@Service
public class AttendanceCorrectionService {

    private final AttendanceCorrectionRepository repository;
    private final AttendanceRecordRepository recordRepository;
    private final AttendanceAccessGuard accessGuard;
    private final OrganizationScopeChecker scopeChecker;
    private final OrganizationClient organizationClient;
    private final OutboxEventWriter outboxEventWriter;

    public AttendanceCorrectionService(AttendanceCorrectionRepository repository, AttendanceRecordRepository recordRepository,
                                        AttendanceAccessGuard accessGuard, OrganizationScopeChecker scopeChecker,
                                        OrganizationClient organizationClient, OutboxEventWriter outboxEventWriter) {
        this.repository = repository;
        this.recordRepository = recordRepository;
        this.accessGuard = accessGuard;
        this.scopeChecker = scopeChecker;
        this.organizationClient = organizationClient;
        this.outboxEventWriter = outboxEventWriter;
    }

    @Transactional
    public CorrectionDtos.Response create(Authentication authentication, CorrectionDtos.CreateRequest request, String actor) {
        UUID employeeRef = accessGuard.resolveSelf(authentication)
                .orElseThrow(() -> new ResourceNotFoundException("No employee profile is linked to this identity."));
        if (request.proposedCheckInAt() == null && request.proposedCheckOutAt() == null) {
            throw new InvalidRequestException("At least one corrected check-in or check-out time must be provided.");
        }
        AttendanceRecord record = recordRepository.findByEmployeeRefAndWorkDate(employeeRef, request.workDate())
                .orElseThrow(() -> new ResourceNotFoundException("There is no attendance record for " + request.workDate() + "."));
        if (record.getStatus() != AttendanceStatus.FINALIZED) {
            throw new InvalidRequestException("Only a finalized day needs a correction. Use a regularization request for " + request.workDate() + ".");
        }
        if (repository.existsByAttendanceIdAndStatus(record.getId(), CorrectionStatus.SUBMITTED)) {
            throw new ConflictException("A correction for " + request.workDate() + " is already waiting for a decision.");
        }
        AttendanceCorrection correction = new AttendanceCorrection(UUID.randomUUID(), record, request.proposedCheckInAt(),
                request.proposedCheckOutAt(), request.reason(), actor, Instant.now());
        repository.save(correction);
        return toResponse(correction);
    }

    @Transactional(readOnly = true)
    public PageResponse<CorrectionDtos.Response> list(Authentication authentication, UUID employeeId, CorrectionStatus status, Pageable pageable) {
        AttendanceAccessGuard.ListScope scope = accessGuard.resolveListScope(authentication);
        if (!scope.allowed()) {
            throw new AccessDeniedException("Listing attendance corrections requires self, team, or all read scope.");
        }
        Page<AttendanceCorrection> page;
        if (scope.unrestricted()) {
            page = employeeId == null ? all(status, pageable) : within(Set.of(employeeId), status, pageable);
        } else if (scope.allowedIds().isEmpty() || (employeeId != null && !scope.allowedIds().contains(employeeId))) {
            page = Page.empty(pageable);
        } else {
            page = within(employeeId != null ? Set.of(employeeId) : scope.allowedIds(), status, pageable);
        }
        return PageResponse.of(page.map(this::toResponse));
    }

    private Page<AttendanceCorrection> all(CorrectionStatus status, Pageable pageable) {
        return status == null ? repository.findAll(pageable) : repository.findByStatus(status, pageable);
    }

    private Page<AttendanceCorrection> within(Collection<UUID> employeeRefs, CorrectionStatus status, Pageable pageable) {
        return status == null ? repository.findByEmployeeRefIn(employeeRefs, pageable)
                : repository.findByEmployeeRefInAndStatus(employeeRefs, status, pageable);
    }

    @Transactional
    public CorrectionDtos.Response decide(UUID id, Authentication authentication, CorrectionDtos.DecisionRequest request,
                                           String actor, UUID correlationId) {
        AttendanceCorrection correction = repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Attendance correction " + id + " was not found."));
        UUID self = accessGuard.requireSelf(authentication);
        if (self.equals(correction.getEmployeeRef())) {
            throw new AccessDeniedException("You cannot decide your own attendance correction.");
        }
        if (!scopeChecker.canDecide(authentication, correction.getEmployeeRef(),
                "attendance.regularize.approve.team", "attendance.regularize.approve.all")) {
            throw new ResourceNotFoundException("Attendance correction " + id + " was not found.");
        }
        // Team approval is for the direct reporting manager only; fails closed if that cannot be confirmed.
        if (!hasAuthority(authentication, "attendance.regularize.approve.all")
                && !organizationClient.isDirectManager(self, correction.getEmployeeRef())) {
            throw new AccessDeniedException("Only the direct reporting manager or HR can decide this correction.");
        }
        if (correction.getStatus() != CorrectionStatus.SUBMITTED) {
            throw new InvalidLifecycleTransitionException("Attendance correction " + id + " has already been decided.");
        }

        Instant now = Instant.now();
        if (request.decision() == Decision.APPROVED) {
            AttendanceRecord record = recordRepository.findForUpdate(correction.getAttendanceId())
                    .orElseThrow(() -> new IllegalStateException("Attendance record missing for a correction that refers to it."));
            if (record.getStatus() != AttendanceStatus.FINALIZED
                    || !Objects.equals(record.getCheckInAt(), correction.getOriginalCheckInAt())
                    || !Objects.equals(record.getCheckOutAt(), correction.getOriginalCheckOutAt())) {
                throw new ConflictException("The attendance record changed after this correction was requested. Reject it and ask for a new one.");
            }
            record.applyApprovedCorrection(correction.getProposedCheckInAt(), correction.getProposedCheckOutAt(), actor, now);
            correction.decide(CorrectionStatus.APPROVED, actor, now);
            outboxEventWriter.write("attendance.correction-approved.v1", correction.getId(), eventPayload(correction, record, actor, now), correlationId);
        } else {
            correction.decide(CorrectionStatus.REJECTED, actor, now);
        }
        return toResponse(correction);
    }

    /**
     * Super Admin's exceptional override of someone else's FINALIZED day. The day is never edited silently: the old
     * values, the new values, the reason and the actor are kept in the ledger, Payroll is told through the normal
     * correction event, and {@code attendance.override-applied.v1} is published for the audit log.
     */
    @Transactional
    public CorrectionDtos.Response override(UUID attendanceId, Authentication authentication, CorrectionDtos.OverrideRequest request,
                                             String actor, UUID correlationId) {
        UUID self = accessGuard.requireSelf(authentication);
        AttendanceRecord record = recordRepository.findForUpdate(attendanceId)
                .orElseThrow(() -> new ResourceNotFoundException("Attendance record " + attendanceId + " was not found."));
        if (self.equals(record.getEmployeeRef())) {
            throw new AccessDeniedException("You cannot override your own attendance record.");
        }
        if (record.getStatus() != AttendanceStatus.FINALIZED) {
            throw new InvalidRequestException("Only a finalized day can be overridden.");
        }
        if (request.correctedCheckInAt() == null && request.correctedCheckOutAt() == null) {
            throw new InvalidRequestException("At least one corrected check-in or check-out time must be provided.");
        }
        Instant checkIn = request.correctedCheckInAt() != null ? request.correctedCheckInAt() : record.getCheckInAt();
        Instant checkOut = request.correctedCheckOutAt() != null ? request.correctedCheckOutAt() : record.getCheckOutAt();
        if (checkIn != null && checkOut != null && checkOut.isBefore(checkIn)) {
            throw new InvalidRequestException("Check-out cannot be before check-in.");
        }
        if (repository.existsByAttendanceIdAndStatus(record.getId(), CorrectionStatus.SUBMITTED)) {
            throw new ConflictException("A correction for this day is waiting for a decision. Decide it first.");
        }

        Instant now = Instant.now();
        AttendanceCorrection correction = AttendanceCorrection.exceptionalOverride(UUID.randomUUID(), record,
                request.correctedCheckInAt(), request.correctedCheckOutAt(), request.reason().trim(), actor, now);
        repository.save(correction);
        record.applyApprovedCorrection(request.correctedCheckInAt(), request.correctedCheckOutAt(), actor, now);

        Map<String, Object> payload = eventPayload(correction, record, actor, now);
        payload.put("exceptionalOverride", true);
        outboxEventWriter.write("attendance.correction-approved.v1", correction.getId(), payload, correlationId);
        Map<String, Object> audit = new HashMap<>(payload);
        audit.put("reason", correction.getReason());
        outboxEventWriter.write("attendance.override-applied.v1", correction.getId(), audit, correlationId);
        return toResponse(correction);
    }

    private static boolean hasAuthority(Authentication authentication, String authority) {
        return authentication.getAuthorities().stream().anyMatch(granted -> granted.getAuthority().equals(authority));
    }

    private static Map<String, Object> eventPayload(AttendanceCorrection correction, AttendanceRecord record, String actor, Instant now) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("correctionId", correction.getId().toString());
        payload.put("attendanceId", correction.getAttendanceId().toString());
        payload.put("employeeId", correction.getEmployeeRef().toString());
        payload.put("workDate", correction.getWorkDate().toString());
        putInstant(payload, "originalCheckInAt", correction.getOriginalCheckInAt());
        putInstant(payload, "originalCheckOutAt", correction.getOriginalCheckOutAt());
        putInstant(payload, "correctedCheckInAt", record.getCheckInAt());
        putInstant(payload, "correctedCheckOutAt", record.getCheckOutAt());
        payload.put("approvedBy", actor);
        payload.put("approvedAt", now.toString());
        return payload;
    }

    private static void putInstant(Map<String, Object> payload, String key, Instant value) {
        if (value != null) {
            payload.put(key, value.toString());
        }
    }

    private CorrectionDtos.Response toResponse(AttendanceCorrection c) {
        return new CorrectionDtos.Response(c.getId(), c.getAttendanceId(), c.getEmployeeRef(), c.getWorkDate(),
                c.getOriginalCheckInAt(), c.getOriginalCheckOutAt(), c.getProposedCheckInAt(), c.getProposedCheckOutAt(),
                c.getReason(), c.getStatus(), c.getRequestedBy(), c.getDecidedBy(), c.getDecidedAt(), c.getCreatedAt(),
                c.isExceptionalOverride());
    }
}
