package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.worker.ApiJobExecutor;
import com.samruddhi.scheduler.worker.DatabaseJobExecutor;
import com.samruddhi.scheduler.worker.JobExecutor;
import com.samruddhi.scheduler.worker.ScriptJobExecutor;
import org.springframework.stereotype.Component;

@Component
public class JobExecutorFactory {

    private final ApiJobExecutor apiJobExecutor;
    private final ScriptJobExecutor scriptJobExecutor;
    private final DatabaseJobExecutor databaseJobExecutor;

    public JobExecutorFactory(
            ApiJobExecutor apiJobExecutor,
            ScriptJobExecutor scriptJobExecutor,
            DatabaseJobExecutor databaseJobExecutor) {

        this.apiJobExecutor = apiJobExecutor;
        this.scriptJobExecutor = scriptJobExecutor;
        this.databaseJobExecutor = databaseJobExecutor;
    }

    public JobExecutor getExecutor(JobType jobType) {

        return switch (jobType) {

            case API -> apiJobExecutor;

            case SCRIPT -> scriptJobExecutor;

            case DATABASE -> databaseJobExecutor;
        };
    }
}