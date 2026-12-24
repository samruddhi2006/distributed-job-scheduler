package com.samruddhi.scheduler.metrics;

import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.entity.WorkerStatus;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.repository.WorkerRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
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
    private final Counter misfireSlotsSkipped;
    private final Counter pollErrors;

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
        this.misfireSlotsSkipped = Counter.builder("scheduler.misfire.slots_skipped")
                .description("Cron slots collapsed by latest-only catch-up").register(registry);
        this.pollErrors = Counter.builder("scheduler.poll.errors")
                .description("Scheduler/retry poll cycles aborted by unexpected errors").register(registry);
        // Queue depth + oldest-due age are cheap indexed counts, safe per scrape.
        Gauge.builder("scheduler.queue.depth", runRepository, repo -> repo.countByStatus(RunStatus.QUEUED))
                .description("QUEUED runs awaiting dispatch").register(registry);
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
    public void misfireSlotsSkipped(int n) { misfireSlotsSkipped.increment(n); }
    public void pollError() { pollErrors.increment(); }
}
