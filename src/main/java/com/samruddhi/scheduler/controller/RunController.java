package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.ApiResponse;
import com.samruddhi.scheduler.dto.CancelRunResponse;
import com.samruddhi.scheduler.dto.FailureSummaryResponse;
import com.samruddhi.scheduler.dto.JobAttemptResponse;
import com.samruddhi.scheduler.dto.JobAttemptSummary;
import com.samruddhi.scheduler.dto.JobRunResponse;
import com.samruddhi.scheduler.dto.PaginatedResponse;
import com.samruddhi.scheduler.dto.RetryRunRequest;
import com.samruddhi.scheduler.entity.AttemptStatus;
import com.samruddhi.scheduler.dto.TriggerJobRequest;
import com.samruddhi.scheduler.entity.FailureCategory;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.PublicStatus;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.service.RunOpsService;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

@RestController
@RequestMapping("/runs")
public class RunController {

    private final RunOpsService runOpsService;

    public RunController(RunOpsService runOpsService) {
        this.runOpsService = runOpsService;
    }

    /**
     * Manually triggers a run outside the cron schedule. Repeat calls with the
     * same {@code Idempotency-Key} return the original run (200) instead of a
     * duplicate (201).
     */
    @PostMapping("/jobs/{jobId}/execute")
    public ResponseEntity<ApiResponse<JobRunResponse>> trigger(
            @PathVariable Long jobId,
            @Valid @RequestBody(required = false) TriggerJobRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            Authentication authentication) {
        var triggered = runOpsService.triggerManual(jobId,
                request == null ? null : request.getPayloadOverride(),
                idempotencyKey, actor(authentication));
        var body = ApiResponse.<JobRunResponse>builder()
                .success(true)
                .message(triggered.created() ? "Run triggered successfully" : "Run already exists for idempotency key")
                .data(runOpsService.toResponse(triggered.run()))
                .timestamp(LocalDateTime.now())
                .build();
        return ResponseEntity.status(triggered.created() ? HttpStatus.CREATED : HttpStatus.OK).body(body);
    }

    /**
     * Requeues a FAILED/EXHAUSTED/CANCELLED run (same identity, new attempt).
     * Retrying an exhausted budget requires ADMIN plus
     * {@code overrideExhausted=true}; the optional reason is audited.
     */
    @PostMapping("/{id}/retry")
    public ResponseEntity<ApiResponse<JobRunResponse>> retry(
            @PathVariable Long id,
            @RequestBody(required = false) RetryRunRequest request,
            Authentication authentication) {
        boolean overrideExhausted = request != null && Boolean.TRUE.equals(request.getOverrideExhausted());
        String reason = request == null ? null : request.getReason();
        JobRun run = runOpsService.retryRun(id, actor(authentication),
                isAdmin(authentication), overrideExhausted, reason);
        return ResponseEntity.ok(ApiResponse.<JobRunResponse>builder()
                .success(true)
                .message(overrideExhausted ? "Run requeued with exhausted-budget override"
                        : "Run requeued successfully")
                .data(runOpsService.toResponse(run)).timestamp(LocalDateTime.now()).build());
    }

