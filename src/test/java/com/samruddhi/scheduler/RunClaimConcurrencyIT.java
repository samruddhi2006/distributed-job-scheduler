package com.samruddhi.scheduler;

import com.samruddhi.scheduler.entity.AttemptStatus;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.entity.WorkerLiveness;
import com.samruddhi.scheduler.entity.WorkerStatus;
import com.samruddhi.scheduler.repository.JobAttemptRepository;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.repository.WorkerRepository;
import com.samruddhi.scheduler.scheduler.LeaseReconciler;
import com.samruddhi.scheduler.service.JobRunService;
import com.samruddhi.scheduler.service.LeaseClaimService;
import com.samruddhi.scheduler.service.RunOpsService;
import com.samruddhi.scheduler.metrics.SchedulerMetrics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Concurrency + durability integration tests. Require Docker; run in CI with
 * {@code mvn verify -Dci.it=true}. Skipped on plain {@code mvn test}.
 * Also validates the full Flyway chain (V1 through latest) against real
 * PostgreSQL on context startup.
 */
@EnabledIfSystemProperty(named = "ci.it", matches = "true")
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class RunClaimConcurrencyIT {

    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("DB_URL", PG::getJdbcUrl);
        registry.add("DB_USER", PG::getUsername);
        registry.add("DB_PASS", PG::getPassword);
        // The container URL is a direct PG URL, so the plain driver must be
        // used (the Testcontainers JDBC wrapper only accepts jdbc:tc: URLs).
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired JobRepository jobRepository;
    @Autowired JobRunRepository runRepository;
    @Autowired JobAttemptRepository attemptRepository;
    @Autowired WorkerRepository workerRepository;
    @Autowired JobRunService runService;
    @Autowired LeaseClaimService claimService;
    @Autowired SchedulerMetrics metrics;
    @Autowired RunOpsService runOpsService;
    @Autowired org.springframework.transaction.PlatformTransactionManager txManager;

    private Job job;
    private Worker worker;

    @BeforeEach
    void setUp() {
        attemptRepository.deleteAll();
        runRepository.deleteAll();
        jobRepository.deleteAll();
        workerRepository.deleteAll();
        job = jobRepository.save(Job.builder().name("it-job-" + UUID.randomUUID())
                .type(JobType.API).scheduleExpression("0 * * * * *").status(JobStatus.ACTIVE)
                .maxRetries(3).retryDelaySeconds(1).timezone("UTC").build());
        worker = workerRepository.save(Worker.builder()
                .workerName("it-worker-" + UUID.randomUUID()).host("localhost").port(8081)
                .status(WorkerStatus.ACTIVE).enabled(true).draining(false)
                .liveness(WorkerLiveness.ONLINE).build());
    }

    @Test
    void concurrentRunCreationYieldsOneRow() throws Exception {
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Long>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return runService.getOrCreateRun(job, "cron:UTC:20260101T000000", 4).getId();
            }));
        }
        start.countDown();
        List<Long> ids = new ArrayList<>();
        for (Future<Long> f : futures) ids.add(f.get());
        pool.shutdown();
        assertEquals(1, ids.stream().distinct().count());
        assertEquals(1, runRepository.count());
    }

    @Test
    void claimRaceHasExactlyOneWinner() throws Exception {
        JobRun run = runService.getOrCreateRun(job, "cron:UTC:20260101T000100", 4);
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return claimService.claimDueRun(run.getId(), worker).isPresent();
            }));
        }
        start.countDown();
        long winners = 0;
        for (Future<Boolean> f : futures) if (f.get()) winners++;
        pool.shutdown();
        assertEquals(1, winners);
        JobRun claimed = runRepository.findById(run.getId()).orElseThrow();
        assertEquals(RunStatus.RUNNING, claimed.getStatus());
        assertEquals(1L, claimed.getFencing());
        assertEquals(1, claimed.getAttemptCount());
    }

    @Test
    void failedAttemptPersistsRetrySchedule() {
        JobRun run = runService.getOrCreateRun(job, "cron:UTC:20260101T000200", 4);
        var claim = claimService.claimDueRun(run.getId(), worker).orElseThrow();
        runService.recordAttemptResult(run.getId(), worker, claim.leaseToken(), claim.fencing(),
                claim.attemptNumber(), false, null, "boom");
        JobRun reloaded = runRepository.findById(run.getId()).orElseThrow();
        assertEquals(RunStatus.QUEUED, reloaded.getStatus());
        assertNotNull(reloaded.getNextAttemptAt());
        assertEquals(1, attemptRepository.findByRunIdOrderByAttemptNumberAsc(run.getId()).size());
    }

    @Test
    void staleAckAfterReclaimRecordsNothing() {        JobRun run = runService.getOrCreateRun(job, "cron:UTC:20260101T000300", 4);
        var first = claimService.claimDueRun(run.getId(), worker).orElseThrow();
        // Simulate expiry + reclaim by a second claim cycle.
        JobRun managed = runRepository.findById(run.getId()).orElseThrow();
        managed.setStatus(RunStatus.QUEUED);
        managed.setLeaseToken(null);
        managed.setOwnerWorker(null);
        runRepository.saveAndFlush(managed);
        var second = claimService.claimDueRun(run.getId(), worker).orElseThrow();
        assertNotEquals(first.leaseToken(), second.leaseToken());
        // Stale first owner acks: nothing recorded, run untouched.
        runService.recordAttemptResult(run.getId(), worker, first.leaseToken(), first.fencing(),
                first.attemptNumber(), true, "late-output", null);
        assertTrue(attemptRepository.findByRunIdOrderByAttemptNumberAsc(run.getId()).isEmpty());
        assertEquals(RunStatus.RUNNING, runRepository.findById(run.getId()).orElseThrow().getStatus());
    }

    @Test
    void dueRetriesAreOldestFirstAndBounded() {
        JobRun oldest = runService.getOrCreateRun(job, "cron:UTC:20260101T001000", 4);
        JobRun middle = runService.getOrCreateRun(job, "cron:UTC:20260101T002000", 4);
        JobRun newest = runService.getOrCreateRun(job, "cron:UTC:20260101T003000", 4);
        java.time.LocalDateTime now = java.time.LocalDateTime.now();
        // Stagger deadlines out of creation order to prove ordering is by time, not id.
        setNextAttemptAt(newest.getId(), now.minusMinutes(1));
        setNextAttemptAt(oldest.getId(), now.minusMinutes(30));
        setNextAttemptAt(middle.getId(), now.minusMinutes(10));

        List<JobRun> page = runService.dueRetries(now, 2);

        assertEquals(2, page.size());
        assertEquals(oldest.getId(), page.get(0).getId());
        assertEquals(middle.getId(), page.get(1).getId());
    }

    @Test
    void priorityBreaksTiesAmongRunsDueAtTheSameInstant() {
        Job low = jobRepository.save(Job.builder().name("low-" + UUID.randomUUID())
                .type(JobType.API).scheduleExpression("0 * * * * *").status(JobStatus.ACTIVE)
                .maxRetries(0).retryDelaySeconds(1).timezone("UTC").priority(1).build());
        Job high = jobRepository.save(Job.builder().name("high-" + UUID.randomUUID())
                .type(JobType.API).scheduleExpression("0 * * * * *").status(JobStatus.ACTIVE)
                .maxRetries(0).retryDelaySeconds(1).timezone("UTC").priority(9).build());
        JobRun lowRun = runService.getOrCreateRun(low, "cron:UTC:20260103T000000", 1);
        JobRun highRun = runService.getOrCreateRun(high, "cron:UTC:20260103T000000", 1);
        java.time.LocalDateTime sameDeadline = java.time.LocalDateTime.now().minusMinutes(5);
        setNextAttemptAt(lowRun.getId(), sameDeadline);
        setNextAttemptAt(highRun.getId(), sameDeadline);

        List<JobRun> page = runService.dueRetries(java.time.LocalDateTime.now(), 10);

        assertEquals(highRun.getId(), page.get(0).getId(),
                "higher priority value must dispatch first when deadlines tie");
    }

    private void setNextAttemptAt(Long runId, java.time.LocalDateTime at) {
        JobRun run = runRepository.findById(runId).orElseThrow();
        run.setNextAttemptAt(at);
        runRepository.saveAndFlush(run);
    }

    private LeaseReconciler reconciler() {
        // Direct construction: the scheduler-profile bean is inactive in tests,
        // which also keeps background pollers from interfering with assertions.
        return new LeaseReconciler(runRepository, attemptRepository, jobRepository, metrics,
                new com.samruddhi.scheduler.service.RetryPolicy(60, 3600), txManager, 50);
    }

    @Test
    void competingPollersCompleteDisjointRunsWithoutDuplicates() throws Exception {
        List<JobRun> runs = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            runs.add(runService.getOrCreateRun(job, "cron:UTC:20260102T000" + i + "00", 4));
        }
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        Runnable poller = () -> {
            try {
                start.await();
                for (int i = 0; i < 60; i++) {
                    List<JobRun> due = runService.dueRetries(
                            java.time.LocalDateTime.now().plusSeconds(1), 10);
                    boolean progress = false;
                    for (JobRun run : due) {
                        var claim = claimService.claimDueRun(run.getId(), worker);
                        if (claim.isPresent()) {
                            runService.recordAttemptResult(run.getId(), worker,
                                    claim.get().leaseToken(), claim.get().fencing(),
                                    claim.get().attemptNumber(), true, "ok", null);
                            progress = true;
                        }
                    }
                    if (!progress
                            && runRepository.findAll().stream()
                                    .noneMatch(r -> r.getStatus() == RunStatus.QUEUED)) {
                        return;
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        Future<?> a = pool.submit(poller);
        Future<?> b = pool.submit(poller);
        start.countDown();
        a.get();
        b.get();
        pool.shutdown();
        for (JobRun run : runs) {
            JobRun reloaded = runRepository.findById(run.getId()).orElseThrow();
            assertEquals(RunStatus.SUCCEEDED, reloaded.getStatus(), "run " + run.getId());
            assertEquals(1L, reloaded.getFencing(), "single claim for run " + run.getId());
            assertEquals(1, attemptRepository.findByRunIdOrderByAttemptNumberAsc(run.getId()).size());
        }
    }

    @Test
    void crashedWorkerRunRecoversViaReconcilerAndCompletesElsewhere() {
        JobRun run = runService.getOrCreateRun(job, "cron:UTC:20260102T010000", 4);
        var first = claimService.claimDueRun(run.getId(), worker).orElseThrow();
        // Simulate the crash: lease expires with no ack ever arriving.
        JobRun stranded = runRepository.findById(run.getId()).orElseThrow();
        stranded.setLeaseExpiresAt(java.time.LocalDateTime.now().minusSeconds(1));
        runRepository.saveAndFlush(stranded);

        reconciler().reconcile();

        JobRun requeued = runRepository.findById(run.getId()).orElseThrow();
        assertEquals(RunStatus.QUEUED, requeued.getStatus());
        assertNull(requeued.getLeaseToken());
        var attempts = attemptRepository.findByRunIdOrderByAttemptNumberAsc(run.getId());
        assertEquals(1, attempts.size());
        assertEquals(AttemptStatus.TIMED_OUT, attempts.get(0).getStatus());

        // The reconciler requeues with full-jitter backoff (not immediately
        // due), so advance past the backoff as the next poll tick would see it.
        setNextAttemptAt(run.getId(), java.time.LocalDateTime.now().minusSeconds(1));
        // A different worker picks it up and completes it.
        Worker workerB = workerRepository.save(Worker.builder()
                .workerName("it-worker-b-" + UUID.randomUUID()).host("localhost").port(8082)
                .status(WorkerStatus.ACTIVE).enabled(true).draining(false)
                .liveness(WorkerLiveness.ONLINE).build());
        var second = claimService.claimDueRun(run.getId(), workerB).orElseThrow();
        assertNotEquals(first.leaseToken(), second.leaseToken());
        runService.recordAttemptResult(run.getId(), workerB, second.leaseToken(), second.fencing(),
                second.attemptNumber(), true, "recovered", null);
        assertEquals(RunStatus.SUCCEEDED, runRepository.findById(run.getId()).orElseThrow().getStatus());

        // The crashed worker's late ack is rejected and changes nothing.
        runService.recordAttemptResult(run.getId(), worker, first.leaseToken(), first.fencing(),
                first.attemptNumber(), true, "late", null);
        assertEquals(2, attemptRepository.findByRunIdOrderByAttemptNumberAsc(run.getId()).size());
        assertEquals(RunStatus.SUCCEEDED, runRepository.findById(run.getId()).orElseThrow().getStatus());
    }

    @Test
    void cancelDuringExecutionConvergesWithoutRequeue() {
        JobRun run = runService.getOrCreateRun(job, "cron:UTC:20260102T020000", 4);
        claimService.claimDueRun(run.getId(), worker).orElseThrow();

        var canceled = runOpsService.cancelRun(run.getId(), "tester");

        assertTrue(canceled.sideEffectMayContinue());
        assertTrue(runRepository.findById(run.getId()).orElseThrow().getCancelRequested());
        // Let the lease lapse as if the worker died right after cancel.
        JobRun stranded = runRepository.findById(run.getId()).orElseThrow();
        stranded.setLeaseExpiresAt(java.time.LocalDateTime.now().minusSeconds(1));
        runRepository.saveAndFlush(stranded);
        reconciler().reconcile();
        JobRun converged = runRepository.findById(run.getId()).orElseThrow();
        assertEquals(RunStatus.CANCELLED, converged.getStatus());
        assertNull(converged.getNextAttemptAt());
    }

    @Test
    void competingSchedulersEnforceOverlapAcrossInstances() throws Exception {
        // Two schedulers racing different runs of one allowOverlap=false job:
        // the job-row lock serializes them, exactly one ends up RUNNING.
        job.setAllowOverlap(false);
        jobRepository.saveAndFlush(job);
        JobRun a = runService.getOrCreateRun(job, "cron:UTC:20260102T040000", 4);
        JobRun b = runService.getOrCreateRun(job, "cron:UTC:20260102T050000", 4);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        Future<Boolean> fa = pool.submit(() -> {
            start.await();
            return claimService.claimDueRunForJob(job.getId(), a.getId(), worker, false).isPresent();
        });
        Future<Boolean> fb = pool.submit(() -> {
            start.await();
            return claimService.claimDueRunForJob(job.getId(), b.getId(), worker, false).isPresent();
        });
        start.countDown();
        boolean wonA = fa.get();
        boolean wonB = fb.get();
        pool.shutdown();
        assertTrue(wonA ^ wonB, "exactly one of the two racing claims must win");
        long running = runRepository.findAll().stream()
                .filter(r -> r.getStatus() == RunStatus.RUNNING).count();
        assertEquals(1, running);
    }

    @Test
    void exhaustedRetriesReachFailedAndNeverRequeue() {
        JobRun run = runService.getOrCreateRun(job, "cron:UTC:20260102T060000", 2);
        for (int attempt = 1; attempt <= 2; attempt++) {
            var claim = claimService.claimDueRun(run.getId(), worker).orElseThrow();
            runService.recordAttemptResult(run.getId(), worker, claim.leaseToken(), claim.fencing(),
                    claim.attemptNumber(), false, null, "boom-" + attempt);
            if (attempt < 2) {
                // Failure acks requeue with backoff; advance past it as the
                // next poll tick would see it (backoff must be honored here —
                // but the FINAL failure must leave nextAttemptAt null, so
                // never touch it after the last attempt).
                setNextAttemptAt(run.getId(), java.time.LocalDateTime.now().minusSeconds(1));
            }
        }
        JobRun done = runRepository.findById(run.getId()).orElseThrow();
        assertEquals(RunStatus.EXHAUSTED, done.getStatus());
        assertNull(done.getNextAttemptAt());
        assertEquals(2, attemptRepository.findByRunIdOrderByAttemptNumberAsc(run.getId()).size());
        // Nothing left to claim or poll: the run is out of the due set forever.
        assertTrue(claimService.claimDueRun(run.getId(), worker).isEmpty());
        assertTrue(runService.dueRetries(java.time.LocalDateTime.now().plusHours(1), 10).stream()
                .noneMatch(r -> r.getId().equals(run.getId())));
    }

    @Test
    void renewedLeaseIsNotStolenByReconciler() {
        JobRun run = runService.getOrCreateRun(job, "cron:UTC:20260102T030000", 4);
        var claim = claimService.claimDueRun(run.getId(), worker).orElseThrow();
        // Worker renews mid-execution (what LeaseRenewer does on every tick).
        assertTrue(claimService.renewLease(run.getId(), claim.leaseToken()));

        reconciler().reconcile();

        JobRun still = runRepository.findById(run.getId()).orElseThrow();
        assertEquals(RunStatus.RUNNING, still.getStatus());
        assertEquals(claim.leaseToken(), still.getLeaseToken());
        assertTrue(attemptRepository.findByRunIdOrderByAttemptNumberAsc(run.getId()).isEmpty());
    }
}

