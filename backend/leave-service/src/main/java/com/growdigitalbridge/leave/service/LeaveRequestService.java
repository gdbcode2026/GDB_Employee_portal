package com.growdigitalbridge.leave.service;

import com.growdigitalbridge.leave.api.dto.Decision;
import com.growdigitalbridge.leave.api.dto.LeaveRequestDtos;
import com.growdigitalbridge.leave.api.dto.PageResponse;
import com.growdigitalbridge.leave.client.AttendanceClient;
import com.growdigitalbridge.leave.domain.DayPart;
import com.growdigitalbridge.leave.domain.EscalationStatus;
import com.growdigitalbridge.leave.domain.LeaveBalance;
import com.growdigitalbridge.leave.domain.LeaveRequest;
import com.growdigitalbridge.leave.domain.LeaveRequestStatus;
import com.growdigitalbridge.leave.domain.RequesterTier;
import com.growdigitalbridge.leave.repository.LeaveBalanceRepository;
import com.growdigitalbridge.leave.repository.LeaveRequestRepository;
import com.growdigitalbridge.leave.repository.LeaveTypeRepository;
import com.growdigitalbridge.leave.service.exception.ConflictException;
import com.growdigitalbridge.leave.service.exception.InvalidLifecycleTransitionException;
import com.growdigitalbridge.leave.service.exception.InvalidRequestException;
import com.growdigitalbridge.leave.service.exception.ResourceNotFoundException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owns leave application, decisions, and cancellation. Units are the inclusive calendar-day
 * count between start and end date - weekend/holiday exclusion is not applied because no
 * holiday calendar or half-day policy is documented anywhere in this platform yet; this is a
 * flagged minimum decision, not an invented business rule. Balance reservation uses a
 * pessimistic row lock (see LeaveBalanceRepository) so concurrent requests against the same
 * balance cannot both succeed past the available amount.
 */
@Service
public class LeaveRequestService {

    private final LeaveRequestRepository repository;
    private final LeaveBalanceRepository balanceRepository;
    private final LeaveTypeRepository leaveTypeRepository;
    private final LeaveAccessGuard accessGuard;
    private final OutboxEventWriter outboxEventWriter;
    private final AttendanceClient attendanceClient;

    public LeaveRequestService(LeaveRequestRepository repository, LeaveBalanceRepository balanceRepository,
                                LeaveTypeRepository leaveTypeRepository, LeaveAccessGuard accessGuard,
                                OutboxEventWriter outboxEventWriter, AttendanceClient attendanceClient) {
        this.repository = repository;
        this.balanceRepository = balanceRepository;
        this.leaveTypeRepository = leaveTypeRepository;
        this.accessGuard = accessGuard;
        this.outboxEventWriter = outboxEventWriter;
        this.attendanceClient = attendanceClient;
    }

