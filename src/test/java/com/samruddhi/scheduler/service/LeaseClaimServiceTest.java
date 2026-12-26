package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.entity.WorkerLiveness;
import com.samruddhi.scheduler.entity.WorkerStatus;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.repository.JobAttemptRepository;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.repository.WorkerRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LeaseClaimServiceTest {

    @Mock
    JobRunRepository runRepository;

    @Mock
    JobAttemptRepository attemptRepository;

    @Mock
    com.samruddhi.scheduler.metrics.SchedulerMetrics metrics;

    @Mock
    JobRepository jobRepository;

    @Mock
    WorkerRepository workerRepository;

    @InjectMocks
    LeaseClaimService claimService;

    private Job job() {
        return Job.builder().id(9L).type(JobType.API).build();
    }

    private Worker assignableWorker() {
        return Worker.builder().id(7L).workerName("w").host("h").port(8081)
                .status(WorkerStatus.ACTIVE).enabled(true).draining(false)
                .liveness(WorkerLiveness.ONLINE).maxConcurrency(2).build();
    }

    private JobRun run(RunStatus status, LocalDateTime nextAttempt) {
        return JobRun.builder().id(1L).status(status).attemptCount(0)
                .maxAttempts(3).nextAttemptAt(nextAttempt).fencing(0L).build();
    }

    @Test
    void claimsQueuedDueRun() {
        when(runRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(run(RunStatus.QUEUED, LocalDateTime.now().minusSeconds(1))));
        Worker w = Worker.builder().id(7L).workerName("w").build();
        var claim = claimService.claimDueRun(1L, w);
        assertTrue(claim.isPresent());
        assertEquals(1, claim.get().attemptNumber());
        assertEquals(1L, claim.get().fencing());
        assertNotNull(claim.get().leaseToken());
    }

    @Test
    void rejectsFutureRun() {
        when(runRepository.findByIdForUpdate(1L))
                .thenReturn(Optional.of(run(RunStatus.QUEUED, LocalDateTime.now().plusHours(1))));
        Worker w = Worker.builder().id(7L).workerName("w").build();
        assertTrue(claimService.claimDueRun(1L, w).isEmpty());
    }

    @Test
    void rejectsNonQueuedRun() {
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(run(RunStatus.RUNNING, null)));
        Worker w = Worker.builder().id(7L).workerName("w").build();
        assertTrue(claimService.claimDueRun(1L, w).isEmpty());
    }

    @Test
    void releasesProvablyUnsentSlot() {
        UUID token = UUID.randomUUID();
        JobRun r = run(RunStatus.RUNNING, null);
        r.setLeaseToken(token);
        r.setAttemptCount(1);
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(r));
        when(attemptRepository.findByRunIdAndAttemptNumber(1L, 1)).thenReturn(Optional.empty());
        assertTrue(claimService.releaseUnsentClaim(1L, token));
        assertEquals(RunStatus.QUEUED, r.getStatus());
        assertEquals(0, r.getAttemptCount());
        assertNull(r.getLeaseToken());
    }

    @Test
    void releaseRefusedWhenAttemptRecorded() {
        UUID token = UUID.randomUUID();
        JobRun r = run(RunStatus.RUNNING, null);
        r.setLeaseToken(token);
        r.setAttemptCount(1);
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(r));
        when(attemptRepository.findByRunIdAndAttemptNumber(1L, 1))
                .thenReturn(Optional.of(com.samruddhi.scheduler.entity.JobAttempt.builder()
                        .attemptNumber(1).leaseToken(token).build()));
        assertFalse(claimService.releaseUnsentClaim(1L, token));
        assertEquals(RunStatus.RUNNING, r.getStatus());
    }

    @Test
    void releaseRefusedOnTokenMismatch() {
        JobRun r = run(RunStatus.RUNNING, null);
        r.setLeaseToken(UUID.randomUUID());
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(r));
        assertFalse(claimService.releaseUnsentClaim(1L, UUID.randomUUID()));
    }

    @Test
    void staleTokenCannotRenew() {
        JobRun r = run(RunStatus.RUNNING, null);
        r.setLeaseToken(UUID.randomUUID());
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(r));
        assertFalse(claimService.renewLease(1L, UUID.randomUUID()));
        assertTrue(claimService.renewLease(1L, r.getLeaseToken()));
    }

    @Test
    void renewRejectedWhenNotRunning() {
        JobRun r = run(RunStatus.QUEUED, null);
        r.setLeaseToken(UUID.randomUUID());
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(r));
        assertFalse(claimService.renewLease(1L, r.getLeaseToken()));
    }

    @Test
    void overlapSafeClaimDefersWhenSiblingActive() {
        JobRun r = run(RunStatus.QUEUED, LocalDateTime.now().minusSeconds(1));
        when(jobRepository.findByIdForUpdate(9L)).thenReturn(Optional.of(job()));
        Worker w = assignableWorker();
        when(workerRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(w));
        when(runRepository.countByOwnerWorkerIdAndStatus(7L, RunStatus.RUNNING)).thenReturn(0L);
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(r));
        when(runRepository.existsByJobIdAndStatusInAndIdNot(eq(9L), any(), eq(1L))).thenReturn(true);
        assertTrue(claimService.claimDueRunForJob(9L, 1L, w, false).isEmpty());
        // Rolled-back claim restores the slot instead of burning an attempt.
        assertEquals(RunStatus.QUEUED, r.getStatus());
        assertEquals(0, r.getAttemptCount());
    }

    @Test
    void overlapSafeClaimSucceedsWithoutSiblings() {
        JobRun r = run(RunStatus.QUEUED, LocalDateTime.now().minusSeconds(1));
        when(jobRepository.findByIdForUpdate(9L)).thenReturn(Optional.of(job()));
        Worker w = assignableWorker();
        when(workerRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(w));
        when(runRepository.countByOwnerWorkerIdAndStatus(7L, RunStatus.RUNNING)).thenReturn(0L);
        when(runRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(r));
        when(runRepository.existsByJobIdAndStatusInAndIdNot(eq(9L), any(), eq(1L))).thenReturn(false);
        var claim = claimService.claimDueRunForJob(9L, 1L, w, false);
        assertTrue(claim.isPresent());
        assertEquals(1, claim.get().attemptNumber());
    }

    @Test
    void claimRejectsWorkerAtCapacity() {
        JobRun r = run(RunStatus.QUEUED, LocalDateTime.now().minusSeconds(1));
        Worker w = assignableWorker();
        when(jobRepository.findByIdForUpdate(9L)).thenReturn(Optional.of(job()));
        when(workerRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(w));
        when(runRepository.countByOwnerWorkerIdAndStatus(7L, RunStatus.RUNNING)).thenReturn(2L);

        assertTrue(claimService.claimDueRunForJob(9L, 1L, w, true).isEmpty());
        assertEquals(RunStatus.QUEUED, r.getStatus());
        verify(runRepository, never()).findByIdForUpdate(1L);
    }

    @Test
    void claimRejectsIncompatibleCapabilities() {
        JobRun r = run(RunStatus.QUEUED, LocalDateTime.now().minusSeconds(1));
        Worker w = assignableWorker();
        w.setCapabilities("SCRIPT");
        when(jobRepository.findByIdForUpdate(9L)).thenReturn(Optional.of(job()));
        when(workerRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(w));

        assertTrue(claimService.claimDueRunForJob(9L, 1L, w, true).isEmpty());
        assertEquals(RunStatus.QUEUED, r.getStatus());
    }

    @Test
    void claimRejectsStaleDisabledOrDrainingWorker() {
        Job job = job();
        when(jobRepository.findByIdForUpdate(9L)).thenReturn(Optional.of(job));

        Worker stale = assignableWorker();
        stale.setLiveness(WorkerLiveness.STALE);
        Worker draining = assignableWorker();
        draining.setDraining(true);
        draining.setStatus(WorkerStatus.DRAINING);
        Worker disabled = assignableWorker();
        disabled.setEnabled(false);
        disabled.setStatus(WorkerStatus.OFFLINE);
        when(workerRepository.findByIdForUpdate(7L)).thenReturn(
                Optional.of(stale), Optional.of(draining), Optional.of(disabled));
        assertTrue(claimService.claimDueRunForJob(9L, 1L, stale, true).isEmpty());
        assertTrue(claimService.claimDueRunForJob(9L, 1L, draining, true).isEmpty());
        assertTrue(claimService.claimDueRunForJob(9L, 1L, disabled, true).isEmpty());
    }

    @Test
    void ownershipCheck() {
        UUID token = UUID.randomUUID();
        JobRun r = run(RunStatus.RUNNING, null);
        r.setLeaseToken(token);
        assertTrue(claimService.ownsLease(r, token));
        assertFalse(claimService.ownsLease(r, UUID.randomUUID()));
        assertFalse(claimService.ownsLease(r, null));
    }
}
