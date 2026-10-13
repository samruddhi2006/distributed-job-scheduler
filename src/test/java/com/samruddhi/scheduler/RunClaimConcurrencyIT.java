package com.samruddhi.scheduler;

import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.entity.WorkerStatus;
import com.samruddhi.scheduler.repository.JobAttemptRepository;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.repository.WorkerRepository;
import com.samruddhi.scheduler.service.JobRunService;
import com.samruddhi.scheduler.service.LeaseClaimService;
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
 * Also validates Flyway V1-V5 against real PostgreSQL on context startup.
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
                .status(WorkerStatus.ACTIVE).build());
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
    void staleAckAfterReclaimRecordsNothing() {
        JobRun run = runService.getOrCreateRun(job, "cron:UTC:20260101T000300", 4);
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
}
