package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.entity.Job;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDateTime;

@Component
public class ScheduleEvaluator {

    private static final Logger log =
            LoggerFactory.getLogger(ScheduleEvaluator.class);

    public boolean isDue(Job job) {

        try {

            CronExpression cronExpression =
                    CronExpression.parse(
                            job.getScheduleExpression()
                    );


            LocalDateTime now =
                    LocalDateTime.now();


            LocalDateTime nextExecution =
                    cronExpression.next(
                            job.getLastExecutedAt() != null
                                    ? job.getLastExecutedAt()
                                    : now.minusSeconds(1)
                    );


            return nextExecution != null
                    && !nextExecution.isAfter(now);


        } catch(Exception exception){

            log.error(
                    "Invalid cron expression for job: {}",
                    job.getName()
            );

            return false;
        }
    }
}