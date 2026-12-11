package com.growdigitalbridge.payroll.service;

import com.growdigitalbridge.payroll.api.dto.PageResponse;
import com.growdigitalbridge.payroll.api.dto.PayrollCorrectionDtos;
import com.growdigitalbridge.payroll.domain.PayrollAttendanceCorrection;
import com.growdigitalbridge.payroll.domain.PayrollCorrectionRunFlag;
import com.growdigitalbridge.payroll.domain.PayrollPeriod;
import com.growdigitalbridge.payroll.domain.PayrollRun;
import com.growdigitalbridge.payroll.repository.PayrollAttendanceCorrectionRepository;
import com.growdigitalbridge.payroll.repository.PayrollCorrectionRunFlagRepository;
import com.growdigitalbridge.payroll.repository.PayrollPeriodRepository;
import com.growdigitalbridge.payroll.repository.PayrollRunRepository;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read-only view of received attendance corrections and the finalized runs they touch, for Finance. */
@Service
public class PayrollCorrectionService {

    private final PayrollAttendanceCorrectionRepository correctionRepository;
    private final PayrollCorrectionRunFlagRepository flagRepository;
    private final PayrollRunRepository runRepository;
    private final PayrollPeriodRepository periodRepository;

    public PayrollCorrectionService(PayrollAttendanceCorrectionRepository correctionRepository,
                                     PayrollCorrectionRunFlagRepository flagRepository, PayrollRunRepository runRepository,
                                     PayrollPeriodRepository periodRepository) {
        this.correctionRepository = correctionRepository;
        this.flagRepository = flagRepository;
        this.runRepository = runRepository;
        this.periodRepository = periodRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<PayrollCorrectionDtos.Response> list(boolean affectingFinalizedOnly, Pageable pageable) {
        Page<PayrollAttendanceCorrection> page = affectingFinalizedOnly
                ? correctionRepository.findAffectingFinalizedRuns(pageable)
                : correctionRepository.findAll(pageable);
        List<PayrollCorrectionRunFlag> flags = page.isEmpty() ? List.of()
                : flagRepository.findByCorrectionIdIn(page.map(PayrollAttendanceCorrection::getId).getContent());
        Map<UUID, PayrollRun> runs = runRepository.findAllById(flags.stream().map(PayrollCorrectionRunFlag::getRunId).distinct().toList())
                .stream().collect(Collectors.toMap(PayrollRun::getId, Function.identity()));
        Map<UUID, PayrollPeriod> periods = periodRepository.findAllById(runs.values().stream().map(PayrollRun::getPeriodId).distinct().toList())
                .stream().collect(Collectors.toMap(PayrollPeriod::getId, Function.identity()));
        Map<UUID, List<PayrollCorrectionDtos.AffectedRun>> affected = flags.stream().collect(Collectors.groupingBy(
                PayrollCorrectionRunFlag::getCorrectionId,
                Collectors.mapping(flag -> {
                    PayrollRun run = runs.get(flag.getRunId());
                    PayrollPeriod period = periods.get(run.getPeriodId());
                    return new PayrollCorrectionDtos.AffectedRun(run.getId(), run.getRunType(), period.getYear(), period.getMonth(), flag.getFlaggedAt());
                }, Collectors.toList())));
        return PageResponse.of(page.map(c -> new PayrollCorrectionDtos.Response(c.getId(), c.getCorrectionRef(), c.getAttendanceRef(),
                c.getEmployeeRef(), c.getWorkDate(), c.getOriginalCheckInAt(), c.getOriginalCheckOutAt(), c.getCorrectedCheckInAt(),
                c.getCorrectedCheckOutAt(), c.getApprovedBy(), c.getApprovedAt(), c.getReceivedAt(),
                affected.getOrDefault(c.getId(), List.of()))));
    }
}
