package com.samruddhi.scheduler.metrics;

import com.samruddhi.scheduler.entity.FailureCategory;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.entity.WorkerStatus;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.repository.WorkerRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

/**
 * Verifies metric cardinality stays bounded (no per-job/run/worker labels) and
 * that gauges resolve against the repository without failing the registry.
 */
@ExtendWith(MockitoExtension.class)
class SchedulerMetricsTest {

    @Mock JobRunRepository runRepository;
    @Mock WorkerRepository workerRepository;

    private SchedulerMetrics metrics(MeterRegistry registry) {
        return new SchedulerMetrics(registry, runRepository, workerRepository);
    }

    @Test
    void countersIncrementWithBoundedTags() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        SchedulerMetrics m = metrics(registry);

        m.runCreated();
        m.runCreated();
        m.attemptSucceeded();
        m.attemptFailed();
        m.staleAckRejected();

        assertEquals(2.0, registry.get("scheduler.runs.created").counter().count());
        assertEquals(1.0, registry.get("scheduler.attempts").tag("outcome", "succeeded").counter().count());
        assertEquals(1.0, registry.get("scheduler.attempts").tag("outcome", "failed").counter().count());
        assertEquals(1.0, registry.get("scheduler.acks.rejected").counter().count());
        // No high-cardinality tag keys may exist on scheduler meters.
        registry.getMeters().forEach(meter ->
                meter.getId().getTags().forEach(tag ->
                        assertFalse(
                                tag.getKey().equalsIgnoreCase("jobId")
                                        || tag.getKey().equalsIgnoreCase("runId")
                                        || tag.getKey().equalsIgnoreCase("workerId"),
                                "Unbounded tag key on " + meter.getId().getName())));
    }

    @Test
    void queueGaugesReflectRepository() {
        when(runRepository.countByStatus(RunStatus.QUEUED)).thenReturn(7L);
        when(runRepository.countByStatus(RunStatus.RUNNING)).thenReturn(2L);
        when(runRepository.oldestQueuedAt(RunStatus.QUEUED))
                .thenReturn(Optional.of(LocalDateTime.now().minusMinutes(5)));
        when(workerRepository.findByStatus(WorkerStatus.ACTIVE)).thenReturn(java.util.List.of(
                Worker.builder().id(1L).workerName("w1").host("h").lastHeartbeat(LocalDateTime.now().minusMinutes(2)).build(),
                Worker.builder().id(2L).workerName("w2").host("h").lastHeartbeat(LocalDateTime.now().minusMinutes(9)).build()));
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        metrics(registry);

        assertEquals(7.0, registry.get("scheduler.queue.depth").gauge().value());
        assertEquals(2.0, registry.get("scheduler.workers.queued_runs").gauge().value());
        double age = registry.get("scheduler.queue.oldest_due_age_seconds").gauge().value();
        assertTrue(age >= 290 && age <= 400, "queue age should be ~5 minutes, was " + age);
        assertEquals(2.0, registry.get("scheduler.workers.active").gauge().value());
        double hbAge = registry.get("scheduler.workers.max_heartbeat_age_seconds").gauge().value();
        assertTrue(hbAge >= 530 && hbAge <= 700, "heartbeat age should be ~9 minutes, was " + hbAge);
    }

    @Test
    void emptyQueueReportsZeroAge() {
        when(runRepository.countByStatus(RunStatus.QUEUED)).thenReturn(0L);
        when(runRepository.countByStatus(RunStatus.RUNNING)).thenReturn(0L);
        when(runRepository.oldestQueuedAt(RunStatus.QUEUED)).thenReturn(Optional.empty());
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        metrics(registry);

        assertEquals(0.0, registry.get("scheduler.queue.oldest_due_age_seconds").gauge().value());
        assertEquals(0.0, registry.get("scheduler.queue.depth").gauge().value());
        assertEquals(0.0, registry.get("scheduler.workers.queued_runs").gauge().value());
        assertEquals(0.0, registry.get("scheduler.workers.active").gauge().value());
        assertEquals(0.0, registry.get("scheduler.workers.max_heartbeat_age_seconds").gauge().value());
    }

    @Test
    void retryingGaugeCountsQueuedRunsWithPriorAttempts() {
        when(runRepository.countByStatusAndAttemptCountGreaterThan(RunStatus.QUEUED, 0)).thenReturn(3L);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        metrics(registry);

        assertEquals(3.0, registry.get("scheduler.retries.running").gauge().value());
    }

    @Test
    void deadLetterGaugeCountsDeadLetteredRows() {
        when(runRepository.countByDeadLetteredAtIsNotNull()).thenReturn(4L);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        metrics(registry);

        assertEquals(4.0, registry.get("scheduler.dead_letters.count").gauge().value());
    }

    @Test
    void failureAndDeadLetterCountersUseBoundedCategoryAndReasonTags() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        SchedulerMetrics m = metrics(registry);

        m.failureClassified(FailureCategory.TIMEOUT);
        m.failureClassified(null);
        m.deadLettered(FailureCategory.PERMANENT, false);
        m.deadLettered(null, true);
        m.retryScheduled();
        m.retriesExhausted();
        m.manualRetry(true);

        assertEquals(1.0, registry.get("scheduler.failures").tag("category", "TIMEOUT").counter().count());
        assertEquals(1.0, registry.get("scheduler.failures").tag("category", "UNKNOWN").counter().count());
        assertEquals(1.0, registry.get("scheduler.dead_letters")
                .tag("category", "PERMANENT").tag("reason", "non_retryable").counter().count());
        assertEquals(1.0, registry.get("scheduler.dead_letters")
                .tag("category", "UNKNOWN").tag("reason", "exhausted").counter().count());
        assertEquals(1.0, registry.get("scheduler.retries.scheduled").counter().count());
        assertEquals(1.0, registry.get("scheduler.retries.exhausted").counter().count());
        assertEquals(1.0, registry.get("scheduler.manual.retries").counter().count());
        assertEquals(1.0, registry.get("scheduler.manual.retry_overrides").counter().count());
    }

    @Test
    void allSchedulerMetersUseOnlyBoundedTagKeys() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        SchedulerMetrics m = metrics(registry);
        m.attemptFailed();
        m.sendFailureUnsent();
        m.failureClassified(FailureCategory.TRANSIENT);
        m.deadLettered(FailureCategory.TRANSIENT, true);

        Set<String> allowed = Set.of("outcome", "classification", "category", "reason", "phi");
        registry.getMeters().stream()
                .filter(meter -> meter.getId().getName().startsWith("scheduler."))
                .forEach(meter -> meter.getId().getTags().forEach(tag ->
                        assertTrue(allowed.contains(tag.getKey()),
                                "Unexpected tag key '" + tag.getKey() + "' on " + meter.getId().getName())));
    }

    @Test
    void claimAndExecutionTimersRecordDurations() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        SchedulerMetrics m = metrics(registry);

        m.stopClaimTimer(m.startClaimTimer());
        m.stopExecutionTimer(m.startExecutionTimer());

        assertEquals(1L, registry.get("scheduler.claim.duration.seconds").timer().count());
        assertEquals(1L, registry.get("scheduler.execution.duration.seconds").timer().count());
    }
}
