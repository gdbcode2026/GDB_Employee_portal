package com.growdigitalbridge.payroll.service;

import com.growdigitalbridge.payroll.api.dto.PayrollCostSummaryDtos;
import com.growdigitalbridge.payroll.api.dto.PayrollRunDtos;
import com.growdigitalbridge.payroll.calculation.CalculationResult;
import com.growdigitalbridge.payroll.calculation.PayrollCalculationEngine;
import com.growdigitalbridge.payroll.client.EmployeeClient;
import com.growdigitalbridge.payroll.domain.PayrollAttendanceCorrection;
import com.growdigitalbridge.payroll.domain.PayrollCorrectionRunFlag;
import com.growdigitalbridge.payroll.domain.PayrollPeriod;
import com.growdigitalbridge.payroll.domain.PayrollPeriodStatus;
import com.growdigitalbridge.payroll.domain.PayrollRun;
import com.growdigitalbridge.payroll.domain.PayrollRunStatus;
import com.growdigitalbridge.payroll.domain.PayrollRunType;
import com.growdigitalbridge.payroll.repository.PayrollAttendanceCorrectionRepository;
import com.growdigitalbridge.payroll.repository.PayrollCorrectionRunFlagRepository;
import com.growdigitalbridge.payroll.repository.PayrollExceptionRepository;
import com.growdigitalbridge.payroll.repository.PayrollPeriodRepository;
import com.growdigitalbridge.payroll.repository.PayrollRunLineRepository;
import com.growdigitalbridge.payroll.repository.PayrollRunRepository;
import com.growdigitalbridge.payroll.service.exception.CalculationFailedException;
import com.growdigitalbridge.payroll.service.exception.ConflictException;
import com.growdigitalbridge.payroll.service.exception.InvalidLifecycleTransitionException;
import com.growdigitalbridge.payroll.service.exception.InvalidRequestException;
import com.growdigitalbridge.payroll.service.exception.ResourceNotFoundException;
import jakarta.persistence.Tuple;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Owns {@link PayrollRun} creation and the Section D state machine, including the Phase 2
 * calculation lifecycle: DRAFT/REJECTED/CALCULATION_FAILED -&gt; PROCESSING -&gt; CALCULATED (or -&gt;
 * CALCULATION_FAILED on error) -&gt; PENDING_APPROVAL -&gt; APPROVED -&gt; FINALIZED.
 *
 * <p>{@code process} is deliberately NOT itself {@code @Transactional}: it orchestrates three
 * separate transactions so that (a) the PROCESSING status commits and is visible for the
 * duration of calculation, (b) {@link PayrollCalculationEngine#calculate} runs in its own
 * transaction that rolls back completely on any failure (no partial {@code PayrollRunLine}s -
 * item 9), and (c) a calculation failure is still safely recorded as {@code CALCULATION_FAILED}
 * in a transaction of its own, independent of (and after) that rollback. {@code
 * TransactionTemplate} is used for (a)/(c) specifically so this still works correctly regardless
 * of caller context, without relying on Spring proxy self-invocation across methods on this same
 * bean.
 *
 * <p>Self-approval prevention (Section J): approve/reject/finalize all reject an attempt where
 * the acting identity equals the run's own {@code initiatedBy}, regardless of whether that
 * identity also holds {@code payroll.approve}.
 *
 * <p>{@code finalizeRun} produces the {@code payroll.processed.v1} (PAYROLL_PROCESSED) domain
 * event, with the exact payload Section Q locks - run/period ID and employee count - and then
 * triggers {@link PayslipGenerationService} to generate one {@link
 * com.growdigitalbridge.payroll.domain.Payslip} per employee. The state transition/event and the
 * payslip generation are deliberately separate transactions (the same pattern as {@code
 * process}): a payslip failure for one or more employees never rolls back the FINALIZED status or
 * the PAYROLL_PROCESSED event, and never makes a FINALIZED run mutable again. Calling {@code
 * finalizeRun} again on an already-FINALIZED run is therefore safe and is the documented retry
 * mechanism (Section G/13): the state transition and event are skipped (no re-mutation, no
 * duplicate event), and only the still-missing payslips are (re)attempted.
 */
@Service
public class PayrollRunService {

    private static final Set<PayrollRunStatus> REPROCESSABLE =
            EnumSet.of(PayrollRunStatus.DRAFT, PayrollRunStatus.REJECTED, PayrollRunStatus.CALCULATION_FAILED);

    private final PayrollRunRepository repository;
    private final PayrollPeriodRepository periodRepository;
    private final PayrollRunLineRepository lineRepository;
    private final PayrollExceptionRepository exceptionRepository;
    private final EmployeeClient employeeClient;
    private final PayrollCalculationEngine calculationEngine;
    private final OutboxEventWriter outboxEventWriter;
    private final PayrollAuditLog auditLog;
    private final com.growdigitalbridge.payroll.payslip.PayslipGenerationService payslipGenerationService;
    private final PayrollAttendanceCorrectionRepository correctionRepository;
    private final PayrollCorrectionRunFlagRepository correctionFlagRepository;
    private final TransactionTemplate transactionTemplate;

    public PayrollRunService(PayrollRunRepository repository, PayrollPeriodRepository periodRepository,
                              PayrollRunLineRepository lineRepository, PayrollExceptionRepository exceptionRepository,
                              EmployeeClient employeeClient, PayrollCalculationEngine calculationEngine,
                              OutboxEventWriter outboxEventWriter, PayrollAuditLog auditLog,
                              com.growdigitalbridge.payroll.payslip.PayslipGenerationService payslipGenerationService,
                              PayrollAttendanceCorrectionRepository correctionRepository,
                              PayrollCorrectionRunFlagRepository correctionFlagRepository,
                              PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.periodRepository = periodRepository;
        this.lineRepository = lineRepository;
        this.exceptionRepository = exceptionRepository;
        this.employeeClient = employeeClient;
        this.calculationEngine = calculationEngine;
        this.outboxEventWriter = outboxEventWriter;
        this.auditLog = auditLog;
        this.payslipGenerationService = payslipGenerationService;
        this.correctionRepository = correctionRepository;
        this.correctionFlagRepository = correctionFlagRepository;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Transactional
    public PayrollRunDtos.Response create(PayrollRunDtos.CreateRequest request, String actor, UUID correlationId) {
        PayrollPeriod period = periodRepository.findById(request.periodId())
                .orElseThrow(() -> new ResourceNotFoundException("Payroll period " + request.periodId() + " was not found."));
        if (period.getStatus() != PayrollPeriodStatus.OPEN) {
            throw new InvalidRequestException("Payroll period " + period.getId() + " is not open.");
        }
        repository.findByPeriodIdAndRunTypeAndCorrectsRunId(period.getId(), PayrollRunType.REGULAR, null).ifPresent(existing -> {
            throw new ConflictException("A payroll run already exists for period " + period.getId() + ".");
        });

        Instant now = Instant.now();
        PayrollRun run = new PayrollRun(UUID.randomUUID(), period.getId(),
                employeeClient.resolveEmployeeRefsEligibleForPeriod(period.getStartDate(), period.getEndDate()), actor, now);
        repository.save(run);
        auditLog.runCreated(run.getId(), actor, correlationId);
        return toResponse(run);
    }

    /**
     * Section K: creates a new {@code ADJUSTMENT} run against an already-{@code FINALIZED}
     * {@code originalRunId}, which is never mutated here - only read for its period/status.
     * Reuses the exact same technical employee-snapshot mechanism as a regular run (item 4,
     * including the Payroll V1 terminated-employee eligibility fix below): no new eligibility
     * rule is invented, and no accounting/netting policy is applied - whatever corrected
     * compensation is effective for a snapshot employee is what {@link
     * com.growdigitalbridge.payroll.calculation.PayrollCalculationEngine} (called unchanged, via
     * {@link #process}) will resolve, producing a positive or negative line exactly as Section
     * K's signed-adjustment-lines model describes.
     */
    @Transactional
    public PayrollRunDtos.Response createAdjustment(UUID originalRunId, String actor, UUID correlationId) {
        PayrollRun original = find(originalRunId);
        if (original.getStatus() != PayrollRunStatus.FINALIZED) {
            throw new InvalidLifecycleTransitionException(
                    "An adjustment run can only be created against a FINALIZED original run; payroll run "
                            + originalRunId + " is " + original.getStatus() + ".");
        }
        if (repository.existsByCorrectsRunIdAndStatusNot(originalRunId, PayrollRunStatus.FINALIZED)) {
            throw new ConflictException(
                    "An adjustment run against payroll run " + originalRunId + " is already in progress.");
        }
        PayrollPeriod originalPeriod = periodRepository.findById(original.getPeriodId())
                .orElseThrow(() -> new ResourceNotFoundException("Payroll period " + original.getPeriodId() + " was not found."));

        Instant now = Instant.now();
        PayrollRun adjustment = new PayrollRun(UUID.randomUUID(), original.getPeriodId(), original.getId(),
                employeeClient.resolveEmployeeRefsEligibleForPeriod(originalPeriod.getStartDate(), originalPeriod.getEndDate()),
                actor, now);
        repository.save(adjustment);
        auditLog.adjustmentRunCreated(adjustment.getId(), original.getId(), actor, correlationId);
        return toResponse(adjustment);
    }

    @Transactional(readOnly = true)
    public PayrollRunDtos.Response getById(UUID id, String actor, UUID correlationId) {
        PayrollRun run = find(id);
        auditLog.sensitiveRead("run", id, actor, correlationId);
        return toResponse(run);
    }

    @Transactional(readOnly = true)
    public com.growdigitalbridge.payroll.api.dto.PageResponse<PayrollRunDtos.Response> list(Pageable pageable) {
        Page<PayrollRun> page = repository.findAll(pageable);
        return com.growdigitalbridge.payroll.api.dto.PageResponse.of(page.map(this::toResponse));
    }

    /**
     * Reporting V1 D3 (Payroll Cost Summary). {@code status} defaults to {@code FINALIZED} when
     * omitted - the documented default (docs/REPORTING_V1_REQUIREMENTS.md Section D3), since only
     * finalized runs represent real paid amounts. {@code periodId} is an optional exact filter.
     * Branching here (rather than a single JPQL query with a standalone {@code is null} check) is
     * deliberate - see {@link PayrollRunRepository}'s Javadoc for why. Each run - REGULAR or
     * ADJUSTMENT - is returned as its own row; this method never sums or nets across runs (GDB
     * decision, D3 Phase 1 review).
     */
    @Transactional(readOnly = true)
    public com.growdigitalbridge.payroll.api.dto.PageResponse<PayrollCostSummaryDtos.Response> costSummary(
            UUID periodId, PayrollRunStatus status, Pageable pageable) {
        PayrollRunStatus effectiveStatus = status != null ? status : PayrollRunStatus.FINALIZED;
        Page<PayrollRun> page = periodId != null
                ? repository.findByPeriodIdAndStatus(periodId, effectiveStatus, pageable)
                : repository.findByStatus(effectiveStatus, pageable);
        return com.growdigitalbridge.payroll.api.dto.PageResponse.of(page.map(this::toCostSummaryResponse));
    }

    /**
     * Orchestrates DRAFT/REJECTED/CALCULATION_FAILED -&gt; PROCESSING -&gt; CALCULATED, or -&gt;
     * CALCULATION_FAILED on error. See the class Javadoc for why this method itself is not
     * {@code @Transactional}.
     */
    public PayrollRunDtos.Response process(UUID id, String actor, UUID correlationId) {
        PayrollRunStatus currentStatus = find(id).getStatus();
        if (!REPROCESSABLE.contains(currentStatus)) {
            throw new InvalidLifecycleTransitionException("Payroll run " + id + " cannot be processed from status " + currentStatus + ".");
        }

        transactionTemplate.executeWithoutResult(status -> {
            PayrollRun run = find(id);
            run.startProcessing(actor, Instant.now());
            repository.save(run);
        });
        auditLog.processingStarted(id, actor, correlationId);

        try {
            CalculationResult result = calculationEngine.calculate(id, actor, correlationId);
            auditLog.calculationCompleted(id, actor, correlationId, result.lineCount(), result.exceptionCount());
        } catch (RuntimeException e) {
            transactionTemplate.executeWithoutResult(status -> {
                PayrollRun run = find(id);
                run.markCalculationFailed(actor, Instant.now());
                repository.save(run);
            });
            auditLog.calculationFailed(id, actor, correlationId, e.getClass().getSimpleName(), e.getMessage());
            throw new CalculationFailedException("Payroll run " + id + " calculation failed and was not finalized; see audit log.");
        }

        return toResponse(find(id));
    }

    @Transactional
    public PayrollRunDtos.Response submitForApproval(UUID id, String actor, UUID correlationId) {
        PayrollRun run = find(id);
        if (run.getStatus() != PayrollRunStatus.CALCULATED) {
            throw new InvalidLifecycleTransitionException("Payroll run " + id + " cannot be submitted for approval from status " + run.getStatus() + ".");
        }
        run.submitForApproval(actor, Instant.now());
        auditLog.runSubmittedForApproval(run.getId(), actor, correlationId);
        return toResponse(run);
    }

    @Transactional
    public PayrollRunDtos.Response approve(UUID id, String actor, UUID correlationId) {
        PayrollRun run = find(id);
        if (run.getStatus() != PayrollRunStatus.PENDING_APPROVAL) {
            throw new InvalidLifecycleTransitionException("Payroll run " + id + " cannot be approved from status " + run.getStatus() + ".");
        }
        assertNotSelfApproval(run, actor, correlationId);
        run.approve(actor, Instant.now());
        auditLog.runApproved(run.getId(), actor, correlationId);
        return toResponse(run);
    }

    @Transactional
    public PayrollRunDtos.Response reject(UUID id, String actor, UUID correlationId) {
        PayrollRun run = find(id);
        if (run.getStatus() != PayrollRunStatus.PENDING_APPROVAL) {
            throw new InvalidLifecycleTransitionException("Payroll run " + id + " cannot be rejected from status " + run.getStatus() + ".");
        }
        assertNotSelfApproval(run, actor, correlationId);
        run.reject(actor, Instant.now());
        auditLog.runRejected(run.getId(), actor, correlationId);
        return toResponse(run);
    }

    /**
     * Not {@code @Transactional} itself, for the same reason as {@code process}: the
     * state-transition-and-event step and the payslip-generation step must be able to commit (or
     * fail) independently. See the class Javadoc for the idempotent-retry behavior on an
     * already-FINALIZED run.
     */
    public PayrollRunDtos.Response finalizeRun(UUID id, String actor, UUID correlationId) {
        PayrollRun run = find(id);
        if (run.getStatus() == PayrollRunStatus.FINALIZED) {
            payslipGenerationService.generatePayslipsForRun(id, actor, correlationId);
            return toResponse(find(id));
        }
        if (run.getStatus() != PayrollRunStatus.APPROVED) {
            throw new InvalidLifecycleTransitionException("Payroll run " + id + " cannot be finalized from status " + run.getStatus() + ".");
        }
        assertNotSelfApproval(run, actor, correlationId);

        transactionTemplate.executeWithoutResult(status -> {
            PayrollRun r = find(id);
            r.finalizeRun(actor, Instant.now());
            repository.save(r);
            auditLog.runFinalized(r.getId(), actor, correlationId);
            outboxEventWriter.write("payroll.processed.v1", r.getId(), Map.of(
                    "payrollRunId", r.getId().toString(),
                    "periodId", r.getPeriodId().toString(),
                    "employeeCount", r.getEmployeeSnapshot().size()), correlationId);
        });

        flagPreExistingCorrections(id);
        payslipGenerationService.generatePayslipsForRun(id, actor, correlationId);
        return toResponse(find(id));
    }

    /**
     * Section J's rule, applied identically to approve/reject/finalize: the identity recorded as
     * {@code initiatedBy} may never act on its own run, even holding {@code payroll.approve}.
     */
    void assertNotSelfApproval(PayrollRun run, String actor, UUID correlationId) {
        if (run.getInitiatedBy() != null && run.getInitiatedBy().equals(actor)) {
            auditLog.selfApprovalRejected(run.getId(), actor, correlationId);
            throw new AccessDeniedException("The identity that initiated payroll run " + run.getId() + " may not approve, reject, or finalize it.");
        }
    }

    private void flagPreExistingCorrections(UUID runId) {
        transactionTemplate.executeWithoutResult(status -> {
            PayrollRun run = find(runId);
            PayrollPeriod period = periodRepository.findById(run.getPeriodId())
                    .orElseThrow(() -> new ResourceNotFoundException("Payroll period " + run.getPeriodId() + " was not found."));
            List<PayrollAttendanceCorrection> unflagged = correctionRepository.findUnflaggedForRun(
                    run.getEmployeeSnapshot(), period.getStartDate(), period.getEndDate(), runId);
            Instant now = Instant.now();
            unflagged.forEach(c -> correctionFlagRepository.save(
                    new PayrollCorrectionRunFlag(UUID.randomUUID(), c.getId(), runId, now)));
        });
    }

    private PayrollRun find(UUID id) {
        return repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Payroll run " + id + " was not found."));
    }

    private PayrollRunDtos.Response toResponse(PayrollRun run) {
        long lineCount = lineRepository.countByRunId(run.getId());
        long exceptionCount = exceptionRepository.countByRunId(run.getId());
        return new PayrollRunDtos.Response(run.getId(), run.getPeriodId(), run.getRunType(), run.getCorrectsRunId(),
                run.getStatus(), run.getEmployeeSnapshot().size(), (int) lineCount, (int) exceptionCount,
                run.getInitiatedBy(), run.getApprovedBy(), run.getApprovedAt(), run.getFinalizedAt(),
                run.getCreatedAt(), run.getUpdatedAt());
    }

    private PayrollCostSummaryDtos.Response toCostSummaryResponse(PayrollRun run) {
        PayrollPeriod period = periodRepository.findById(run.getPeriodId())
                .orElseThrow(() -> new ResourceNotFoundException("Payroll period " + run.getPeriodId() + " was not found."));
        Tuple totals = lineRepository.sumTotalsByRunId(run.getId());
        return new PayrollCostSummaryDtos.Response(run.getId(), run.getPeriodId(), period.getYear(), period.getMonth(),
                run.getRunType(), run.getCorrectsRunId(), run.getStatus(), run.getEmployeeSnapshot().size(),
                totals.get("grossPay", BigDecimal.class), totals.get("totalDeductions", BigDecimal.class),
                totals.get("totalEmployerContributions", BigDecimal.class), totals.get("netPay", BigDecimal.class),
                run.getFinalizedAt());
    }
}
