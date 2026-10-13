package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.repository.JobRunRepository;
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
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LeaseClaimServiceTest {

    @Mock
    JobRunRepository runRepository;

    @InjectMocks
    LeaseClaimService claimService;

    private JobRun run(RunStatus status, LocalDateTime nextAttempt) {
        return JobRun.builder().id(1L).status(status).attemptCount(0)
                .maxAttempts(3).nextAttemptAt(nextAttempt).fencing(0L).build();
    }

    @Test
    void claimsQueuedDueRun() {
        when(runRepository.findById(1L)).thenReturn(Optional.of(run(RunStatus.QUEUED, LocalDateTime.now().minusSeconds(1))));
        Worker w = Worker.builder().id(7L).workerName("w").build();
        var claim = claimService.claimDueRun(1L, w);
        assertTrue(claim.isPresent());
        assertEquals(1, claim.get().attemptNumber());
        assertNotNull(claim.get().leaseToken());
    }

    @Test
    void rejectsFutureRun() {
        when(runRepository.findById(1L)).thenReturn(Optional.of(run(RunStatus.QUEUED, LocalDateTime.now().plusHours(1))));
        Worker w = Worker.builder().id(7L).workerName("w").build();
        assertTrue(claimService.claimDueRun(1L, w).isEmpty());
    }

    @Test
    void rejectsNonQueuedRun() {
        when(runRepository.findById(1L)).thenReturn(Optional.of(run(RunStatus.RUNNING, null)));
        Worker w = Worker.builder().id(7L).workerName("w").build();
        assertTrue(claimService.claimDueRun(1L, w).isEmpty());
    }

    @Test
    void staleTokenCannotRenew() {
        JobRun r = run(RunStatus.RUNNING, null);
        r.setLeaseToken(UUID.randomUUID());
        when(runRepository.findById(1L)).thenReturn(Optional.of(r));
        assertFalse(claimService.renewLease(1L, UUID.randomUUID()));
        assertTrue(claimService.renewLease(1L, r.getLeaseToken()));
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
