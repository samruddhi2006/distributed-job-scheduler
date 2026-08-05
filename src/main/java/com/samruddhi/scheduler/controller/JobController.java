package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.CreateJobRequest;
import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.service.JobService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/jobs")
public class JobController {

    private final JobService jobService;

    public JobController(JobService jobService){
        this.jobService = jobService;
    }

    @PostMapping
    public Job createJob(@Valid @RequestBody CreateJobRequest request){
        return jobService.createJob(request);
    }

    @GetMapping
    public List<Job> getAllJobs(){
        return jobService.getAllJobs();
    }

    @GetMapping("/{id}")
    public Job getJobById(@PathVariable Long id){
        return jobService.getJobById(id);
    }
}