    @Transactional
    public LeaveRequestDtos.Response create(Authentication authentication, LeaveRequestDtos.CreateRequest request,
                                             String actor, UUID correlationId) {
        UUID employeeRef = accessGuard.resolveSelf(authentication)
                .orElseThrow(() -> new ResourceNotFoundException("No employee profile is linked to this identity."));
        if (request.endDate().isBefore(request.startDate())) {
            throw new InvalidRequestException("The end date cannot precede the start date.");
        }
        if (request.startDate().getYear() != request.endDate().getYear()) {
            throw new InvalidRequestException("Leave requests must fall within a single calendar year.");
        }
        if (!leaveTypeRepository.existsById(request.leaveTypeId())) {
            throw new ResourceNotFoundException("Leave type " + request.leaveTypeId() + " was not found.");
        }
        DayPart dayPart = request.dayPart() == null ? DayPart.FULL : request.dayPart();
        if (dayPart.isHalfDay() && !request.startDate().equals(request.endDate())) {
            throw new InvalidRequestException("A half-day request must be for a single date.");
        }
        BigDecimal units = dayPart.unitsFor(request.startDate(), request.endDate());

        // One person cannot hold two active leave requests for the same time, nor take leave on an approved
        // work-from-home day. The lock makes simultaneous submissions take turns.
        repository.lockEmployee("leave:" + employeeRef);
        rejectClashes(employeeRef, request.startDate(), request.endDate(), dayPart, null);

        LeaveBalance balance = balanceRepository.findForUpdate(employeeRef, request.leaveTypeId(), request.startDate().getYear())
                .orElseThrow(() -> new InvalidRequestException("No leave balance has been allocated for this employee, type, and year."));
        if (balance.available().compareTo(units) < 0) {
            throw new InvalidRequestException("Insufficient leave balance: " + balance.available() + " day(s) available, " + units + " requested.");
        }

        Instant now = Instant.now();
        balance.reserve(units, actor, now);

        LeaveRequest leaveRequest = new LeaveRequest(UUID.randomUUID(), employeeRef, request.leaveTypeId(),
                request.startDate(), request.endDate(), units, request.reason(), actor, now);
        leaveRequest.setDayPart(dayPart);
        RequesterTier tier = ApprovalPolicy.tierOf(accessGuard.rolesOf(authentication));
        // Only a CONFIRMED absence of a manager is flagged here. A plain employee's token cannot read
        // reporting relations, so "unknown" is left unflagged and the Needs Escalation list works it out.
        EscalationStatus escalation = tier == RequesterTier.STANDARD
                ? (accessGuard.directManagerLookupOf(employeeRef).confirmedNoManager() ? EscalationStatus.NO_DIRECT_MANAGER : EscalationStatus.NONE)
                : ApprovalPolicy.escalationFor(tier, Optional.empty());
        leaveRequest.route(tier, escalation);
        repository.save(leaveRequest);
        if (escalation != EscalationStatus.NONE) {
            outboxEventWriter.write("leave.escalated.v1", leaveRequest.getId(), Map.of(
                    "requestId", leaveRequest.getId().toString(),
                    "employeeId", employeeRef.toString(),
                    "escalationStatus", escalation.name()), correlationId);
        }
        outboxEventWriter.write("leave.requested.v1", leaveRequest.getId(), Map.of(
                "requestId", leaveRequest.getId().toString(),
                "employeeId", employeeRef.toString(),
                "leaveTypeId", request.leaveTypeId().toString(),
                "startDate", request.startDate().toString(),
                "endDate", request.endDate().toString(),
                "dayPart", dayPart.name()), correlationId);

        return toResponse(leaveRequest);
    }

    @Transactional(readOnly = true)
    public PageResponse<LeaveRequestDtos.Response> list(Authentication authentication, UUID employeeId, LeaveRequestStatus status,
                                                          UUID leaveTypeId, LocalDate from, LocalDate to, Pageable pageable) {
        LeaveAccessGuard.ListScope scope = accessGuard.resolveListScope(authentication);
        if (!scope.allowed()) {
            throw new AccessDeniedException("Listing leave requests requires self, team, or all read scope.");
        }
        Page<LeaveRequest> page;
        if (scope.unrestricted()) {
            page = employeeId == null
                    ? repository.searchAll(status, leaveTypeId, from, to, pageable)
                    : repository.searchWithinScope(Set.of(employeeId), status, leaveTypeId, from, to, pageable);
        } else if (scope.allowedIds().isEmpty() || (employeeId != null && !scope.allowedIds().contains(employeeId))) {
            page = Page.empty(pageable);
        } else {
            var effectiveIds = employeeId != null ? Set.of(employeeId) : scope.allowedIds();
            page = repository.searchWithinScope(effectiveIds, status, leaveTypeId, from, to, pageable);
        }
        return PageResponse.of(page.map(this::toResponse));
    }

