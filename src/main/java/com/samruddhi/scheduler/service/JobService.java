package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.CreateJobRequest;
import com.samruddhi.scheduler.dto.JobResponse;
import com.samruddhi.scheduler.entity.Job;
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
        jobRepository.deleteById(id);
    }

    public JobResponse createJob(CreateJobRequest request) {

        Job job = Job.builder()
                .name(request.getName())
                .description(request.getDescription())
                .type(request.getType())
                .scheduleExpression(request.getScheduleExpression())
                .status(request.getStatus())
                .build();

        Job savedJob = jobRepository.save(job);

        return mapToResponse(savedJob);
    }

    private JobResponse mapToResponse(Job job) {
        return JobResponse.builder()
                .id(job.getId())
                .name(job.getName())
                .description(job.getDescription())
                .type(job.getType())
                .scheduleExpression(job.getScheduleExpression())
                .status(job.getStatus())
                .createdAt(job.getCreatedAt())
                .updatedAt(job.getUpdatedAt())
                .build();
    }
}
