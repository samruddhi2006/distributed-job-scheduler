package com.samruddhi.scheduler.metrics;

import com.samruddhi.scheduler.entity.FailureCategory;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.entity.WorkerStatus;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.repository.WorkerRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * Bounded-cardinality scheduler metrics. Labels are limited to outcome/status
 * class — job/run/worker ids belong in logs and traces, never in labels.
 */
@Component
public class SchedulerMetrics {

    private final Counter runsCreated;
    private final Counter runsClaimed;
    private final Counter attemptsSucceeded;
    private final Counter attemptsFailed;
    private final Counter attemptsTimedOut;
    private final Counter staleAcksRejected;
    private final Counter sendFailuresUnsent;
    private final Counter sendFailuresAmbiguous;
    private final Counter reconcilerRequeues;
    private final Counter leasesRenewed;
    private final Counter leaseRenewalRejections;
    private final Counter misfireSlotsSkipped;
    private final Counter pollErrors;
    private final Counter retriesExhausted;
    private final Counter retriesScheduled;
    private final Counter retriesSucceeded;
    private final Counter manualRetries;
    private final Counter manualRetryOverrides;
    private final Counter manualReruns;
    private final Counter reconcilerErrors;

    private final Map<FailureCategory, Counter> failureCounters = new EnumMap<>(FailureCategory.class);
    private final Map<FailureCategory, Counter> deadLetterNonRetry = new EnumMap<>(FailureCategory.class);
    private final Map<FailureCategory, Counter> deadLetterExhausted = new EnumMap<>(FailureCategory.class);
    private final Timer claimDuration;
    private final Timer executionDuration;


    public SchedulerMetrics(MeterRegistry registry, JobRunRepository runRepository,
                            WorkerRepository workerRepository) {
        this.runsCreated = Counter.builder("scheduler.runs.created").description("Logical runs created").register(registry);
        this.runsClaimed = Counter.builder("scheduler.runs.claimed").description("Runs claimed by workers").register(registry);
        this.attemptsSucceeded = Counter.builder("scheduler.attempts")
                .tag("outcome", "succeeded").description("Terminal attempts by outcome").register(registry);
        this.attemptsFailed = Counter.builder("scheduler.attempts")
                .tag("outcome", "failed").description("Terminal attempts by outcome").register(registry);
        this.attemptsTimedOut = Counter.builder("scheduler.attempts")
                .tag("outcome", "timed_out").description("Terminal attempts by outcome").register(registry);
        this.staleAcksRejected = Counter.builder("scheduler.acks.rejected")
                .description("Stale/duplicate acknowledgments rejected").register(registry);
        this.sendFailuresUnsent = Counter.builder("scheduler.dispatch.send_failures")
                .tag("classification", "unsent").register(registry);
        this.sendFailuresAmbiguous = Counter.builder("scheduler.dispatch.send_failures")
                .tag("classification", "ambiguous").register(registry);
        this.reconcilerRequeues = Counter.builder("scheduler.leases.recovered")
                .description("Expired leases requeued by the reconciler").register(registry);
        this.leasesRenewed = Counter.builder("scheduler.leases.renewed")
                .description("Lease renewals accepted for the current owner").register(registry);
        this.leaseRenewalRejections = Counter.builder("scheduler.leases.renewal_rejected")
                .description("Lease renewals rejected (stale owner, not RUNNING, or cancel requested)").register(registry);
        this.misfireSlotsSkipped = Counter.builder("scheduler.misfire.slots_skipped")
                .description("Cron slots collapsed by latest-only catch-up").register(registry);
        this.pollErrors = Counter.builder("scheduler.poll.errors")
                .description("Scheduler/retry poll cycles aborted by unexpected errors").register(registry);
        this.retriesExhausted = Counter.builder("scheduler.retries.exhausted")
                .description("Runs that exhausted their retry budget").register(registry);
        this.retriesScheduled = Counter.builder("scheduler.retries.scheduled")
                .description("Retry attempts scheduled with persisted backoff").register(registry);
        this.retriesSucceeded = Counter.builder("scheduler.retries.succeeded")
                .description("Retried attempts that eventually succeeded").register(registry);
        this.manualRetries = Counter.builder("scheduler.manual.retries")
                .description("Manual retries accepted for terminal runs").register(registry);
        this.manualRetryOverrides = Counter.builder("scheduler.manual.retry_overrides")
                .description("ADMIN overrides extending an exhausted retry budget").register(registry);
        this.manualReruns = Counter.builder("scheduler.manual.reruns")
                .description("Terminal runs replayed as new manual runs").register(registry);
        this.reconcilerErrors = Counter.builder("scheduler.reconciler.errors")
                .description("Per-run reconciler failures contained for the next tick").register(registry);
        for (FailureCategory category : FailureCategory.values()) {
            failureCounters.put(category, Counter.builder("scheduler.failures")
                    .tag("category", category.name())
                    .description("Failed attempts classified by failure category").register(registry));
            deadLetterNonRetry.put(category, Counter.builder("scheduler.dead_letters")
                    .tag("category", category.name()).tag("reason", "non_retryable")
                    .description("Runs dead-lettered by reason and category").register(registry));
            deadLetterExhausted.put(category, Counter.builder("scheduler.dead_letters")
                    .tag("category", category.name()).tag("reason", "exhausted")
                    .description("Runs dead-lettered by reason and category").register(registry));
        }
        this.claimDuration = Timer.builder("scheduler.claim.duration.seconds")
                .description("Duration of atomic claim operation").publishPercentiles(0.5, 0.95, 0.99).register(registry);
        this.executionDuration = Timer.builder("scheduler.execution.duration.seconds")
                .description("Duration of job execution attempts").publishPercentiles(0.5, 0.95, 0.99).register(registry);
        // Queue depth + oldest-due age are cheap indexed counts, safe per scrape.
        Gauge.builder("scheduler.queue.depth", runRepository, repo -> repo.countByStatus(RunStatus.QUEUED))
                .description("QUEUED runs awaiting dispatch").register(registry);
        Gauge.builder("scheduler.dead_letters.count", runRepository,
                        repo -> (double) repo.countByDeadLetteredAtIsNotNull())
                .description("Runs currently in the dead-letter state").register(registry);
        Gauge.builder("scheduler.workers.queued_runs", runRepository, repo -> repo.countByStatus(RunStatus.RUNNING))
                .description("RUNNING runs holding leases").register(registry);
        Gauge.builder("scheduler.queue.oldest_due_age_seconds", runRepository, repo ->
                        repo.oldestQueuedAt(RunStatus.QUEUED)
                                .map(oldest -> Math.max(0, Duration.between(
                                        oldest, LocalDateTime.now()).getSeconds()))
                                .orElse(0L))
                .description("Age of the longest-waiting queued run; alert source for dispatch stalls")
                .register(registry);
        // Worker fleet is tiny (single digits); per-scrape full reads are cheap
        // and carry no identifiers in labels.
        Gauge.builder("scheduler.workers.active", workerRepository,
                        repo -> (double) repo.findByStatus(WorkerStatus.ACTIVE).size())
                .description("Workers currently ACTIVE").register(registry);
        Gauge.builder("scheduler.workers.max_heartbeat_age_seconds", workerRepository, repo ->
                        repo.findByStatus(WorkerStatus.ACTIVE).stream()
                                .map(Worker::getLastHeartbeat)
                                .filter(Objects::nonNull)
                                .map(hb -> Math.max(0, Duration.between(
                                        hb, LocalDateTime.now()).getSeconds()))
                                .max(Long::compare).orElse(0L))
                .description("Oldest heartbeat among ACTIVE workers; alert source for silent worker loss")
                .register(registry);
        // Instantaneous count of QUEUED runs that already failed at least once and
        // are awaiting their next attempt (public RETRYING). Authoritative source
        // is the durable run table, matching MonitoringService.summary().
        Gauge.builder("scheduler.retries.running", runRepository,
                        repo -> (double) repo.countByStatusAndAttemptCountGreaterThan(RunStatus.QUEUED, 0))
                .description("QUEUED runs awaiting a retry attempt")
                .register(registry);
    }

