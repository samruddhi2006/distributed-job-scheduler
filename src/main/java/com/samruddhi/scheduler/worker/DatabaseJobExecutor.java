package com.samruddhi.scheduler.worker;

import com.samruddhi.scheduler.entity.Job;
import org.springframework.stereotype.Component;

@Component
public class DatabaseJobExecutor implements JobExecutor {

    @Override
    public void execute(Job job) {

        System.out.println(
                "Executing DATABASE job: " + job.getName()
        );
    }
}