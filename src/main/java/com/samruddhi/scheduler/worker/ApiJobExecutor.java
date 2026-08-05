package com.samruddhi.scheduler.worker;

import com.samruddhi.scheduler.entity.Job;
import org.springframework.stereotype.Component;

@Component
public class ApiJobExecutor implements JobExecutor{

    @Override
    public void execute(Job job){

        System.out.println("Executing API job: " + job.getName());
    }
}