    public void runCreated() { runsCreated.increment(); }
    public void runClaimed() { runsClaimed.increment(); }
    public void attemptSucceeded() { attemptsSucceeded.increment(); }
    public void attemptFailed() { attemptsFailed.increment(); }
    public void attemptTimedOut() { attemptsTimedOut.increment(); }
    public void staleAckRejected() { staleAcksRejected.increment(); }
    public void sendFailureUnsent() { sendFailuresUnsent.increment(); }
    public void sendFailureAmbiguous() { sendFailuresAmbiguous.increment(); }
    public void reconcilerRequeued() { reconcilerRequeues.increment(); }
    public void leaseRenewed() { leasesRenewed.increment(); }
    public void leaseRenewalRejected() { leaseRenewalRejections.increment(); }
    public void misfireSlotsSkipped(int n) { misfireSlotsSkipped.increment(n); }
    public void pollError() { pollErrors.increment(); }
    public void retriesExhausted() { retriesExhausted.increment(); }
    public void retryScheduled() { retriesScheduled.increment(); }
    public void retrySucceeded() { retriesSucceeded.increment(); }
    public void manualRetry(boolean override) {
        manualRetries.increment();
        if (override) manualRetryOverrides.increment();
    }
    public void manualRerun() { manualReruns.increment(); }
    public void failureRecoveryError() { reconcilerErrors.increment(); }
    public void failureClassified(FailureCategory category) {
        failureCounters.get(category == null ? FailureCategory.UNKNOWN : category).increment();
    }
    public void deadLettered(FailureCategory category, boolean exhausted) {
        FailureCategory safe = category == null ? FailureCategory.UNKNOWN : category;
        (exhausted ? deadLetterExhausted : deadLetterNonRetry).get(safe).increment();
    }
    public Timer.Sample startExecutionTimer() { return Timer.start(); }
    public void stopExecutionTimer(Timer.Sample sample) { sample.stop(executionDuration); }
    public void retriesRunningUpdated() { /* gauge is read-only, updated via repo count */ }
    public Timer.Sample startClaimTimer() { return Timer.start(); }
    public void stopClaimTimer(Timer.Sample sample) { sample.stop(claimDuration); }
}
