package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.exception.ResourceNotFoundException;
import com.samruddhi.scheduler.repository.JobAttemptRepository;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.scheduler.OccurrenceKeyGenerator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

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
        when(runRepository.findById(1L)).thenReturn(Optional.of(r));
        when(runRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        JobRun out = ops.retryRun(1L, "tester");
        assertEquals(RunStatus.QUEUED, out.getStatus());
        assertNotNull(out.getNextAttemptAt());
    }

    @Test
    void retryRejectsRunningRun() {
        when(runRepository.findById(1L)).thenReturn(Optional.of(run(RunStatus.RUNNING, 1)));
        assertThrows(IllegalStateException.class, () -> ops.retryRun(1L, "t"));
    }

    @Test
    void retryRejectsExhaustedRun() {
        when(runRepository.findById(1L)).thenReturn(Optional.of(run(RunStatus.FAILED, 4)));
        assertThrows(IllegalStateException.class, () -> ops.retryRun(1L, "t"));
    }

    @Test
    void cancelQueuedStopsDurably() {
        JobRun r = run(RunStatus.QUEUED, 0);
        when(runRepository.findById(1L)).thenReturn(Optional.of(r));
        when(runRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        var canceled = ops.cancelRun(1L, "tester");
        assertEquals(RunStatus.CANCELLED, canceled.run().getStatus());
        assertFalse(canceled.sideEffectMayContinue());
    }

    @Test
    void cancelRunningRequestsCooperatively() {
        JobRun r = run(RunStatus.RUNNING, 1);
        when(runRepository.findById(1L)).thenReturn(Optional.of(r));
        when(runRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        var canceled = ops.cancelRun(1L, "tester");
        assertTrue(canceled.sideEffectMayContinue());
        assertTrue(canceled.run().getCancelRequested());
        assertEquals(RunStatus.RUNNING, canceled.run().getStatus());
    }

    @Test
    void cancelTerminalConflicts() {
        when(runRepository.findById(1L)).thenReturn(Optional.of(run(RunStatus.SUCCEEDED, 1)));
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
                () -> ops.searchRuns(null, null, null, null, null, 0, 500));
        assertThrows(IllegalArgumentException.class,
                () -> ops.searchRuns(null, null, null, null, null, -1, 20));
    }

    @Test
    void searchReturnsPage() {
        JobRun r = run(RunStatus.QUEUED, 0);
        when(runRepository.findAll(any(org.springframework.data.jpa.domain.Specification.class),
                any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(r)));
        when(attemptRepository.findByRunIdOrderByAttemptNumberAsc(1L)).thenReturn(List.of());
        var page = ops.searchRuns(RunStatus.QUEUED, null, null, null, null, 0, 20);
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
}
