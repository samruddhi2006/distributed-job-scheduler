package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.JobExecutionResponse;
import com.samruddhi.scheduler.entity.Job;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;


@Service
public class RetryService {

    private static final Logger log =
            LoggerFactory.getLogger(RetryService.class);


    public boolean canRetry(
            Job job,
            JobExecutionResponse execution) {


        Integer currentRetry =
                execution.getRetryCount() == null
                        ? 0
                        : execution.getRetryCount();

        int maxRetries = job.getMaxRetries() == null ? 0 : Math.max(0, job.getMaxRetries());

        boolean allowed =
                currentRetry < maxRetries;


        log.debug(
                "Retry check for job {} : attempt {} of {} allowed={}",
                job.getName(),
                currentRetry,
                job.getMaxRetries(),
                allowed
        );


        return allowed;
    }



    public int getNextRetryCount(
            JobExecutionResponse execution) {


        Integer currentRetry =
                execution.getRetryCount() == null
                        ? 0
                        : execution.getRetryCount();


        return currentRetry + 1;
    }

}