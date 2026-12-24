package com.samruddhi.scheduler.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Keeps a worker-owned lease alive for the duration of one execution.
 *
 * <p>Renewal is strictly ownership-preserving: each tick calls the token-gated
 * {@link LeaseClaimService#renewLease}, which extends the lease only for the
 * current holder. A {@code false} result means someone else owns the run now;
 * the session is flagged superseded (and stops renewing) so the worker can
 * report failure instead of doing orphaned work. Renewal errors (e.g. brief DB
 * outage) are logged and retried on the next tick — failing the execution on a
 * transient error would strand work the reconciler could otherwise recover.
 *
 * <p>Each tick commits independently ({@code REQUIRES_NEW}) so renewal is
 * visible to the scheduler even while the worker's own execution transaction
 * is still open. Threads are daemon; {@link RenewalSession#close()} always
 * stops the loop — use try-with-resources.
 */
@Component
public class LeaseRenewer {

    private static final Logger log = LoggerFactory.getLogger(LeaseRenewer.class);

    private final LeaseClaimService claimService;
    private final long periodSeconds;

    public LeaseRenewer(LeaseClaimService claimService,
                        @Value("${worker.lease.renewal-seconds:20}") long periodSeconds) {
        this.claimService = claimService;
        this.periodSeconds = Math.max(1, periodSeconds);
    }

    public RenewalSession start(Long runId, UUID token) {
        ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "lease-renew-run-" + runId);
            thread.setDaemon(true);
            return thread;
        });
        AtomicBoolean superseded = new AtomicBoolean(false);
        AtomicLong renewals = new AtomicLong(0);
        AtomicReference<ScheduledFuture<?>> self = new AtomicReference<>();
        self.set(executor.scheduleAtFixedRate(() -> {
            if (superseded.get()) {
                return;
            }
            try {
                if (!renewOnce(runId, token)) {
                    superseded.set(true);
                    log.warn("Lease for run {} superseded during execution; renewals stopped", runId);
                    ScheduledFuture<?> future = self.get();
                    if (future != null) {
                        future.cancel(false);
                    }
                } else if (renewals.incrementAndGet() == 1) {
                    // Single INFO per execution: proves the renewal loop is
                    // engaged without spamming one line per tick (see DEBUG).
                    log.info("Lease renewal active for run {}", runId);
                } else {
                    log.debug("Lease renewed for run {} ({} total)", runId, renewals.get());
                }
            } catch (Exception e) {
                log.warn("Lease renewal failed for run {} (will retry next tick)", runId, e);
            }
        }, periodSeconds, periodSeconds, TimeUnit.SECONDS));
        return new RenewalSession(executor, self.get(), superseded, renewals, runId);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean renewOnce(Long runId, UUID token) {
        return claimService.renewLease(runId, token);
    }

    public static final class RenewalSession implements AutoCloseable {
        private final ScheduledExecutorService executor;
        private final ScheduledFuture<?> future;
        private final AtomicBoolean superseded;
        private final AtomicLong renewals;
        private final Long runId;

        private RenewalSession(ScheduledExecutorService executor, ScheduledFuture<?> future,
                               AtomicBoolean superseded, AtomicLong renewals, Long runId) {
            this.executor = executor;
            this.future = future;
            this.superseded = superseded;
            this.renewals = renewals;
            this.runId = runId;
        }

        public boolean isSuperseded() {
            return superseded.get();
        }

        /** Successful renewals so far; useful for tests and diagnostics. */
        public long renewalCount() {
            return renewals.get();
        }

        @Override
        public void close() {
            future.cancel(false);
            executor.shutdown();
            try {
                if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                    executor.shutdownNow();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                executor.shutdownNow();
            }
            log.debug("Lease renewal stopped for run {}", runId);
        }
    }
}
