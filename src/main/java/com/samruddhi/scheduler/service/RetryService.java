package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.Job;
import com.samruddhi.scheduler.entity.JobExecution;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;


@Service
public class RetryService {

    private static final Logger log =
            LoggerFactory.getLogger(RetryService.class);


    public boolean canRetry(Job job, JobExecution execution) {

        Integer currentRetry =
                execution.getRetryCount() == null
                        ? 0
                        : execution.getRetryCount();


        boolean allowed =
                currentRetry < job.getMaxRetries();


        log.debug(
                "Retry check for job {} : attempt {} of {} allowed={}",
                job.getName(),
                currentRetry,
                job.getMaxRetries(),
                allowed
        );


        return allowed;
    }


    public int getNextRetryCount(JobExecution execution) {

        Integer currentRetry =
                execution.getRetryCount() == null
                        ? 0
                        : execution.getRetryCount();


        return currentRetry + 1;
    }
}