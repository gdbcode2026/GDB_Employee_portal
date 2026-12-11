package com.growdigitalbridge.payroll.messaging;

import com.growdigitalbridge.payroll.domain.PayrollAttendanceCorrection;
import com.growdigitalbridge.payroll.domain.PayrollCorrectionRunFlag;
import com.growdigitalbridge.payroll.domain.PayrollRun;
import com.growdigitalbridge.payroll.domain.ProcessedEvent;
import com.growdigitalbridge.payroll.repository.PayrollAttendanceCorrectionRepository;
import com.growdigitalbridge.payroll.repository.PayrollCorrectionRunFlagRepository;
import com.growdigitalbridge.payroll.repository.PayrollRunRepository;
import com.growdigitalbridge.payroll.repository.ProcessedEventRepository;
import com.growdigitalbridge.payroll.service.PayrollAuditLog;
import com.growdigitalbridge.platform.common.event.DomainEvent;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Consumes {@code attendance.correction-approved.v1}: records the correction once and flags every FINALIZED run that
 * covers the corrected day for that employee. It deliberately does nothing else - no run, line or payslip is changed
 * and nothing is recalculated; Finance decides whether to raise an adjustment run. Duplicate deliveries are no-ops,
 * by event id and by correction id.
 */
@Component
public class AttendanceCorrectionEventListener {

    private static final Logger log = LoggerFactory.getLogger(AttendanceCorrectionEventListener.class);

    private final ProcessedEventRepository processedEventRepository;
    private final PayrollAttendanceCorrectionRepository correctionRepository;
    private final PayrollCorrectionRunFlagRepository flagRepository;
    private final PayrollRunRepository runRepository;
    private final PayrollAuditLog auditLog;

    public AttendanceCorrectionEventListener(ProcessedEventRepository processedEventRepository,
                                              PayrollAttendanceCorrectionRepository correctionRepository,
                                              PayrollCorrectionRunFlagRepository flagRepository,
                                              PayrollRunRepository runRepository, PayrollAuditLog auditLog) {
        this.processedEventRepository = processedEventRepository;
        this.correctionRepository = correctionRepository;
        this.flagRepository = flagRepository;
        this.runRepository = runRepository;
        this.auditLog = auditLog;
    }

    @RabbitListener(queues = "payroll.attendance-correction-approved.v1")
    @Transactional
    public void onAttendanceCorrectionApproved(DomainEvent event) {
        if (processedEventRepository.existsById(event.eventId())) {
            log.debug("Ignoring already-processed event {} ({})", event.eventId(), event.eventType());
            return;
        }
        Map<String, Object> payload = event.payload();
        UUID correctionRef = UUID.fromString(String.valueOf(payload.get("correctionId")));
        Instant now = Instant.now();
        if (correctionRepository.existsByCorrectionRef(correctionRef)) {
            processedEventRepository.save(new ProcessedEvent(event.eventId(), now));
            return;
        }

        UUID employeeRef = UUID.fromString(String.valueOf(payload.get("employeeId")));
        LocalDate workDate = LocalDate.parse(String.valueOf(payload.get("workDate")));
        PayrollAttendanceCorrection correction = correctionRepository.save(new PayrollAttendanceCorrection(UUID.randomUUID(),
                correctionRef, event.eventId(), UUID.fromString(String.valueOf(payload.get("attendanceId"))), employeeRef, workDate,
                instant(payload, "originalCheckInAt"), instant(payload, "originalCheckOutAt"),
                instant(payload, "correctedCheckInAt"), instant(payload, "correctedCheckOutAt"),
                (String) payload.get("approvedBy"), instant(payload, "approvedAt"), now));

        List<PayrollRun> affected = runRepository.findFinalizedRunsCovering(employeeRef, workDate);
        affected.forEach(run -> flagRepository.save(new PayrollCorrectionRunFlag(UUID.randomUUID(), correction.getId(), run.getId(), now)));

        processedEventRepository.save(new ProcessedEvent(event.eventId(), now));
        auditLog.attendanceCorrectionReceived(correctionRef, employeeRef, affected.size(), correction.getApprovedBy(), event.correlationId());
    }

    private static Instant instant(Map<String, Object> payload, String key) {
        Object value = payload.get(key);
        return value == null ? null : Instant.parse(value.toString());
    }
}
