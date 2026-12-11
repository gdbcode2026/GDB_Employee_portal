package com.growdigitalbridge.payroll.api;

import com.growdigitalbridge.payroll.api.dto.PageResponse;
import com.growdigitalbridge.payroll.api.dto.PayrollCorrectionDtos;
import com.growdigitalbridge.payroll.service.PayrollCorrectionService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/payroll/attendance-corrections")
class PayrollCorrectionController {

    private final PayrollCorrectionService service;

    PayrollCorrectionController(PayrollCorrectionService service) {
        this.service = service;
    }

    @GetMapping
    PageResponse<PayrollCorrectionDtos.Response> list(@RequestParam(defaultValue = "false") boolean affectingFinalizedOnly,
                                                        @RequestParam(defaultValue = "0") int page,
                                                        @RequestParam(defaultValue = "20") int size,
                                                        @RequestParam(required = false) String sort) {
        return service.list(affectingFinalizedOnly, PagingSupport.of(page, size, sort, "receivedAt"));
    }
}
