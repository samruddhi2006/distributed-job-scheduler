package com.samruddhi.scheduler.scheduler;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Bounded dispatch pool for durable runs.
 *
 * <p>The retry poller only submits run ids; claiming happens inside the worker
 * task. A run queued here therefore never holds a lease while waiting, and
 * overload (pool full, duplicate in-flight run id, or shutdown) simply leaves
 * the row QUEUED for a later poll tick. This provides backpressure without
 * spawning unbounded HTTP dispatch threads.
 */
@Component
public class DispatchWorkPool {

    private static final Logger log = LoggerFactory.getLogger(DispatchWorkPool.class);

    private final ThreadPoolExecutor executor;
    private final Set<Long> inFlightRunIds = ConcurrentHashMap.newKeySet();
    private final int shutdownSeconds;
    private final Counter rejectedBusy;
    private final Counter rejectedDuplicate;
    private final Counter rejectedShutdown;
    private volatile boolean shuttingDown;

    public DispatchWorkPool(MeterRegistry registry,
                            @Value("${scheduler.dispatch-concurrency:4}") int concurrency,
                            @Value("${scheduler.dispatch-queue-capacity:100}") int queueCapacity,
                            @Value("${scheduler.dispatch-shutdown-seconds:10}") int shutdownSeconds) {
        int threads = Math.max(1, concurrency);
        this.shutdownSeconds = Math.max(1, shutdownSeconds);
        BlockingQueue<Runnable> queue = queueCapacity <= 0
                ? new SynchronousQueue<>()
                : new ArrayBlockingQueue<>(queueCapacity);
        AtomicInteger threadNumber = new AtomicInteger(1);
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, "run-dispatch-" + threadNumber.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
        this.executor = new ThreadPoolExecutor(
                threads, threads, 0L, TimeUnit.MILLISECONDS, queue, factory,
                new ThreadPoolExecutor.AbortPolicy());

        Gauge.builder("scheduler.dispatch.in_flight", executor, ThreadPoolExecutor::getActiveCount)
                .description("Runs currently being dispatched by the bounded dispatch pool")
                .register(registry);
        Gauge.builder("scheduler.dispatch.queued", executor, e -> e.getQueue().size())
                .description("Submitted runs waiting for a dispatch worker thread")
                .register(registry);
        this.rejectedBusy = Counter.builder("scheduler.dispatch.rejected")
                .tag("reason", "busy")
                .description("Durable dispatches deferred because the bounded pool was full")
                .register(registry);
        this.rejectedDuplicate = Counter.builder("scheduler.dispatch.rejected")
                .tag("reason", "duplicate")
                .description("Durable dispatches skipped because the run id was already in flight")
                .register(registry);
        this.rejectedShutdown = Counter.builder("scheduler.dispatch.rejected")
                .tag("reason", "shutdown")
                .description("Durable dispatches skipped during scheduler shutdown")
                .register(registry);
    }

    /**
     * Attempts to enqueue one run. Returning {@code false} means the caller
     * must leave the durable row untouched for a later poll tick.
     */
    public boolean trySubmit(Long runId, Runnable task) {
        if (shuttingDown) {
            rejectedShutdown.increment();
            log.debug("Dispatch skipped during shutdown for run {}", runId);
            return false;
        }
        if (!inFlightRunIds.add(runId)) {
            rejectedDuplicate.increment();
            log.debug("Dispatch for run {} already in flight; skipping duplicate submission", runId);
            return false;
        }
        try {
            log.debug("Submitting dispatch for run {}", runId);
            executor.execute(() -> {
                try {
                    task.run();
                } catch (RuntimeException e) {
                    log.error("Unhandled dispatch failure for run {}", runId, e);
                } finally {
                    inFlightRunIds.remove(runId);
                }
            });
            return true;
        } catch (RejectedExecutionException e) {
            inFlightRunIds.remove(runId);
            rejectedBusy.increment();
            log.debug("Dispatch pool saturated; leaving run {} queued", runId);
            return false;
        }
    }

    public int inFlightCount() {
        return executor.getActiveCount();
    }

    public int queuedCount() {
        return executor.getQueue().size();
    }

    public boolean isRunInFlight(Long runId) {
        return inFlightRunIds.contains(runId);
    }

    @PreDestroy
    public void shutdown() {
        shuttingDown = true;
        executor.shutdown();
        try {
            if (!executor.awaitTermination(shutdownSeconds, TimeUnit.SECONDS)) {
                log.warn("Dispatch pool did not drain within {}s; interrupting remaining dispatches", shutdownSeconds);
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
    }
}
