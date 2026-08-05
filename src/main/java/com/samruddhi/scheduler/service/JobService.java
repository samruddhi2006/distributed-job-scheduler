package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.CreateJobRequest;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.repository.JobRepository;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class JobService {
    private final JobRepository jobRepository;

    public JobService(JobRepository jobRepository){
        this.jobRepository = jobRepository;
    }

    public Job createJob(Job job){
        return jobRepository.save(job);
    }

    public List<Job> getAllJobs(){
        return jobRepository.findAll();
    }

    public Job getJobById(Long id){
        return jobRepository.findById(id).orElse(null);
    }

    public void deleteJob(Long id){
        jobRepository.deleteById(id);
    }

    public Job createJob(CreateJobRequest request){
        Job job = Job.builder()
                .name(request.getName())
                .description(request.getDescription())
                .type(request.getType())
                .scheduleExpression(request.getScheduleExpression())
                .status(request.getStatus())
                .build();

        return jobRepository.save(job);
    }
}
