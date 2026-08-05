package com.samruddhi.scheduler.worker;

import com.samruddhi.scheduler.entity.Job;

public interface JobExecutor {
    void execute(Job job);
}
