package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.ApiResponse;
import com.samruddhi.scheduler.dto.AuditEventResponse;
import com.samruddhi.scheduler.dto.PaginatedResponse;
import com.samruddhi.scheduler.service.AuditService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

@RestController
@RequestMapping("/audit")
public class AuditController {

    private final AuditService auditService;

    public AuditController(AuditService auditService) {
        this.auditService = auditService;
    }

    /**
     * Durable audit trail (newest first, server-paginated). Filters are exact
     * matches; {@code from}/{@code to} compare against creation time with the
     * same UTC normalization as /runs.
     */
    @GetMapping
    public ResponseEntity<ApiResponse<PaginatedResponse<AuditEventResponse>>> search(
            @RequestParam(required = false) String actor,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) String resourceId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        var result = auditService.search(actor, action, resourceType, resourceId,
                from == null ? null : from.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime(),
                to == null ? null : to.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime(), page, size);
        return ResponseEntity.ok(ApiResponse.<PaginatedResponse<AuditEventResponse>>builder()
                .success(true).message("Audit events fetched successfully")
                .data(result).timestamp(LocalDateTime.now()).build());
    }
}
