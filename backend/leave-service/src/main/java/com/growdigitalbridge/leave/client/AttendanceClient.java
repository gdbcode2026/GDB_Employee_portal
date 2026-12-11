package com.growdigitalbridge.leave.client;

import com.growdigitalbridge.leave.security.CurrentBearerToken;
import java.time.LocalDate;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Asks Attendance Service whether an employee already has APPROVED work from home on the days of a leave request.
 * The caller's own token is relayed (on-behalf-of). If Attendance cannot answer, the request is refused (fail-closed)
 * so that leave is never granted on days where work-from-home may already be approved.
 */
@Component
public class AttendanceClient {

    private static final Logger log = LoggerFactory.getLogger(AttendanceClient.class);

    private final RestClient restClient;

    public AttendanceClient(RestClient attendanceRestClient) {
        this.restClient = attendanceRestClient;
    }

    public WfhOverlap approvedWfhOverlap(UUID employeeRef, LocalDate from, LocalDate to) {
        String token = CurrentBearerToken.resolve();
        if (token == null) {
            return WfhOverlap.UNKNOWN;
        }
        try {
            Response response = restClient.get()
                    .uri("/api/v1/attendance/wfh-requests/approved-overlap?employeeId={employee}&from={from}&to={to}", employeeRef, from, to)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .body(Response.class);
            if (response == null) {
                return WfhOverlap.UNKNOWN;
            }
            return response.overlaps() ? new WfhOverlap(true, true, response.startDate(), response.endDate()) : WfhOverlap.NONE;
        } catch (RestClientException e) {
            log.warn("Could not check approved work from home for employee {}: {}", employeeRef, e.getMessage());
            return WfhOverlap.UNKNOWN;
        }
    }

    /** known=false means Attendance Service could not (or would not) answer. */
    public record WfhOverlap(boolean known, boolean overlaps, LocalDate startDate, LocalDate endDate) {
        public static final WfhOverlap UNKNOWN = new WfhOverlap(false, false, null, null);
        public static final WfhOverlap NONE = new WfhOverlap(true, false, null, null);
    }

    private record Response(boolean overlaps, LocalDate startDate, LocalDate endDate) { }
}
