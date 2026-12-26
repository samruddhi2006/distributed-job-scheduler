package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.CreateJobRequest;
import com.samruddhi.scheduler.dto.UpdateJobRequest;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.exception.ResourceNotFoundException;
import com.samruddhi.scheduler.repository.JobExecutionRepository;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.repository.JobRunRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class JobServiceTest {

    @Mock JobRepository jobRepository;
    @Mock JobExecutionRepository jobExecutionRepository;
    @Mock JobRunRepository jobRunRepository;
    @Mock AuditService audit;
    @org.mockito.Spy com.samruddhi.scheduler.scheduler.OccurrenceKeyGenerator keys =
            new com.samruddhi.scheduler.scheduler.OccurrenceKeyGenerator();

    @InjectMocks JobService service;

    private Job job() {
        return Job.builder().id(9L).name("j").type(JobType.API)
                .scheduleExpression("0 * * * * *").status(JobStatus.ACTIVE).build();
    }

    @Test
    void deleteJobWithoutHistoryDeletes() {
        when(jobRepository.findById(9L)).thenReturn(Optional.of(job()));
        when(jobExecutionRepository.existsByJobId(9L)).thenReturn(false);
        when(jobRunRepository.existsByJobId(9L)).thenReturn(false);

        service.deleteJob(9L);

        verify(jobRepository).delete(any(Job.class));
    }

    @Test
    void deleteJobWithExecutionHistoryIsRejected() {
        when(jobRepository.findById(9L)).thenReturn(Optional.of(job()));
        when(jobExecutionRepository.existsByJobId(9L)).thenReturn(true);

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> service.deleteJob(9L));
        assertTrue(e.getMessage().contains("pause"));
        verify(jobRepository, never()).delete(any(Job.class));
    }

    @Test
    void deleteJobWithRunHistoryIsRejected() {
        when(jobRepository.findById(9L)).thenReturn(Optional.of(job()));
        when(jobExecutionRepository.existsByJobId(9L)).thenReturn(false);
        when(jobRunRepository.existsByJobId(9L)).thenReturn(true);

        assertThrows(IllegalStateException.class, () -> service.deleteJob(9L));
        verify(jobRepository, never()).delete(any(Job.class));
    }

    @Test
    void staleVersionUpdateIsConflict() {
        Job stored = job();
        stored.setVersion(7L);
        when(jobRepository.findById(9L)).thenReturn(Optional.of(stored));
        UpdateJobRequest request = new UpdateJobRequest();
        request.setName("j");
        request.setType(JobType.API);
        request.setScheduleExpression("0 * * * * *");
        request.setStatus(JobStatus.ACTIVE);
        request.setVersion(6L);

        var ex = assertThrows(com.samruddhi.scheduler.exception.ConflictException.class,
                () -> service.updateJob(9L, request));
        assertTrue(ex.getMessage().contains("another request"));
        verify(jobRepository, never()).save(any(Job.class));
    }

    @Test
    void matchingVersionUpdateProceeds() {
        Job stored = job();
        stored.setVersion(7L);
        when(jobRepository.findById(9L)).thenReturn(Optional.of(stored));
        when(jobRepository.save(any(Job.class))).thenAnswer(i -> i.getArgument(0));
        UpdateJobRequest request = new UpdateJobRequest();
        request.setName("j2");
        request.setType(JobType.API);
        request.setScheduleExpression("0 * * * * *");
        request.setStatus(JobStatus.ACTIVE);
        request.setVersion(7L);

        assertEquals("j2", service.updateJob(9L, request).getName());
    }

    @Test
    void deleteUnknownJob404() {
        when(jobRepository.findById(9L)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.deleteJob(9L));
    }

    @Test
    void createRejectsInvalidTimezone() {
        CreateJobRequest request = new CreateJobRequest();
        request.setName("j");
        request.setType(JobType.API);
        request.setScheduleExpression("0 * * * * *");
        request.setStatus(JobStatus.ACTIVE);
        request.setTimezone("Mars/Olympus");

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> service.createJob(request));
        assertTrue(e.getMessage().contains("timezone"));
        verify(jobRepository, never()).save(any());
    }

    @Test
    void updateRejectsInvalidTimezone() {
        // Validation precedes the lookup, so no repository interaction occurs.
        UpdateJobRequest request = new UpdateJobRequest();
        request.setName("j");
        request.setType(JobType.API);
        request.setScheduleExpression("0 * * * * *");
        request.setStatus(JobStatus.ACTIVE);
        request.setTimezone("not-a-zone");

        assertThrows(IllegalArgumentException.class, () -> service.updateJob(9L, request));
        verify(jobRepository, never()).save(any());
    }

    @Test
    void listJobsHonoursAllowListedSortAndDirection() {
        when(jobRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(job())));
        var pageable = org.mockito.ArgumentCaptor.forClass(Pageable.class);

        service.listJobs(null, null, null, null, null, 0, 10, "name", Sort.Direction.DESC);

        verify(jobRepository).findAll(any(Specification.class), pageable.capture());
        Sort.Order primary = pageable.getValue().getSort().getOrderFor("name");
        assertNotNull(primary);
        assertEquals(Sort.Direction.DESC, primary.getDirection());
        // Deterministic tie-break by id is always appended.
        assertNotNull(pageable.getValue().getSort().getOrderFor("id"));
    }

    @Test
    void listJobsFallsBackToIdForUnknownSortProperty() {
        when(jobRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));
        var pageable = org.mockito.ArgumentCaptor.forClass(Pageable.class);

        service.listJobs(null, null, null, null, null, 0, 10, "secretColumn", null);

        verify(jobRepository).findAll(any(Specification.class), pageable.capture());
        assertEquals("id", pageable.getValue().getSort().iterator().next().getProperty());
        assertEquals(Sort.Direction.ASC,
                pageable.getValue().getSort().iterator().next().getDirection());
    }
}
