package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.PublicStatus;
import com.samruddhi.scheduler.entity.RunStatus;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StatusMapperTest {

    @Test
    void queuedMapsToPendingOrRetryingByAttemptCount() {
        assertEquals(PublicStatus.PENDING, StatusMapper.toPublic(RunStatus.QUEUED, 0));
        assertEquals(PublicStatus.PENDING, StatusMapper.toPublic(RunStatus.QUEUED, null));
        assertEquals(PublicStatus.RETRYING, StatusMapper.toPublic(RunStatus.QUEUED, 2));
    }

    @Test
    void terminalRunStatusesMapToNormalizedVocabulary() {
        assertEquals(PublicStatus.RUNNING, StatusMapper.toPublic(RunStatus.RUNNING, 1));
        assertEquals(PublicStatus.COMPLETED, StatusMapper.toPublic(RunStatus.SUCCEEDED, 1));
        assertEquals(PublicStatus.FAILED, StatusMapper.toPublic(RunStatus.FAILED, 1));
        assertEquals(PublicStatus.FAILED, StatusMapper.toPublic(RunStatus.EXHAUSTED, 4));
        assertEquals(PublicStatus.CANCELLED, StatusMapper.toPublic(RunStatus.CANCELLED, 1));
        assertNull(StatusMapper.toPublic((RunStatus) null, 0));
    }

    @Test
    void jobStatusesMapToNormalizedVocabulary() {
        assertEquals(PublicStatus.PENDING, StatusMapper.toPublic(JobStatus.ACTIVE));
        assertEquals(PublicStatus.PENDING, StatusMapper.toPublic(JobStatus.PAUSED));
        assertEquals(PublicStatus.COMPLETED, StatusMapper.toPublic(JobStatus.COMPLETED));
        assertEquals(PublicStatus.FAILED, StatusMapper.toPublic(JobStatus.FAILED));
        assertNull(StatusMapper.toPublic((JobStatus) null));
    }

    @Test
    void jobFilterMapsOnlyMeaningfulStatuses() {
        assertEquals(List.of(JobStatus.ACTIVE, JobStatus.PAUSED),
                StatusMapper.jobStatusesFor(PublicStatus.PENDING));
        assertEquals(List.of(JobStatus.COMPLETED),
                StatusMapper.jobStatusesFor(PublicStatus.COMPLETED));
        assertTrue(StatusMapper.jobStatusesFor(PublicStatus.RUNNING).isEmpty());
        assertTrue(StatusMapper.jobStatusesFor(PublicStatus.RETRYING).isEmpty());
        assertTrue(StatusMapper.jobStatusesFor(PublicStatus.CANCELLED).isEmpty());
    }
}
