package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.JobExecutionResponse;
import com.samruddhi.scheduler.entity.Job;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RetryServiceTest {

    private final RetryService retryService = new RetryService();

    private Job job(Integer maxRetries) {
        return Job.builder().name("j").maxRetries(maxRetries).build();
    }

    private JobExecutionResponse exec(Integer retryCount) {
        return JobExecutionResponse.builder().retryCount(retryCount).build();
    }

    @Test
    void allowsRetryBelowMax() {
        assertTrue(retryService.canRetry(job(3), exec(0)));
        assertTrue(retryService.canRetry(job(3), exec(2)));
    }

    @Test
    void deniesRetryAtMax() {
        assertFalse(retryService.canRetry(job(3), exec(3)));
        assertFalse(retryService.canRetry(job(3), exec(4)));
    }

    @Test
    void nullRetryCountTreatedAsZero() {
        assertTrue(retryService.canRetry(job(1), exec(null)));
    }

    @Test
    void nullMaxRetriesTreatedAsZero() {
        assertFalse(retryService.canRetry(job(null), exec(0)));
    }

    @Test
    void nextRetryCountIncrements() {
        assertEquals(1, retryService.getNextRetryCount(exec(0)));
        assertEquals(4, retryService.getNextRetryCount(exec(3)));
    }
}
