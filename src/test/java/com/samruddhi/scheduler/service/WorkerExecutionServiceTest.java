package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.WorkerJobExecutionRequest;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.repository.JobAttemptRepository;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.worker.ExecutionContext;
import com.samruddhi.scheduler.worker.JobExecutor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Lease-renewal wiring: durable executions renew while running; a superseded
 * lease fails the execution instead of doing orphaned work. Legacy requests
 * (no run context) never touch the renewer.
 */
@ExtendWith(MockitoExtension.class)
class WorkerExecutionServiceTest {

    @Mock JobRepository jobRepository;
    @Mock JobExecutorFactory jobExecutorFactory;
    @Mock JobRunRepository jobRunRepository;
    @Mock JobAttemptRepository jobAttemptRepository;
    @Mock LeaseRenewer leaseRenewer;

    @InjectMocks WorkerExecutionService service;

    private Job job() {
        return Job.builder().id(9L).name("j").type(JobType.API)
                .scheduleExpression("0 * * * * *").status(JobStatus.ACTIVE)
                .payloadVersion(1).build();
    }

    private JobRun runningRun(UUID token) {
        return JobRun.builder().id(1L).occurrenceKey("k").status(RunStatus.RUNNING)
                .attemptCount(1).maxAttempts(4).leaseToken(token).fencing(1L)
                .cancelRequested(false).build();
    }

    private WorkerJobExecutionRequest durableRequest(UUID token) {
        return WorkerJobExecutionRequest.builder()
                .jobId(9L).runId(1L).attemptNumber(1)
                .leaseToken(token).fencing(1L).payloadVersion(1)
                .idempotencyKey("k").traceId("k").build();
    }

    @Test
    void durableExecutionRenewsLeaseAndSucceeds() {
        UUID token = UUID.randomUUID();
        when(jobRepository.findById(9L)).thenReturn(Optional.of(job()));
        when(jobRunRepository.findById(1L)).thenReturn(Optional.of(runningRun(token)));
        when(jobAttemptRepository.findByRunIdAndAttemptNumber(1L, 1)).thenReturn(Optional.empty());
        JobExecutor executor = mock(JobExecutor.class);
        when(executor.execute(any(Job.class), any(ExecutionContext.class))).thenReturn("ok");
        when(jobExecutorFactory.getExecutor(JobType.API)).thenReturn(executor);
        LeaseRenewer.RenewalSession session = mock(LeaseRenewer.RenewalSession.class);
        when(leaseRenewer.start(1L, token)).thenReturn(session);
        when(session.isSuperseded()).thenReturn(false);

        var response = service.execute(durableRequest(token));

        assertTrue(response.isSuccess());
        verify(leaseRenewer).start(1L, token);
        verify(executor).execute(any(Job.class), any(ExecutionContext.class));
        verify(session).close();
    }

    @Test
    void supersededLeaseFailsExecutionAfterWork() {
        UUID token = UUID.randomUUID();
        when(jobRepository.findById(9L)).thenReturn(Optional.of(job()));
        when(jobRunRepository.findById(1L)).thenReturn(Optional.of(runningRun(token)));
        when(jobAttemptRepository.findByRunIdAndAttemptNumber(1L, 1)).thenReturn(Optional.empty());
        JobExecutor executor = mock(JobExecutor.class);
        when(executor.execute(any(Job.class), any(ExecutionContext.class))).thenReturn("orphaned");
        when(jobExecutorFactory.getExecutor(JobType.API)).thenReturn(executor);
        LeaseRenewer.RenewalSession session = mock(LeaseRenewer.RenewalSession.class);
        when(leaseRenewer.start(1L, token)).thenReturn(session);
        when(session.isSuperseded()).thenReturn(true);

        var response = service.execute(durableRequest(token));

        assertFalse(response.isSuccess());
        assertTrue(response.getMessage().contains("superseded"));
        verify(session).close();
    }

    @Test
    void legacyRequestNeverTouchesRenewer() {
        when(jobRepository.findById(9L)).thenReturn(Optional.of(job()));
        JobExecutor executor = mock(JobExecutor.class);
        when(executor.execute(any(Job.class), any(ExecutionContext.class))).thenReturn("ok");
        when(jobExecutorFactory.getExecutor(JobType.API)).thenReturn(executor);
        var request = WorkerJobExecutionRequest.builder().jobId(9L).executionId(5L).build();

        var response = service.execute(request);

        assertTrue(response.isSuccess());
        verifyNoInteractions(leaseRenewer);
        verify(jobRunRepository, never()).findById(any());
    }
}
