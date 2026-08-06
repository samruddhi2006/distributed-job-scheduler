package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.CreateJobRequest;
import com.samruddhi.scheduler.dto.JobResponse;
import com.samruddhi.scheduler.dto.UpdateJobRequest;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.exception.ResourceNotFoundException;
import com.samruddhi.scheduler.repository.JobRepository;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class JobService {
    private final JobRepository jobRepository;

    public JobService(JobRepository jobRepository){
        this.jobRepository = jobRepository;
    }

//    public Job createJob(Job job){
//        return jobRepository.save(job);
//    }

    public List<JobResponse> getAllJobs() {

        return jobRepository.findAll()
                .stream()
                .map(this::mapToResponse)
                .toList();
    }
    public JobResponse getJobById(Long id) {

        Job job = jobRepository.findById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Job not found with id " + id
                        )
                );

        return mapToResponse(job);
    }

    public void deleteJob(Long id){

        Job job = jobRepository.findById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Job not found with id " + id
                        )
                );

        jobRepository.delete(job);
    }

    public JobResponse pauseJob(Long id){

        Job job = jobRepository.findById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Job not found with id " + id
                        )
                );

        job.setStatus(JobStatus.PAUSED);

        return mapToResponse(jobRepository.save(job));
    }

    public JobResponse resumeJob(Long id){

        Job job = jobRepository.findById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Job not found with id " + id
                        )
                );

        job.setStatus(JobStatus.ACTIVE);

        return mapToResponse(jobRepository.save(job));
    }

    public JobResponse createJob(CreateJobRequest request) {

        Job job = Job.builder()
                .name(request.getName())
                .description(request.getDescription())
                .type(request.getType())
                .scheduleExpression(request.getScheduleExpression())
                .status(request.getStatus())
                .maxRetries(
                        request.getMaxRetries() != null
                                ? request.getMaxRetries()
                                : 3
                )
                .retryDelaySeconds(
                        request.getRetryDelaySeconds() != null
                                ? request.getRetryDelaySeconds()
                                : 60
                )
                .build();

        Job savedJob = jobRepository.save(job);

        return mapToResponse(savedJob);
    }

    public JobResponse updateJob(Long id, UpdateJobRequest request) {

        Job job = jobRepository.findById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Job not found with id " + id
                        )
                );

        job.setName(request.getName());
        job.setDescription(request.getDescription());
        job.setType(request.getType());
        job.setScheduleExpression(request.getScheduleExpression());
        job.setMaxRetries(
                request.getMaxRetries()
        );

        job.setRetryDelaySeconds(
                request.getRetryDelaySeconds()
        );
        job.setStatus(request.getStatus());

        Job updatedJob = jobRepository.save(job);

        return mapToResponse(updatedJob);
    }

    private JobResponse mapToResponse(Job job) {

        return JobResponse.builder()
                .id(job.getId())
                .name(job.getName())
                .description(job.getDescription())
                .type(job.getType())
                .scheduleExpression(job.getScheduleExpression())
                .status(job.getStatus())
                .maxRetries(job.getMaxRetries())
                .retryDelaySeconds(job.getRetryDelaySeconds())
                .createdAt(job.getCreatedAt())
                .updatedAt(job.getUpdatedAt())
                .build();
    }
}
