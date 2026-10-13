package com.samruddhi.scheduler.metrics;

import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.repository.JobRunRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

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

    public SchedulerMetrics(MeterRegistry registry, JobRunRepository runRepository) {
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
        // Queue depth + oldest-due age are cheap indexed counts, safe per scrape.
        Gauge.builder("scheduler.queue.depth", runRepository, repo -> repo.countByStatus(RunStatus.QUEUED))
                .description("QUEUED runs awaiting dispatch").register(registry);
        Gauge.builder("scheduler.workers.queued_runs", runRepository, repo -> repo.countByStatus(RunStatus.RUNNING))
                .description("RUNNING runs holding leases").register(registry);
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
}