    @Transactional
    public LeaveRequestDtos.Response cancel(UUID id, Authentication authentication, String actor) {
        LeaveRequest leaveRequest = repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Leave request " + id + " was not found."));
        UUID self = accessGuard.resolveSelf(authentication)
                .orElseThrow(() -> new ResourceNotFoundException("No employee profile is linked to this identity."));
        if (!leaveRequest.getEmployeeRef().equals(self)) {
            throw new ResourceNotFoundException("Leave request " + id + " was not found.");
        }
        if (leaveRequest.getStatus() != LeaveRequestStatus.SUBMITTED) {
            throw new InvalidLifecycleTransitionException("Leave request " + id + " cannot be cancelled from its current state.");
        }
        Instant now = Instant.now();
        LeaveBalance balance = balanceRepository.findForUpdate(leaveRequest.getEmployeeRef(), leaveRequest.getLeaveTypeId(),
                        leaveRequest.getStartDate().getYear())
                .orElseThrow(() -> new IllegalStateException("Leave balance missing for a request that reserved it."));
        balance.release(leaveRequest.getUnits(), actor, now);
        leaveRequest.cancel(actor, now);
        return toResponse(leaveRequest);
    }

    @Transactional
    public LeaveRequestDtos.Response decide(UUID id, Authentication authentication, LeaveRequestDtos.DecisionRequest request,
                                             String actor, UUID correlationId) {
        LeaveRequest leaveRequest = repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Leave request " + id + " was not found."));
        assertMayDecide(authentication, leaveRequest, id);
        if (leaveRequest.getStatus() != LeaveRequestStatus.SUBMITTED) {
            throw new InvalidLifecycleTransitionException("Leave request " + id + " has already been decided.");
        }
        if (request.decision() == Decision.APPROVED) {
            // Re-check at approval: something may have been approved for the same time since this request was sent.
            repository.lockEmployee("leave:" + leaveRequest.getEmployeeRef());
            rejectClashes(leaveRequest.getEmployeeRef(), leaveRequest.getStartDate(), leaveRequest.getEndDate(),
                    leaveRequest.getDayPart(), leaveRequest.getId());
        }
        Instant now = Instant.now();
        LeaveBalance balance = balanceRepository.findForUpdate(leaveRequest.getEmployeeRef(), leaveRequest.getLeaveTypeId(),
                        leaveRequest.getStartDate().getYear())
                .orElseThrow(() -> new IllegalStateException("Leave balance missing for a request that reserved it."));

        if (request.decision() == Decision.APPROVED) {
            balance.consume(leaveRequest.getUnits(), actor, now);
            leaveRequest.decide(LeaveRequestStatus.APPROVED, actor, now);
            outboxEventWriter.write("leave.approved.v1", leaveRequest.getId(), Map.of(
                    "requestId", leaveRequest.getId().toString(),
                    "employeeId", leaveRequest.getEmployeeRef().toString(),
                    "approvedUnits", leaveRequest.getUnits().toString()), correlationId);
        } else {
            balance.release(leaveRequest.getUnits(), actor, now);
            leaveRequest.decide(LeaveRequestStatus.REJECTED, actor, now);
            outboxEventWriter.write("leave.rejected.v1", leaveRequest.getId(), Map.of(
                    "requestId", leaveRequest.getId().toString(),
                    "employeeId", leaveRequest.getEmployeeRef().toString()), correlationId);
        }
        return toResponse(leaveRequest);
    }

    private static final int CANDIDATE_LIMIT = 200;
    private static final List<LeaveRequestStatus> ACTIVE = List.of(LeaveRequestStatus.SUBMITTED, LeaveRequestStatus.APPROVED);

