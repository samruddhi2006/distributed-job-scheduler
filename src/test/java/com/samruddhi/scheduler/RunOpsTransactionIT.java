package com.samruddhi.scheduler;

import com.samruddhi.scheduler.entity.AuditEvent;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.ScheduleType;
import com.samruddhi.scheduler.repository.AuditEventRepository;
import com.samruddhi.scheduler.repository.JobAttemptRepository;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.service.RunOpsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
@EnabledIfSystemProperty(named = "ci.it", matches = "true")
class RunOpsTransactionIT {

    @Autowired RunOpsService runOps;
    @Autowired JobRepository jobRepository;
    @Autowired JobRunRepository runRepository;
    @Autowired AuditEventRepository auditRepository;
    @Autowired JobAttemptRepository attemptRepository;

    @BeforeEach
    void clean() {
        attemptRepository.deleteAll();
        auditRepository.deleteAll();
        runRepository.deleteAll();
        jobRepository.deleteAll();
    }

    @Test
    void successfulTriggerAndRerunWriteAuditEvents() {
        Job job = createActiveJob("transaction-audit");
        var triggered = runOps.triggerManual(job.getId(), null, "trigger-key", "admin");
        assertTrue(triggered.created());
        assertAuditAction("run.trigger", triggered.run().getId());

        JobRun source = runRepository.findById(triggered.run().getId()).orElseThrow();
        source.setStatus(RunStatus.FAILED);
        source.setAttemptCount(1);
        source.setMaxAttempts(3);
        runRepository.saveAndFlush(source);

        var rerun = runOps.rerun(source.getId(), "rerun-key", "admin");
        assertTrue(rerun.created());
        assertAuditAction("run.trigger", rerun.run().getId());
        assertAuditAction("run.rerun", source.getId());
    }

    @Test
    void concurrentTriggerWithSameKeyReturnsOneCreatedAndOneReplay() throws Exception {
        Job job = createActiveJob("concurrent-trigger");
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            CompletableFuture<RunOpsService.Triggered> first =
                    CompletableFuture.supplyAsync(
                            () -> runOps.triggerManual(job.getId(), null, "same-key", "admin"),
                            executor);
            CompletableFuture<RunOpsService.Triggered> second =
                    CompletableFuture.supplyAsync(
                            () -> runOps.triggerManual(job.getId(), null, "same-key", "admin"),
                            executor);

            var results = List.of(first.get(), second.get());
            assertEquals(1, results.stream().filter(RunOpsService.Triggered::created).count());
            assertEquals(1, results.stream().filter(r -> !r.created()).count());
            assertEquals(results.get(0).run().getId(), results.get(1).run().getId());
            assertEquals(1, auditRepository.findAll().stream()
                    .filter(e -> "run.trigger".equals(e.getAction())).count());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void detachedRunResponseCanReadJobAndOwnerAfterTransaction() {
        Job job = createActiveJob("detached-response");
        JobRun run = runRepository.saveAndFlush(JobRun.builder()
                .job(job)
                .occurrenceKey("manual:detached")
                .status(RunStatus.SUCCEEDED)
                .attemptCount(1)
                .maxAttempts(3)
                .nextAttemptAt(null)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build());

        JobRun loaded = runOps.getRun(run.getId());
        var response = runOps.toResponse(loaded);

        assertEquals(job.getId(), response.getJobId());
        assertEquals(job.getName(), response.getJobName());
        assertEquals(RunStatus.SUCCEEDED, loaded.getStatus());
    }

    private Job createActiveJob(String name) {
        return jobRepository.saveAndFlush(Job.builder()
                .name(name)
                .type(JobType.API)
                .scheduleType(ScheduleType.CRON)
                .scheduleExpression("0 * * * * *")
                .status(JobStatus.ACTIVE)
                .maxRetries(3)
                .retryDelaySeconds(60)
                .timezone("UTC")
                .allowOverlap(false)
                .payloadVersion(1)
                .timeoutSeconds(30)
                .priority(5)
                .scheduleGeneration(0L)
                .build());
    }

    private void assertAuditAction(String action, Long resourceId) {
        assertTrue(auditRepository.findAll().stream()
                .anyMatch(e -> action.equals(e.getAction())
                        && resourceId.toString().equals(e.getResourceId())));
    }
}
