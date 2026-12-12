package com.parcellocker.dpc.api;

import java.util.List;
import java.util.Map;

import com.parcellocker.dpc.reports.ReferenceReportService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Independent reference for DPC LR4 O4.3.
 * The existing /v1/ Bearer-token filter protects this endpoint.
 */
@RestController
@RequestMapping("/v1/reports/main")
public class ReferenceReportController {

    private final ReferenceReportService service;

    public ReferenceReportController(ReferenceReportService service) {
        this.service = service;
    }

    @GetMapping("/reference")
    public Map<String, List<ReferenceReportService.ReportRow>> reference() {
        return Map.of("items", service.calculate());
    }
}
