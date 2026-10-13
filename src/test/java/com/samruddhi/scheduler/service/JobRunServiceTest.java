package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.metrics.SchedulerMetrics;
import com.samruddhi.scheduler.repository.JobAttemptRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Regression test for the poisoned-transaction defect: when concurrent creators
 * race on UNIQUE(job_id, occurrence_key), the loser must get the winner's row
 * instead of failing with a broken persistence context.
 */
@ExtendWith(MockitoExtension.class)
class JobRunServiceTest {

    @Mock JobRunRepository runRepository;
    @Mock JobAttemptRepository attemptRepository;
    @Mock RetryPolicy retryPolicy;
    @Mock SchedulerMetrics metrics;

    @InjectMocks JobRunService service;

    private Job job() {
        return Job.builder().id(9L).name("j").build();
    }

    @Test
    void createsRunWhenAbsent() {
        when(runRepository.findByJobIdAndOccurrenceKey(9L, "k")).thenReturn(Optional.empty());
        JobRun created = JobRun.builder().id(1L).occurrenceKey("k").status(RunStatus.QUEUED).build();
        when(runRepository.saveAndFlush(any(JobRun.class))).thenReturn(created);

        JobRun result = service.getOrCreateRun(job(), "k", 4);

        assertEquals(1L, result.getId());
    }

    @Test
    void loserOfCreationRaceGetsWinnerRow() {
        when(runRepository.findByJobIdAndOccurrenceKey(9L, "k")).thenReturn(Optional.empty());
        when(runRepository.saveAndFlush(any(JobRun.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key"));
        JobRun winner = JobRun.builder().id(7L).occurrenceKey("k").status(RunStatus.QUEUED).build();
        // Second lookup (fresh transaction in production) finds the winner.
        when(runRepository.findByJobIdAndOccurrenceKey(9L, "k"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(winner));

        JobRun result = service.getOrCreateRun(job(), "k", 4);

        assertEquals(7L, result.getId());
    }

    @Test
    void returnsExistingWithoutInsert() {
        JobRun existing = JobRun.builder().id(3L).occurrenceKey("k").status(RunStatus.QUEUED).build();
        when(runRepository.findByJobIdAndOccurrenceKey(9L, "k")).thenReturn(Optional.of(existing));

        assertEquals(3L, service.getOrCreateRun(job(), "k", 4).getId());
        verify(runRepository, never()).saveAndFlush(any());
    }
}
