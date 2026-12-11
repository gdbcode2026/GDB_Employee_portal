package com.growdigitalbridge.attendance.client;

import com.growdigitalbridge.attendance.security.CurrentBearerToken;
import java.time.LocalDate;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Asks Leave Service whether an employee already has APPROVED leave on the days of a WFH request.
 * The caller's own token is relayed (on-behalf-of). Fails closed: if Leave cannot answer,
 * the WFH request is refused rather than risk double-booking.
 */
@Component
public class LeaveClient {

    private static final Logger log = LoggerFactory.getLogger(LeaveClient.class);

    private final RestClient restClient;

    public LeaveClient(RestClient leaveRestClient) {
        this.restClient = leaveRestClient;
    }

    public LeaveOverlap approvedLeaveOverlap(UUID employeeRef, LocalDate from, LocalDate to) {
        String token = CurrentBearerToken.resolve();
        if (token == null) {
            return LeaveOverlap.UNKNOWN;
        }
        try {
            Response response = restClient.get()
                    .uri("/api/v1/leave/requests/approved-overlap?employeeId={employee}&from={from}&to={to}", employeeRef, from, to)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .body(Response.class);
            if (response == null) {
                return LeaveOverlap.UNKNOWN;
            }
            return response.overlaps() ? new LeaveOverlap(true, true, response.startDate(), response.endDate()) : LeaveOverlap.NONE;
        } catch (RestClientException e) {
            log.warn("Could not check approved leave for employee {}: {}", employeeRef, e.getMessage());
            return LeaveOverlap.UNKNOWN;
        }
    }

    public record LeaveOverlap(boolean known, boolean overlaps, LocalDate startDate, LocalDate endDate) {
        public static final LeaveOverlap UNKNOWN = new LeaveOverlap(false, false, null, null);
        public static final LeaveOverlap NONE = new LeaveOverlap(true, false, null, null);
    }

    private record Response(boolean overlaps, LocalDate startDate, LocalDate endDate) { }
}
