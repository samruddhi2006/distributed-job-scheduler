package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.entity.Job;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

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

            LocalDateTime lastExecution =
                    job.getLastExecutedAt() != null
                            ? job.getLastExecutedAt()
                            : job.getCreatedAt();

            if (lastExecution == null) {

                log.warn(
                        "Cannot evaluate schedule for job {} because createdAt is null",
                        job.getName()
                );

                return false;
            }

            LocalDateTime nextExecution =
                    cronExpression.next(lastExecution);

            boolean due =
                    nextExecution != null
                            && !nextExecution.isAfter(now);

            log.debug(
                    "Job {} - lastExecution={}, nextExecution={}, now={}, due={}",
                    job.getName(),
                    lastExecution,
                    nextExecution,
                    now,
                    due
            );

            return due;

        } catch (Exception exception) {

            log.error(
                    "Invalid cron expression for job: {}",
                    job.getName(),
                    exception
            );

            return false;
        }
    }
}

