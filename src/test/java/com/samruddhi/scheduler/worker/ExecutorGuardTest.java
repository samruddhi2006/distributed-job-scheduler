package com.samruddhi.scheduler.worker;

import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.exception.WorkerExecutionException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class ExecutorGuardTest {

    @Test
    void scriptDisabledByDefault() {
        ScriptJobExecutor ex = new ScriptJobExecutor(false, "/tmp/job-scripts");
        Job job = Job.builder().name("s").type(JobType.SCRIPT).payload("echo hi").build();
        WorkerExecutionException e = assertThrows(WorkerExecutionException.class, () -> ex.execute(job));
        assertTrue(e.getMessage().contains("disabled"));
    }

    @Test
    void databaseRejectsWrites() {
        DatabaseJobExecutor ex = new DatabaseJobExecutor(mock(org.springframework.jdbc.core.JdbcTemplate.class));
        Job drop = Job.builder().name("d").type(JobType.DATABASE).payload("DROP TABLE jobs").build();
        assertThrows(WorkerExecutionException.class, () -> ex.execute(drop));
        Job del = Job.builder().name("d").type(JobType.DATABASE).payload("DELETE FROM jobs").build();
        assertThrows(WorkerExecutionException.class, () -> ex.execute(del));
    }

    @Test
    void databaseAcceptsSelectValidation() {
        DatabaseJobExecutor ex = new DatabaseJobExecutor(mock(org.springframework.jdbc.core.JdbcTemplate.class));
        assertDoesNotThrow(() -> ex.validateReadOnly("SELECT 1"));
        assertDoesNotThrow(() -> ex.validateReadOnly("WITH x AS (SELECT 1) SELECT * FROM x"));
    }
}