    /** Refuses a request that clashes with another active leave request, or with approved work from home. */
    private void rejectClashes(UUID employeeRef, LocalDate start, LocalDate end, DayPart part, UUID ignoreId) {
        repository.findOverlapping(employeeRef, ACTIVE, start, end).stream()
                .filter(other -> !other.getId().equals(ignoreId))
                .filter(other -> DayPart.overlaps(start, end, part, other.getStartDate(), other.getEndDate(), other.getDayPart()))
                .findFirst()
                .ifPresent(other -> {
                    throw new ConflictException("This overlaps another leave request (" + other.getStatus().name().toLowerCase()
                            + ") for " + other.getStartDate() + " to " + other.getEndDate() + ".");
                });
        AttendanceClient.WfhOverlap wfh = attendanceClient.approvedWfhOverlap(employeeRef, start, end);
        if (wfh != null && !wfh.known()) {
            throw new ConflictException("Work-from-home overlap could not be verified because the Attendance service is unavailable. Please try again later.");
        }
        if (wfh != null && wfh.overlaps()) {
            throw new ConflictException("Leave cannot be taken on approved work-from-home days (" + wfh.startDate()
                    + " to " + wfh.endDate() + ").");
        }
    }

    private void assertMayDecide(Authentication authentication, LeaveRequest leaveRequest, UUID id) {
        ApprovalPolicy.Approver approver = accessGuard.approverOf(authentication);
        if (approver.employeeRef() == null) {
            throw new AccessDeniedException("Your employee profile could not be resolved, so this request cannot be decided.");
        }
        ApprovalPolicy.Verdict verdict = ApprovalPolicy.evaluate(approver, leaveRequest.getEmployeeRef(), leaveRequest.getRequesterTier(),
                () -> accessGuard.directManagerOf(leaveRequest.getEmployeeRef()));
        switch (verdict) {
            case SELF -> throw new AccessDeniedException("You cannot decide your own leave request.");
            case NOT_ELIGIBLE -> throw new ResourceNotFoundException("Leave request " + id + " was not found.");
            case ALLOWED -> { }
        }
    }

    /** Submitted requests this caller may decide right now (their direct reports; everyone for HR / Super Admin, by tier). */
    @Transactional(readOnly = true)
    public PageResponse<LeaveRequestDtos.Response> awaitingMyDecision(Authentication authentication) {
        ApprovalPolicy.Approver approver = accessGuard.approverOf(authentication);
        if (approver.employeeRef() == null) {
            return PageResponse.empty(0, CANDIDATE_LIMIT);
        }
        Pageable pageable = PageRequest.of(0, CANDIDATE_LIMIT, Sort.by("createdAt").ascending());
        Page<LeaveRequest> candidates;
        if (approver.approveAll()) {
            candidates = repository.searchAll(LeaveRequestStatus.SUBMITTED, null, null, null, pageable);
        } else {
            Set<UUID> team = accessGuard.teamScopeOf(approver.employeeRef());
            if (team.isEmpty()) {
                return PageResponse.empty(0, CANDIDATE_LIMIT);
            }
            candidates = repository.searchWithinScope(team, LeaveRequestStatus.SUBMITTED, null, null, null, pageable);
        }
        return decidableOnly(approver, candidates.getContent());
    }

    /** The manual "Needs escalation" list: pending requests that cannot follow the normal manager route, decidable by this caller. */
    @Transactional(readOnly = true)
    public PageResponse<LeaveRequestDtos.Response> needsEscalation(Authentication authentication) {
        ApprovalPolicy.Approver approver = accessGuard.approverOf(authentication);
        if (approver.employeeRef() == null) {
            return PageResponse.empty(0, CANDIDATE_LIMIT);
        }
        Pageable pageable = PageRequest.of(0, CANDIDATE_LIMIT, Sort.by("createdAt").ascending());
        List<LeaveRequest> candidates = new ArrayList<>(
                repository.findByStatusAndEscalationStatusNot(LeaveRequestStatus.SUBMITTED, EscalationStatus.NONE, pageable).getContent());
        // Requests submitted when the manager could not be looked up: check again with this caller's token.
        Map<UUID, Boolean> noManager = new HashMap<>();
        Set<UUID> computed = new HashSet<>();
        for (LeaveRequest pending : repository.findByStatusAndEscalationStatus(LeaveRequestStatus.SUBMITTED, EscalationStatus.NONE, pageable).getContent()) {
            if (pending.getRequesterTier() == RequesterTier.HR || pending.getRequesterTier() == RequesterTier.SUPER_ADMIN) {
                continue;
            }
            if (noManager.computeIfAbsent(pending.getEmployeeRef(), ref -> accessGuard.directManagerLookupOf(ref).confirmedNoManager())) {
                candidates.add(pending);
                computed.add(pending.getId());
            }
        }
        PageResponse<LeaveRequestDtos.Response> decidable = decidableOnly(approver, candidates);
        List<LeaveRequestDtos.Response> items = decidable.items().stream()
                .map(item -> computed.contains(item.id()) ? withEscalation(item, EscalationStatus.NO_DIRECT_MANAGER) : item)
                .toList();
        return new PageResponse<>(items, new PageResponse.PageMeta(0, CANDIDATE_LIMIT, items.size()));
    }

