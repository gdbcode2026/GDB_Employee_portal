package com.growdigitalbridge.attendance.service;

import com.growdigitalbridge.attendance.api.dto.Decision;
import com.growdigitalbridge.attendance.api.dto.PageResponse;
import com.growdigitalbridge.attendance.api.dto.WfhRequestDtos;
import com.growdigitalbridge.attendance.domain.WfhRequest;
import com.growdigitalbridge.attendance.domain.WfhRequestStatus;
import com.growdigitalbridge.attendance.repository.WfhRequestRepository;
import com.growdigitalbridge.attendance.client.LeaveClient;
import com.growdigitalbridge.attendance.service.exception.InvalidLifecycleTransitionException;
import com.growdigitalbridge.attendance.service.exception.InvalidRequestException;
import com.growdigitalbridge.attendance.service.exception.ResourceNotFoundException;
import com.growdigitalbridge.attendance.service.exception.ConflictException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owns work-from-home requests. No approval endpoint is listed in docs/api/API.md for this
 * sub-resource, but the RBAC permission catalogue documents {@code wfh.approve.team/approve.all}
 * - so a direct decision endpoint is provided here, mirroring the shape of Leave's documented
 * {@code /leave/requests/{id}/decisions}, rather than left unusable. See ApiExceptionHandler
 * report notes for this flagged minimum decision.
 */
@Service
public class WfhRequestService {

    private final WfhRequestRepository repository;
    private final AttendanceAccessGuard accessGuard;
    private final OrganizationScopeChecker scopeChecker;
    private final LeaveClient leaveClient;

    public WfhRequestService(WfhRequestRepository repository, AttendanceAccessGuard accessGuard,
                              OrganizationScopeChecker scopeChecker, LeaveClient leaveClient) {
        this.repository = repository;
        this.accessGuard = accessGuard;
        this.scopeChecker = scopeChecker;
        this.leaveClient = leaveClient;
    }

    @Transactional
    public WfhRequestDtos.Response create(Authentication authentication, WfhRequestDtos.CreateRequest request, String actor) {
        UUID employeeRef = accessGuard.resolveSelf(authentication)
                .orElseThrow(() -> new ResourceNotFoundException("No employee profile is linked to this identity."));
        if (request.endDate().isBefore(request.startDate())) {
            throw new InvalidRequestException("The end date cannot precede the start date.");
        }
        // Two overlapping work-from-home requests would double-count the same days, so refuse the second one.
        // The lock makes simultaneous submissions take turns; rejected and cancelled requests never block.
        repository.lockEmployee("wfh:" + employeeRef);
        rejectOverlap(employeeRef, request.startDate(), request.endDate(), null);
        rejectLeaveOverlap(employeeRef, request.startDate(), request.endDate());
        Instant now = Instant.now();
        WfhRequest wfhRequest = new WfhRequest(UUID.randomUUID(), employeeRef, request.startDate(), request.endDate(),
                request.reason(), actor, now);
        repository.save(wfhRequest);
        return toResponse(wfhRequest);
    }

    @Transactional(readOnly = true)
    public PageResponse<WfhRequestDtos.Response> list(Authentication authentication, UUID employeeId, WfhRequestStatus status, Pageable pageable) {
        AttendanceAccessGuard.ListScope scope = accessGuard.resolveListScope(authentication);
        if (!scope.allowed()) {
            throw new AccessDeniedException("Listing WFH requests requires self, team, or all read scope.");
        }
        Page<WfhRequest> page;
        if (scope.unrestricted()) {
            page = employeeId == null ? all(status, pageable) : within(Set.of(employeeId), status, pageable);
        } else if (scope.allowedIds().isEmpty() || (employeeId != null && !scope.allowedIds().contains(employeeId))) {
            page = Page.empty(pageable);
        } else {
            page = within(employeeId != null ? Set.of(employeeId) : scope.allowedIds(), status, pageable);
        }
        return PageResponse.of(page.map(this::toResponse));
    }

    private Page<WfhRequest> all(WfhRequestStatus status, Pageable pageable) {
        return status == null ? repository.findAll(pageable) : repository.findByStatus(status, pageable);
    }

    private Page<WfhRequest> within(java.util.Collection<UUID> employeeRefs, WfhRequestStatus status, Pageable pageable) {
        return status == null ? repository.searchWithinScope(employeeRefs, pageable) : repository.findByEmployeeRefInAndStatus(employeeRefs, status, pageable);
    }

