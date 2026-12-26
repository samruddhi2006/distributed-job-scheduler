package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.entity.AttemptStatus;
import com.samruddhi.scheduler.entity.JobAttempt;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.metrics.SchedulerMetrics;
import com.samruddhi.scheduler.repository.JobAttemptRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.service.RetryPolicy;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LeaseReconcilerTest {

    @Mock JobRunRepository runRepository;
    @Mock JobAttemptRepository attemptRepository;
    @Mock SchedulerMetrics metrics;
    @Mock RetryPolicy retryPolicy;
    @Mock com.samruddhi.scheduler.repository.JobRepository jobRepository;

    LeaseReconciler reconciler;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        // No-op transaction manager: unit scope has no DataSource, and the
        // per-run boundary itself is covered by the PostgreSQL ITs.
        org.springframework.transaction.PlatformTransactionManager txm =
                new org.springframework.transaction.PlatformTransactionManager() {
                    @Override
                    public org.springframework.transaction.TransactionStatus getTransaction(
                            org.springframework.transaction.TransactionDefinition definition) {
                        return new org.springframework.transaction.support.SimpleTransactionStatus();
                    }
                    @Override
                    public void commit(org.springframework.transaction.TransactionStatus status) {}
                    @Override
                    public void rollback(org.springframework.transaction.TransactionStatus status) {}
                };
        reconciler = new LeaseReconciler(runRepository, attemptRepository, jobRepository,
                metrics, retryPolicy, txm, 50);
    }

    private void givenExpired(JobRun... runs) {
        when(runRepository.findByStatusAndLeaseExpiresAtBefore(eq(RunStatus.RUNNING), any(), any()))
                .thenReturn(new PageImpl<>(java.util.List.of(runs)));
        for (JobRun run : runs) {
            lenient().when(runRepository.findByIdForUpdate(run.getId())).thenReturn(java.util.Optional.of(run));
        }
        lenient().when(retryPolicy.getBaseDelaySeconds()).thenReturn(60L);
        lenient().when(retryPolicy.schedule(anyInt(), anyLong()))
                .thenReturn(new RetryPolicy.Schedule(15, LocalDateTime.now().plusSeconds(15)));
    }

    private JobRun expiredRun() {
        return JobRun.builder().id(1L).occurrenceKey("k").status(RunStatus.RUNNING)
                .attemptCount(1).maxAttempts(4)
                .leaseToken(UUID.randomUUID()).fencing(1L)
                .leaseExpiresAt(LocalDateTime.now().minusSeconds(10))
                .ownerWorker(Worker.builder().id(7L).workerName("w").build())
                .cancelRequested(false).build();
    }

    @Test
    void doesNothingWhenNothingExpired() {
        givenExpired();

        reconciler.reconcile();

        verify(attemptRepository, never()).save(any());
        verify(runRepository, never()).save(any());
        verify(metrics, never()).reconcilerRequeued();
    }

    @Test
    void recordsOrphanTimedOutRowAndRequeues() {
        JobRun run = expiredRun();
        UUID expiredToken = run.getLeaseToken();
        givenExpired(run);
        // No attempt row exists for the reserved slot: ambiguous outcome.
        when(attemptRepository.findByRunIdOrderByAttemptNumberAsc(1L)).thenReturn(List.of());

        reconciler.reconcile();

        ArgumentCaptor<JobAttempt> orphan = ArgumentCaptor.forClass(JobAttempt.class);
        verify(attemptRepository).save(orphan.capture());
        assertEquals(AttemptStatus.TIMED_OUT, orphan.getValue().getStatus());
        assertEquals(Integer.valueOf(1), orphan.getValue().getAttemptNumber());
        assertEquals(expiredToken, orphan.getValue().getLeaseToken());
        assertEquals(com.samruddhi.scheduler.entity.FailureCategory.LEASE_EXPIRED,
                orphan.getValue().getFailureCategory());
        assertEquals(com.samruddhi.scheduler.entity.RetryDecision.RETRY,
                orphan.getValue().getRetryDecision());
        assertEquals(Boolean.TRUE, orphan.getValue().getLeaseExpired());
        assertEquals("LEASE_EXPIRED", orphan.getValue().getErrorCode());
        assertEquals(Long.valueOf(15), orphan.getValue().getRetryDelaySeconds());
        assertNotNull(orphan.getValue().getNextRetryAt());
        verify(metrics).attemptTimedOut();
        verify(metrics).failureClassified(
                com.samruddhi.scheduler.entity.FailureCategory.LEASE_EXPIRED);
        ArgumentCaptor<JobRun> saved = ArgumentCaptor.forClass(JobRun.class);
        verify(runRepository).save(saved.capture());
        assertEquals(RunStatus.QUEUED, saved.getValue().getStatus());
        assertNull(saved.getValue().getLeaseToken());
        assertNotNull(saved.getValue().getNextAttemptAt());
        assertNull(saved.getValue().getDeadLetteredAt());
        verify(metrics).reconcilerRequeued();
        verify(metrics).retryScheduled();
    }

    @Test
    void marksStaleInFlightAttemptTimedOut() {
        JobRun run = expiredRun();
        JobAttempt inFlight = JobAttempt.builder().id(9L).attemptNumber(1)
                .status(AttemptStatus.RUNNING).leaseToken(run.getLeaseToken())
                .startedAt(LocalDateTime.now().minusMinutes(2)).build();
        givenExpired(run);
        when(attemptRepository.findByRunIdOrderByAttemptNumberAsc(1L)).thenReturn(List.of(inFlight));

        reconciler.reconcile();

        // Slot already recorded: the existing row transitions, no duplicate row.
        verify(attemptRepository).save(inFlight);
        assertEquals(AttemptStatus.TIMED_OUT, inFlight.getStatus());
        assertNotNull(inFlight.getEndedAt());
        assertNotNull(inFlight.getError());
        assertEquals(com.samruddhi.scheduler.entity.FailureCategory.LEASE_EXPIRED,
                inFlight.getFailureCategory());
        assertEquals(com.samruddhi.scheduler.entity.RetryDecision.RETRY,
                inFlight.getRetryDecision());
        assertEquals(Boolean.TRUE, inFlight.getLeaseExpired());
    }

    @Test
    void cancelRequestedRunConvergesToCancelledWithoutRequeue() {
        JobRun run = expiredRun();
        run.setCancelRequested(true);
        givenExpired(run);

        reconciler.reconcile();

        verify(attemptRepository, never()).save(any());
        ArgumentCaptor<JobRun> saved = ArgumentCaptor.forClass(JobRun.class);
        verify(runRepository).save(saved.capture());
        assertEquals(RunStatus.CANCELLED, saved.getValue().getStatus());
        assertNull(saved.getValue().getNextAttemptAt());
        assertNull(saved.getValue().getLeaseToken());
        verify(metrics, never()).reconcilerRequeued();
    }

    @Test
    void exhaustedRunFailsInsteadOfRequeueingForever() {
        JobRun run = expiredRun();
        run.setAttemptCount(4);
        run.setMaxAttempts(4);
        givenExpired(run);
        when(attemptRepository.findByRunIdOrderByAttemptNumberAsc(1L)).thenReturn(List.of());

        reconciler.reconcile();

        ArgumentCaptor<JobRun> saved = ArgumentCaptor.forClass(JobRun.class);
        verify(runRepository).save(saved.capture());
        assertEquals(RunStatus.EXHAUSTED, saved.getValue().getStatus());
        assertNotNull(saved.getValue().getExhaustedAt());
        assertNotNull(saved.getValue().getDeadLetteredAt());
        assertEquals(com.samruddhi.scheduler.entity.FailureCategory.LEASE_EXPIRED,
                saved.getValue().getFailureCategory());
        assertNull(saved.getValue().getNextAttemptAt());
        verify(metrics).deadLettered(
                com.samruddhi.scheduler.entity.FailureCategory.LEASE_EXPIRED, true);
        verify(metrics, never()).reconcilerRequeued();
    }

    @Test
    void timingFieldsSetOnReconciledRun() {
        JobRun run = expiredRun();
        run.setAttemptCount(1);
        run.setStatus(RunStatus.RUNNING);
        run.setStartedAt(LocalDateTime.now().minusMinutes(1));
        givenExpired(run);
        JobAttempt inFlight = JobAttempt.builder().id(9L).attemptNumber(1)
                .status(AttemptStatus.RUNNING)
                .startedAt(LocalDateTime.now().minusMinutes(1))
                .build();
        when(attemptRepository.findByRunIdOrderByAttemptNumberAsc(1L)).thenReturn(List.of(inFlight));

        reconciler.reconcile();

        ArgumentCaptor<JobRun> saved = ArgumentCaptor.forClass(JobRun.class);
        verify(runRepository).save(saved.capture());
        JobRun captured = saved.getValue();
        // Reconciler transitions the run status and attempts
        // Lifecycle: run status should be updated to reflect resolution
        assertTrue(captured.getStatus() == RunStatus.EXHAUSTED || captured.getStatus() == RunStatus.QUEUED,
                "run status should be updated by reconciler");
        // startedAt should be preserved from the original attempt
        assertNotNull(captured.getStartedAt(), "startedAt should be preserved");
    }

    @Test
    void failuresDoNotAbortTheLoop() {
        JobRun bad = expiredRun();
        JobRun good = expiredRun();
        good.setId(2L);
        givenExpired(bad, good);
        when(attemptRepository.findByRunIdOrderByAttemptNumberAsc(1L))
                .thenThrow(new RuntimeException("db down for run 1"));
        when(attemptRepository.findByRunIdOrderByAttemptNumberAsc(2L)).thenReturn(List.of());

        // Per-run containment: nothing propagates and the healthy run is
        // still recovered in the same tick.
        assertDoesNotThrow(() -> reconciler.reconcile());
        ArgumentCaptor<JobRun> saved = ArgumentCaptor.forClass(JobRun.class);
        verify(runRepository, atLeastOnce()).save(saved.capture());
        assertTrue(saved.getAllValues().stream().anyMatch(r -> r.getId() == 2L && r.getStatus() == RunStatus.QUEUED));
    }
}
