package com.growdigitalbridge.attendance.api;

import com.growdigitalbridge.attendance.api.dto.CorrectionDtos;
import com.growdigitalbridge.attendance.api.dto.PageResponse;
import com.growdigitalbridge.attendance.domain.CorrectionStatus;
import com.growdigitalbridge.attendance.security.CurrentActor;
import com.growdigitalbridge.attendance.security.CurrentCorrelation;
import com.growdigitalbridge.attendance.service.AttendanceCorrectionService;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/attendance/corrections")
class AttendanceCorrectionController {

    private final AttendanceCorrectionService service;

    AttendanceCorrectionController(AttendanceCorrectionService service) {
        this.service = service;
    }

    @GetMapping
    PageResponse<CorrectionDtos.Response> list(Authentication authentication,
                                                 @RequestParam(required = false) UUID employeeId,
                                                 @RequestParam(required = false) CorrectionStatus status,
                                                 @RequestParam(defaultValue = "0") int page,
                                                 @RequestParam(defaultValue = "20") int size,
                                                 @RequestParam(required = false) String sort) {
        return service.list(authentication, employeeId, status, PagingSupport.of(page, size, sort, "createdAt"));
    }

    @PostMapping
    ResponseEntity<CorrectionDtos.Response> create(Authentication authentication, @Valid @RequestBody CorrectionDtos.CreateRequest request) {
        CorrectionDtos.Response created = service.create(authentication, request, CurrentActor.resolve());
        return ResponseEntity.created(URI.create("/api/v1/attendance/corrections/" + created.id())).body(created);
    }

    @PostMapping("/{id}/decisions")
    CorrectionDtos.Response decide(@PathVariable UUID id, Authentication authentication,
                                    @Valid @RequestBody CorrectionDtos.DecisionRequest request) {
        return service.decide(id, authentication, request, CurrentActor.resolve(), CurrentCorrelation.resolve());
    }
}
