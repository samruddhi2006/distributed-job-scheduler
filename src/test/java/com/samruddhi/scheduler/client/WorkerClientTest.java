package com.samruddhi.scheduler.client;

import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.repository.JobRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.client.RestClient;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

/**
 * Dispatch-call timeouts must cover the job's own execution timeout plus a
 * dispatch margin (Phase 4 finding: a fixed 10 s read timeout turned every
 * long execution into a phantom transport failure and wedged runs in
 * reconcile loops).
 */
@ExtendWith(MockitoExtension.class)
class WorkerClientTest {

    @Mock JobRepository jobRepository;

    private WorkerClient client() {
        return new WorkerClient(RestClient.builder(), jobRepository, "token", 3000, "http");
    }

    @Test
    void readTimeoutCoversJobTimeoutPlusMargin() {
        assertEquals(150, WorkerClient.readTimeoutFor(120));
        assertEquals(60, WorkerClient.readTimeoutFor(30));
        assertEquals(60, WorkerClient.readTimeoutFor(10));
    }

    @Test
    void invalidTimeoutFallsBackToDefault() {
        assertEquals(60, WorkerClient.readTimeoutFor(null));
        assertEquals(60, WorkerClient.readTimeoutFor(0));
        assertEquals(60, WorkerClient.readTimeoutFor(-5));
    }

    @Test
    void readTimeoutForJobLoadsJobTimeout() {
        when(jobRepository.findById(9L)).thenReturn(Optional.of(
                Job.builder().id(9L).name("j").timeoutSeconds(120).build()));
        assertEquals(150, client().readTimeoutForJob(9L));
    }

    @Test
    void readTimeoutForMissingJobFallsBack() {
        when(jobRepository.findById(9L)).thenReturn(Optional.empty());
        assertEquals(60, client().readTimeoutForJob(9L));
    }
}
