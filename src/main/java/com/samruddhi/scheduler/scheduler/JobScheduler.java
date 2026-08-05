package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.repository.JobRepository;
import com.samruddhi.scheduler.service.JobExecutionService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class JobScheduler {


    private final JobRepository jobRepository;

    private final JobExecutionService jobExecutionService;


    public JobScheduler(JobRepository jobRepository, JobExecutionService jobExecutionService) {
        this.jobRepository = jobRepository;
        this.jobExecutionService = jobExecutionService;
    }


    @Scheduled(fixedDelay = 60000)
    public void runScheduler() {


        System.out.println(
                "Scheduler started..."
        );


        List<Job> activeJobs =
                jobRepository.findByStatus(JobStatus.ACTIVE);


        System.out.println(
                "Active jobs found: "
                        + activeJobs.size()
        );


        for (Job job : activeJobs) {


            System.out.println(
                    "Creating execution for job: "
                            + job.getName()
            );


            jobExecutionService.createExecution(job);

        }
    }
}