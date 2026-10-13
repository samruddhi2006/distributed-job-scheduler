package com.samruddhi.scheduler.worker;

import tools.jackson.databind.json.JsonMapper;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.exception.WorkerExecutionException;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.*;

class ApiJobExecutorTest {

    private ApiJobExecutor executor(String allowlist) {
        return new ApiJobExecutor(RestClient.builder(), JsonMapper.builder().build(), allowlist);
    }

    private Job job(String payload) {
        return Job.builder().name("api").type(JobType.API).payload(payload).timeoutSeconds(5).build();
    }

    @Test
    void rejectsMissingUrl() {
        ApiJobExecutor ex = executor("");
        assertThrows(WorkerExecutionException.class, () -> ex.execute(job("{}")));
        assertThrows(WorkerExecutionException.class, () -> ex.execute(job(null)));
    }

    @Test
    void blocksMetadataAddress() {
        ApiJobExecutor ex = executor("");
        assertThrows(WorkerExecutionException.class,
                () -> ex.execute(job("{\"url\":\"http://169.254.169.254/latest\"}")));
    }

    @Test
    void blocksInternalWhenNotAllowlisted() {
        ApiJobExecutor ex = executor("");
        assertThrows(WorkerExecutionException.class,
                () -> ex.execute(job("{\"url\":\"http://localhost:8080/x\"}")));
    }

    @Test
    void enforcesAllowlist() {
        ApiJobExecutor ex = executor("api.example.com");
        // Must not throw on validation path; call fails at network but with API-call wrapper,
        // not allowlist rejection. Use validateUrl directly for determinism.
        assertThrows(WorkerExecutionException.class, () -> ex.validateUrl("http://evil.example.com/x"));
        assertDoesNotThrow(() -> ex.validateUrl("https://api.example.com/x"));
    }

    @Test
    void rejectsNonHttpScheme() {
        ApiJobExecutor ex = executor("");
        assertThrows(WorkerExecutionException.class, () -> ex.validateUrl("ftp://example.com/x"));
    }
}