    @Transactional
    public WfhRequestDtos.Response decide(UUID id, Authentication authentication, WfhRequestDtos.DecisionRequest request, String actor) {
        WfhRequest wfhRequest = repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("WFH request " + id + " was not found."));
        if (accessGuard.requireSelf(authentication).equals(wfhRequest.getEmployeeRef())) {
            throw new AccessDeniedException("You cannot decide your own work-from-home request.");
        }
        if (!scopeChecker.canDecide(authentication, wfhRequest.getEmployeeRef(), "wfh.approve.team", "wfh.approve.all")) {
            throw new ResourceNotFoundException("WFH request " + id + " was not found.");
        }
        if (wfhRequest.getStatus() != WfhRequestStatus.SUBMITTED) {
            throw new InvalidLifecycleTransitionException("WFH request " + id + " has already been decided.");
        }
        if (request.decision() == Decision.APPROVED) {
            // Re-check at approval: another request for the same days may have been approved since this one was sent.
            repository.lockEmployee("wfh:" + wfhRequest.getEmployeeRef());
            rejectOverlap(wfhRequest.getEmployeeRef(), wfhRequest.getStartDate(), wfhRequest.getEndDate(), wfhRequest.getId());
            rejectLeaveOverlap(wfhRequest.getEmployeeRef(), wfhRequest.getStartDate(), wfhRequest.getEndDate());
        }
        wfhRequest.decide(request.decision() == Decision.APPROVED ? WfhRequestStatus.APPROVED : WfhRequestStatus.REJECTED,
                actor, Instant.now());
        return toResponse(wfhRequest);
    }

    private static final List<WfhRequestStatus> ACTIVE = List.of(WfhRequestStatus.SUBMITTED, WfhRequestStatus.APPROVED);

    private void rejectOverlap(UUID employeeRef, LocalDate from, LocalDate to, UUID ignoreId) {
        repository.findOverlapping(employeeRef, ACTIVE, from, to).stream()
                .filter(other -> !other.getId().equals(ignoreId))
                .findFirst()
                .ifPresent(other -> {
                    throw new ConflictException("A work-from-home request (" + other.getStatus().name().toLowerCase() + ") for "
                            + other.getStartDate() + " to " + other.getEndDate() + " already covers some of these days.");
                });
    }

    private void rejectLeaveOverlap(UUID employeeRef, LocalDate from, LocalDate to) {
        LeaveClient.LeaveOverlap leave = leaveClient.approvedLeaveOverlap(employeeRef, from, to);
        if (!leave.known()) {
            throw new ConflictException("Leave overlap could not be verified because the Leave service is unavailable. Please try again later.");
        }
        if (leave.overlaps()) {
            throw new ConflictException("Work from home cannot overlap approved leave (" + leave.startDate()
                    + " to " + leave.endDate() + ").");
        }
    }

    /**
     * Whether the employee has APPROVED work from home on any day of from..to. Used by Leave Service, so leave is not
     * granted on a day the employee is already approved to work from home. Callers may ask about themselves; asking
     * about someone else needs team or organization-wide read or leave-approval authority.
     */
    @Transactional(readOnly = true)
    public WfhRequestDtos.OverlapResponse approvedOverlap(Authentication authentication, UUID employeeId, LocalDate from, LocalDate to) {
        if (to.isBefore(from)) {
            throw new InvalidRequestException("The end date cannot precede the start date.");
        }
        boolean self = accessGuard.isSelf(authentication, employeeId);
        boolean allowed = self
                || hasAuthority(authentication, "attendance.read.all")
                || hasAuthority(authentication, "leave.approve.all")
                || ((hasAuthority(authentication, "attendance.read.team") || hasAuthority(authentication, "leave.approve.team"))
                        && accessGuard.isWithinCallersTeamScope(authentication, employeeId));
        if (!allowed) {
            throw new AccessDeniedException("You may not check work-from-home for this employee.");
        }
        return repository.findOverlapping(employeeId, List.of(WfhRequestStatus.APPROVED), from, to).stream().findFirst()
                .map(found -> new WfhRequestDtos.OverlapResponse(true, found.getStartDate(), found.getEndDate()))
                .orElse(new WfhRequestDtos.OverlapResponse(false, null, null));
    }

    private static boolean hasAuthority(Authentication authentication, String authority) {
        return authentication.getAuthorities().stream().anyMatch(granted -> granted.getAuthority().equals(authority));
    }

    private WfhRequestDtos.Response toResponse(WfhRequest request) {
        return new WfhRequestDtos.Response(request.getId(), request.getEmployeeRef(), request.getStartDate(),
                request.getEndDate(), request.getReason(), request.getStatus(), request.getDecidedBy(), request.getDecidedAt());
    }
}
