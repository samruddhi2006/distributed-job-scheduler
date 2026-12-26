package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.exception.ResourceNotFoundException;
import com.samruddhi.scheduler.metrics.SchedulerMetrics;
import com.samruddhi.scheduler.repository.JobAttemptRepository;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.scheduler.OccurrenceKeyGenerator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RunOpsServiceTest {

    @Mock JobRepository jobRepository;
    @Mock JobRunRepository runRepository;
    @Mock JobAttemptRepository attemptRepository;
    @Mock OccurrenceKeyGenerator keys;
    @Mock AuditService audit;
    @Mock SchedulerMetrics metrics;
    @Mock JdbcTemplate jdbcTemplate;
    @Spy FailureClassifier failureClassifier = new FailureClassifier();

    @InjectMocks RunOpsService ops;

    private Job job(JobStatus status) {
        return Job.builder().id(9L).name("j").type(JobType.API)
                .scheduleExpression("0 * * * * *").status(status)
                .maxRetries(3).payloadVersion(1).build();
    }

    private JobRun run(RunStatus status, int attempts) {
        JobRun r = JobRun.builder().id(1L).occurrenceKey("manual:x")
                .status(status).attemptCount(attempts).maxAttempts(4)
                .createdAt(LocalDateTime.now()).build();
        r.setJob(job(JobStatus.ACTIVE));
        return r;
    }

    @Test
    void triggerCreatesQueuedRun() {
        when(jobRepository.findById(9L)).thenReturn(Optional.of(job(JobStatus.ACTIVE)));
        when(keys.manualKey()).thenReturn("manual:test-uuid");
        when(runRepository.saveAndFlush(any())).thenAnswer(i -> {
            JobRun r = i.getArgument(0);
            r.setId(1L);
            return r;
        });
        var result = ops.triggerManual(9L, null, null, "tester");
        assertTrue(result.created());
        assertEquals(RunStatus.QUEUED, result.run().getStatus());
        assertEquals("manual:test-uuid", result.run().getOccurrenceKey());
        verify(audit).audit(eq("tester"), eq("run.trigger"), eq("run"), eq(1L), anyString());
    }

    @Test
    void triggerReusesIdempotentKey() {
        when(jobRepository.findById(9L)).thenReturn(Optional.of(job(JobStatus.ACTIVE)));
        JobRun existing = run(RunStatus.QUEUED, 0);
        when(runRepository.findByIdempotencyKey("key-1")).thenReturn(Optional.of(existing));
        var result = ops.triggerManual(9L, null, "key-1", "tester");
        assertFalse(result.created());
        assertEquals(1L, result.run().getId());
        verify(runRepository, never()).saveAndFlush(any());
    }

    @Test
    void triggerRejectsInactiveJob() {
        when(jobRepository.findById(9L)).thenReturn(Optional.of(job(JobStatus.PAUSED)));
        assertThrows(IllegalArgumentException.class, () -> ops.triggerManual(9L, null, null, "t"));
    }

    @Test
    void triggerUnknownJob404() {
        when(jobRepository.findById(9L)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> ops.triggerManual(9L, null, null, "t"));
    }

    @Test
    void retryRequeuesFailedRun() {
        JobRun r = run(RunStatus.FAILED, 2);
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(r));
        when(runRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        JobRun out = ops.retryRun(1L, "tester");
        assertEquals(RunStatus.QUEUED, out.getStatus());
        assertNotNull(out.getNextAttemptAt());
    }

    @Test
    void retryRejectsRunningRun() {
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(run(RunStatus.RUNNING, 1)));
        assertThrows(IllegalStateException.class, () -> ops.retryRun(1L, "t"));
    }

    @Test
    void retryRejectsExhaustedRun() {
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(run(RunStatus.FAILED, 4)));
        assertThrows(IllegalStateException.class, () -> ops.retryRun(1L, "t"));
    }

    @Test
    void cancelQueuedStopsDurably() {
        JobRun r = run(RunStatus.QUEUED, 0);
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(r));
        when(runRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        var canceled = ops.cancelRun(1L, "tester");
        assertEquals(RunStatus.CANCELLED, canceled.run().getStatus());
        assertFalse(canceled.sideEffectMayContinue());
    }

    @Test
    void cancelRunningRequestsCooperatively() {
        JobRun r = run(RunStatus.RUNNING, 1);
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(r));
        when(runRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        var canceled = ops.cancelRun(1L, "tester");
        assertTrue(canceled.sideEffectMayContinue());
        assertTrue(canceled.run().getCancelRequested());
        assertEquals(RunStatus.RUNNING, canceled.run().getStatus());
    }

    @Test
    void cancelTerminalConflicts() {
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(run(RunStatus.SUCCEEDED, 1)));
        assertThrows(IllegalStateException.class, () -> ops.cancelRun(1L, "t"));
    }

    @Test
    void rerunCreatesNewRunLeavingSourceUntouched() {
        JobRun source = run(RunStatus.FAILED, 2);
        source.setRunPayload("{\"url\":\"http://x\"}");
        when(runRepository.findById(1L)).thenReturn(Optional.of(source));
        when(jobRepository.findById(9L)).thenReturn(Optional.of(job(JobStatus.ACTIVE)));
        when(runRepository.saveAndFlush(any())).thenAnswer(i -> {
            JobRun r = i.getArgument(0);
            r.setId(2L);
            return r;
        });
        var result = ops.rerun(1L, null, "tester");
        assertTrue(result.created());
        assertEquals(2L, result.run().getId());
        assertEquals("{\"url\":\"http://x\"}", result.run().getRunPayload());
        assertEquals(RunStatus.FAILED, source.getStatus());
        verify(runRepository, never()).save(any());
    }

    @Test
    void rerunUnknownSource404() {
        when(runRepository.findById(1L)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> ops.rerun(1L, null, "t"));
    }

    @Test
    void toResponseComputesDurationAndFailureReason() {
        JobRun r = run(RunStatus.FAILED, 2);
        var a1 = com.samruddhi.scheduler.entity.JobAttempt.builder().attemptNumber(1)
                .status(com.samruddhi.scheduler.entity.AttemptStatus.SUCCEEDED)
                .startedAt(LocalDateTime.now().minusSeconds(90)).endedAt(LocalDateTime.now().minusSeconds(80)).build();
        var a2 = com.samruddhi.scheduler.entity.JobAttempt.builder().attemptNumber(2)
                .status(com.samruddhi.scheduler.entity.AttemptStatus.FAILED).error("boom")
                .startedAt(LocalDateTime.now().minusSeconds(10)).endedAt(LocalDateTime.now()).build();
        when(attemptRepository.findByRunIdOrderByAttemptNumberAsc(1L)).thenReturn(List.of(a1, a2));
        var response = ops.toResponse(r);
        assertEquals("boom", response.getFailureReason());
        assertNotNull(response.getDurationMs());
        assertTrue(response.getDurationMs() >= 80000 && response.getDurationMs() <= 120000);
    }

    @Test
    void toResponseNullDurationWithoutAttempts() {
        JobRun r = run(RunStatus.QUEUED, 0);
        when(attemptRepository.findByRunIdOrderByAttemptNumberAsc(1L)).thenReturn(List.of());
        var response = ops.toResponse(r);
        assertNull(response.getDurationMs());
        assertNull(response.getFailureReason());
    }

    @Test
    void searchValidatesPageSize() {
        assertThrows(IllegalArgumentException.class,
                () -> ops.searchRuns(null, null, null, null, null, null, 0, 500));
        assertThrows(IllegalArgumentException.class,
                () -> ops.searchRuns(null, null, null, null, null, null, -1, 20));
    }

    @Test
    void searchReturnsPage() {
        JobRun r = run(RunStatus.QUEUED, 0);
        when(runRepository.findAll(any(org.springframework.data.jpa.domain.Specification.class),
                any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(r)));
        when(attemptRepository.findByRunIdOrderByAttemptNumberAsc(1L)).thenReturn(List.of());
        var page = ops.searchRuns(RunStatus.QUEUED, null, null, null, null, null, 0, 20);
        assertEquals(1, page.getTotalElements());
        assertEquals(1, page.getItems().size());
    }

    @Test
    void attemptSearchReturnsPage() {
        com.samruddhi.scheduler.entity.JobAttempt a =
                com.samruddhi.scheduler.entity.JobAttempt.builder().id(5L).attemptNumber(1)
                        .status(com.samruddhi.scheduler.entity.AttemptStatus.SUCCEEDED).build();
        when(attemptRepository.findAll(any(org.springframework.data.jpa.domain.Specification.class),
                any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(a)));
        var page = ops.searchAttempts(null, null, null, null, null, 0, 20);
        assertEquals(1, page.getTotalElements());
        assertEquals(Long.valueOf(5L), page.getItems().get(0).getId());
    }

    @Test
    void overrideExhaustedRequiresAdmin() {
        assertThrows(AccessDeniedException.class,
                () -> ops.retryRun(1L, "operator", false, true, "please"));
        verify(runRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void exhaustedRunRequiresOverride() {
        JobRun r = run(RunStatus.EXHAUSTED, 2);
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(r));
        assertThrows(IllegalStateException.class,
                () -> ops.retryRun(1L, "operator", false, false, null));
        verify(runRepository, never()).save(any());
    }

    @Test
    void adminOverrideExtendsBudgetAndSanitizesReason() {
        JobRun r = run(RunStatus.EXHAUSTED, 4);
        r.setMaxAttempts(4);
        r.setDeadLetteredAt(LocalDateTime.now());
        r.setFailureCategory(com.samruddhi.scheduler.entity.FailureCategory.UNKNOWN);
        r.setDeadLetterReason("boom");
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(r));
        when(runRepository.save(any())).thenAnswer(i -> i.getArgument(0));

        JobRun out = ops.retryRun(1L, "admin", true, true,
                "Fixed config token=super-secret");

        assertEquals(RunStatus.QUEUED, out.getStatus());
        assertEquals(Integer.valueOf(5), out.getMaxAttempts());
        assertNull(out.getDeadLetteredAt());
        assertNull(out.getDeadLetterReason());
        assertNull(out.getFailureCategory());
        assertNull(out.getExhaustedAt());
        assertNotNull(out.getNextAttemptAt());
        verify(metrics).manualRetry(true);
        org.mockito.ArgumentCaptor<String> detail = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(audit).audit(eq("admin"), eq("run.retry"), eq("run"), eq(1L), detail.capture());
        assertTrue(detail.getValue().contains("overrideExhausted=true"));
        assertTrue(detail.getValue().contains("attempts=4/5"));
        assertTrue(detail.getValue().contains("extended=true"));
        assertFalse(detail.getValue().contains("super-secret"));
        assertTrue(detail.getValue().contains("[REDACTED]"));
    }

    @Test
    void rerunRejectsRunningSource() {
        JobRun live = run(RunStatus.RUNNING, 1);
        when(runRepository.findById(1L)).thenReturn(Optional.of(live));
        assertThrows(IllegalStateException.class, () -> ops.rerun(1L, null, "t"));
        verify(metrics, never()).manualRerun();
    }

    @Test
    void searchRejectsUnsupportedSortField() {
        assertThrows(IllegalArgumentException.class, () -> ops.searchRuns(
                null, null, null, null, null, null, null, null, null,
                "severity;drop table", "asc", 0, 20));
        verify(runRepository, never()).findAll(
                any(org.springframework.data.jpa.domain.Specification.class), any(Pageable.class));
    }

    @Test
    void searchRunsExtendedBatchLoadsAttemptsSingleQuery() {
        JobRun r1 = run(RunStatus.QUEUED, 2);
        r1.setOccurrenceKey("manual:job1");
        JobRun r2 = run(RunStatus.FAILED, 1);
        r2.setOccurrenceKey("scheduled:job2");
        when(runRepository.findAll(any(org.springframework.data.jpa.domain.Specification.class),
                any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(r1, r2)));
        when(attemptRepository.findByRunIdInOrderByRunIdAscAttemptNumberAsc(
                org.mockito.ArgumentMatchers.anyList()))
                .thenReturn(List.of(
                        com.samruddhi.scheduler.entity.JobAttempt.builder()
                                .id(1L).attemptNumber(1).status(com.samruddhi.scheduler.entity.AttemptStatus.SUCCEEDED)
                                .startedAt(LocalDateTime.now().minusSeconds(30)).endedAt(LocalDateTime.now().minusSeconds(20))
                                .run(r1)
                                .build(),
                        com.samruddhi.scheduler.entity.JobAttempt.builder()
                                .id(2L).attemptNumber(1).status(com.samruddhi.scheduler.entity.AttemptStatus.FAILED)
                                .startedAt(LocalDateTime.now().minusSeconds(10)).endedAt(LocalDateTime.now())
                                .run(r2)
                                .build()));
        var page = ops.searchRunsExtended(
                null, null, null, null, null, null, "job", "MANUAL", "NEVER_RETRIED",
                null, "createdAt", "asc", null, false, 0, 20);
        assertEquals(2, page.getTotalElements());
        assertEquals(2, page.getItems().size());
        verify(attemptRepository).findByRunIdInOrderByRunIdAscAttemptNumberAsc(
                org.mockito.ArgumentMatchers.anyList());
    }

    @Test
    void failureSummaryAggregatesBoundedDiagnostics() {
        when(attemptRepository.countByStatus(com.samruddhi.scheduler.entity.AttemptStatus.FAILED))
                .thenReturn(3L);
        when(attemptRepository.countByStatus(com.samruddhi.scheduler.entity.AttemptStatus.TIMED_OUT))
                .thenReturn(2L);
        when(attemptRepository.countByRetryDecision(
                com.samruddhi.scheduler.entity.RetryDecision.RETRY)).thenReturn(4L);
        when(attemptRepository.countByRetryDecision(
                com.samruddhi.scheduler.entity.RetryDecision.NO_RETRY)).thenReturn(1L);
        when(attemptRepository.countByRetryDecision(
                com.samruddhi.scheduler.entity.RetryDecision.EXHAUSTED)).thenReturn(2L);
        when(attemptRepository.countByLeaseExpiredTrue()).thenReturn(2L);
        when(runRepository.countByDeadLetteredAtIsNotNull()).thenReturn(5L);
        when(runRepository.countByStatus(RunStatus.FAILED)).thenReturn(1L);
        when(runRepository.countByStatus(RunStatus.EXHAUSTED)).thenReturn(4L);
        when(runRepository.countByStatusAndAttemptCountGreaterThan(RunStatus.QUEUED, 0))
                .thenReturn(6L);
        when(attemptRepository.countGroupedByFailureCategory()).thenReturn(List.<Object[]>of(
                new Object[]{com.samruddhi.scheduler.entity.FailureCategory.UNKNOWN, 2L},
                new Object[]{null, 1L},
                new Object[]{com.samruddhi.scheduler.entity.FailureCategory.TIMEOUT, 2L}));
        when(runRepository.countDeadLettersByFailureCategory()).thenReturn(List.<Object[]>of(
                new Object[]{com.samruddhi.scheduler.entity.FailureCategory.UNKNOWN, 5L}));

        var summary = ops.failureSummary();

        assertEquals(5L, summary.getTotalAttemptFailures());
        assertEquals(4L, summary.getRetriesScheduled());
        assertEquals(1L, summary.getNoRetryFailures());
        assertEquals(2L, summary.getExhaustedFailures());
        assertEquals(5L, summary.getDeadLetteredRuns());
        assertEquals(6L, summary.getRetryingRuns());
        assertEquals(2L, summary.getFailuresByCategory().size());
        var unknown = summary.getFailuresByCategory().stream()
                .filter(c -> c.getCategory()
                        == com.samruddhi.scheduler.entity.FailureCategory.UNKNOWN)
                .findFirst().orElseThrow();
        assertEquals(3L, unknown.getCount());
        assertNotNull(summary.getGeneratedAt());
    }

    @Test
    void attemptSearchMapsDiagnostics() {
        var attempt = com.samruddhi.scheduler.entity.JobAttempt.builder().id(5L).attemptNumber(2)
                .status(com.samruddhi.scheduler.entity.AttemptStatus.TIMED_OUT)
                .failureCategory(com.samruddhi.scheduler.entity.FailureCategory.LEASE_EXPIRED)
                .retryDecision(com.samruddhi.scheduler.entity.RetryDecision.EXHAUSTED)
                .leaseExpired(true).errorCode("LEASE_EXPIRED").build();
        when(attemptRepository.findAll(any(org.springframework.data.jpa.domain.Specification.class),
                any(Pageable.class))).thenReturn(new PageImpl<>(List.of(attempt)));

        var page = ops.searchAttempts(null, null, null, null, null,
                com.samruddhi.scheduler.entity.FailureCategory.LEASE_EXPIRED, true, 0, 20);

        var item = page.getItems().get(0);
        assertEquals(com.samruddhi.scheduler.entity.FailureCategory.LEASE_EXPIRED,
                item.getFailureCategory());
        assertEquals(com.samruddhi.scheduler.entity.RetryDecision.EXHAUSTED,
                item.getRetryDecision());
        assertEquals(Boolean.TRUE, item.getLeaseExpired());
        assertEquals("LEASE_EXPIRED", item.getErrorCode());
    }
}
