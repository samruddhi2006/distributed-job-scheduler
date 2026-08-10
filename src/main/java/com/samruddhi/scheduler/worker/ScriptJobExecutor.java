package com.samruddhi.scheduler.worker;

import com.samruddhi.scheduler.entity.Job;
import org.springframework.stereotype.Component;

@Component
public class ScriptJobExecutor implements JobExecutor {

    @Override
    public void execute(Job job) {

        System.out.println(
                "Executing SCRIPT job: " + job.getName()
        );
    }
}