    private static LeaveRequestDtos.Response withEscalation(LeaveRequestDtos.Response item, EscalationStatus escalation) {
        return new LeaveRequestDtos.Response(item.id(), item.employeeRef(), item.leaveTypeId(), item.startDate(), item.endDate(),
                item.units(), item.reason(), item.status(), item.decidedBy(), item.decidedAt(), escalation, item.dayPart());
    }

    private PageResponse<LeaveRequestDtos.Response> decidableOnly(ApprovalPolicy.Approver approver, List<LeaveRequest> candidates) {
        Map<UUID, Optional<UUID>> managers = new HashMap<>();
        List<LeaveRequestDtos.Response> items = candidates.stream()
                .filter(request -> ApprovalPolicy.evaluate(approver, request.getEmployeeRef(), request.getRequesterTier(),
                        () -> managers.computeIfAbsent(request.getEmployeeRef(), accessGuard::directManagerOf)) == ApprovalPolicy.Verdict.ALLOWED)
                .map(this::toResponse)
                .toList();
        return new PageResponse<>(items, new PageResponse.PageMeta(0, CANDIDATE_LIMIT, items.size()));
    }

    @Transactional(readOnly = true)
    public LeaveRequestDtos.OverlapResponse approvedLeaveOverlap(Authentication authentication, UUID employeeId, LocalDate from, LocalDate to) {
        if (to.isBefore(from)) {
            throw new InvalidRequestException("The end date cannot precede the start date.");
        }
        boolean self = accessGuard.resolveSelf(authentication).map(employeeId::equals).orElse(false);
        boolean allowed = self
                || hasAuthority(authentication, "leave.read.all")
                || hasAuthority(authentication, "wfh.approve.all")
                || ((hasAuthority(authentication, "leave.read.team") || hasAuthority(authentication, "wfh.approve.team"))
                        && accessGuard.isWithinCallersTeamScope(authentication, employeeId));
        if (!allowed) {
            throw new AccessDeniedException("You may not check leave for this employee.");
        }
        return repository.findOverlapping(employeeId, List.of(LeaveRequestStatus.APPROVED), from, to).stream().findFirst()
                .map(found -> new LeaveRequestDtos.OverlapResponse(true, found.getStartDate(), found.getEndDate()))
                .orElse(new LeaveRequestDtos.OverlapResponse(false, null, null));
    }

    private static boolean hasAuthority(Authentication authentication, String authority) {
        return authentication.getAuthorities().stream().anyMatch(granted -> granted.getAuthority().equals(authority));
    }

    private LeaveRequestDtos.Response toResponse(LeaveRequest request) {
        return new LeaveRequestDtos.Response(request.getId(), request.getEmployeeRef(), request.getLeaveTypeId(),
                request.getStartDate(), request.getEndDate(), request.getUnits(), request.getReason(),
                request.getStatus(), request.getDecidedBy(), request.getDecidedAt(), request.getEscalationStatus(), request.getDayPart());
    }
}