    /**
     * Reruns a job as a brand-new manual run (new identity), carrying over the
     * source run's payload override. The source run is never modified — use
     * {@code retry} to continue the same logical run.
     */
    @PostMapping("/{id}/rerun")
    public ResponseEntity<ApiResponse<JobRunResponse>> rerun(
            @PathVariable Long id,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            Authentication authentication) {
        var triggered = runOpsService.rerun(id, idempotencyKey, actor(authentication));
        return ResponseEntity.status(triggered.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(ApiResponse.<JobRunResponse>builder()
                        .success(true)
                        .message(triggered.created() ? "Run rerun successfully" : "Run already exists for idempotency key")
                        .data(runOpsService.toResponse(triggered.run()))
                        .timestamp(LocalDateTime.now()).build());
    }

    /**
     * Cancels a run. QUEUED runs stop durably; RUNNING runs are marked
     * cancel-requested — {@code sideEffectMayContinue=true} honestly reports
     * that an in-flight external effect may still complete.
     */
    @PostMapping("/{id}/cancel")
    public ResponseEntity<ApiResponse<CancelRunResponse>> cancel(
            @PathVariable Long id, Authentication authentication) {
        var canceled = runOpsService.cancelRun(id, actor(authentication));
        var payload = CancelRunResponse.builder()
                .run(runOpsService.toResponse(canceled.run()))
                .sideEffectMayContinue(canceled.sideEffectMayContinue())
                .build();
        return ResponseEntity.ok(ApiResponse.<CancelRunResponse>builder()
                .success(true).message(canceled.sideEffectMayContinue()
                        ? "Cancel requested; in-flight side effects may still complete"
                        : "Run cancelled successfully")
                .data(payload).timestamp(LocalDateTime.now()).build());
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<JobRunResponse>> getRun(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.<JobRunResponse>builder()
                .success(true).message("Run fetched successfully")
                .data(runOpsService.toResponse(runOpsService.getRun(id)))
                .timestamp(LocalDateTime.now()).build());
    }

    /**
     * Global attempt history (server-paginated). Time range filters completion
     * time; in-flight attempts always match.
     */
    @GetMapping("/attempts")
    public ResponseEntity<ApiResponse<PaginatedResponse<JobAttemptSummary>>> searchAttempts(
            @RequestParam(required = false) AttemptStatus status,
            @RequestParam(required = false) Long jobId,
            @RequestParam(required = false) Long workerId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            @RequestParam(required = false) FailureCategory failureCategory,
            @RequestParam(required = false) Boolean leaseExpired,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        var result = runOpsService.searchAttempts(status, jobId, workerId,
                from == null ? null : from.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime(),
                to == null ? null : to.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime(),
                failureCategory, leaseExpired, page, size);
        return ResponseEntity.ok(ApiResponse.<PaginatedResponse<JobAttemptSummary>>builder()
                .success(true).message("Attempts fetched successfully")
                .data(result).timestamp(LocalDateTime.now()).build());
    }

    @GetMapping("/{id}/attempts")
    public ResponseEntity<ApiResponse<List<JobAttemptResponse>>> listAttempts(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.<List<JobAttemptResponse>>builder()
                .success(true).message("Attempts fetched successfully")
                .data(runOpsService.listAttempts(id)).timestamp(LocalDateTime.now()).build());
    }

    @GetMapping
    public ResponseEntity<ApiResponse<PaginatedResponse<JobRunResponse>>> search(
            @RequestParam(required = false) RunStatus status,
            @RequestParam(required = false) PublicStatus publicStatus,
            @RequestParam(required = false) Long jobId,
            @RequestParam(required = false) Long workerId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            @RequestParam(required = false) FailureCategory failureCategory,
            @RequestParam(required = false) Boolean deadLettered,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String direction,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        // Normalize offsets to UTC instead of silently treating the wall time
        // as local: ?from=10:00+05:30 must query 04:30Z, not 10:00 local.
        var result = runOpsService.searchRuns(status, publicStatus, jobId, workerId,
                from == null ? null : from.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime(),
                to == null ? null : to.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime(),
                failureCategory, deadLettered, search, sort, direction, page, size);
        return ResponseEntity.ok(ApiResponse.<PaginatedResponse<JobRunResponse>>builder()
                .success(true).message("Runs fetched successfully")
                .data(result).timestamp(LocalDateTime.now()).build());
    }

    /** Dead-letter listing ordered by when runs became dead letters. */
    @GetMapping("/dead-letters")
    public ResponseEntity<ApiResponse<PaginatedResponse<JobRunResponse>>> deadLetters(
            @RequestParam(required = false) FailureCategory failureCategory,
            @RequestParam(required = false) Long jobId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        var result = runOpsService.listDeadLetters(failureCategory, jobId, page, size);
        return ResponseEntity.ok(ApiResponse.<PaginatedResponse<JobRunResponse>>builder()
                .success(true).message("Dead-letter runs fetched successfully")
                .data(result).timestamp(LocalDateTime.now()).build());
    }

    @GetMapping("/failures/summary")
    public ResponseEntity<ApiResponse<FailureSummaryResponse>> failureSummary() {
        return ResponseEntity.ok(ApiResponse.<FailureSummaryResponse>builder()
                .success(true).message("Failure summary fetched successfully")
                .data(runOpsService.failureSummary())
                .timestamp(LocalDateTime.now()).build());
    }

    private static boolean isAdmin(Authentication authentication) {
        if (authentication == null) return false;
        return authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()) || "ADMIN".equals(a.getAuthority()));
    }

    private String actor(Authentication authentication) {
        return authentication == null ? "system" : authentication.getName();
    }
}
