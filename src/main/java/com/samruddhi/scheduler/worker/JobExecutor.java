package com.samruddhi.scheduler.worker;

import com.samruddhi.scheduler.entity.Job;

public interface JobExecutor {
    /**
     * Executes the job and returns truncated output.
     * @return executor output (already truncated to 64KB by implementations)
     */
    String execute(Job job);
}
