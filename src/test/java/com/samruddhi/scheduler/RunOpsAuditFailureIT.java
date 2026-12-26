package com.samruddhi.scheduler;

import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.ScheduleType;
import com.samruddhi.scheduler.repository.JobAttemptRepository;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.service.AuditService;
import com.samruddhi.scheduler.service.RunOpsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest
@ActiveProfiles("test")
@EnabledIfSystemProperty(named = "ci.it", matches = "true")
class RunOpsAuditFailureIT {

    @Autowired RunOpsService runOps;
    @Autowired JobRepository jobRepository;
    @Autowired JobRunRepository runRepository;
    @Autowired JobAttemptRepository attemptRepository;
    @MockitoBean AuditService audit;

    @BeforeEach
    void clean() {
        attemptRepository.deleteAll();
        runRepository.deleteAll();
        jobRepository.deleteAll();
        reset(audit);
    }

    @Test
    void triggerAuditFailureRollsBackRun() {
        Job job = createActiveJob("audit-failure-trigger");
        doThrow(new DataIntegrityViolationException("audit write failed"))
                .when(audit).audit(anyString(), anyString(), anyString(), any(), any());

        assertThrows(DataIntegrityViolationException.class,
                () -> runOps.triggerManual(job.getId(), null, "trigger-key", "admin"));

        assertEquals(0L, runRepository.count());
        verify(audit).audit(eq("admin"), eq("run.trigger"), eq("run"), any(), anyString());
    }

    @Test
    void rerunAuditFailureRollsBackNewRun() {
        Job job = createActiveJob("audit-failure-rerun");
        JobRun source = runRepository.saveAndFlush(JobRun.builder()
                .job(job)
                .occurrenceKey("manual:source")
                .status(RunStatus.FAILED)
                .attemptCount(1)
                .maxAttempts(3)
                .nextAttemptAt(null)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build());
        doAnswer(invocation -> {
            if ("run.rerun".equals(invocation.getArgument(1))) {
                throw new DataIntegrityViolationException("rerun audit write failed");
            }
            return null;
        }).when(audit).audit(anyString(), anyString(), anyString(), any(), any());

        assertThrows(DataIntegrityViolationException.class,
                () -> runOps.rerun(source.getId(), "rerun-key", "admin"));

        assertEquals(1L, runRepository.count());
        verify(audit).audit(eq("admin"), eq("run.rerun"), eq("run"),
                eq(source.getId()), anyString());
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
}
