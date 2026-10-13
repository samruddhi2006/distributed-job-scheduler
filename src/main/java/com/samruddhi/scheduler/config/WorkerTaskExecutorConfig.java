package com.samruddhi.scheduler.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

@Configuration
public class WorkerTaskExecutorConfig {

    @Bean(name = "workerTaskExecutor")
    public Executor workerTaskExecutor(
            @Value("${worker.executor.core-size:4}") int coreSize,
            @Value("${worker.executor.max-size:8}") int maxSize,
            @Value("${worker.executor.queue-capacity:100}") int queueCapacity) {

        ThreadPoolTaskExecutor executor =
                new ThreadPoolTaskExecutor();

        executor.setCorePoolSize(coreSize);
        executor.setMaxPoolSize(maxSize);
        executor.setQueueCapacity(queueCapacity);

        executor.setThreadNamePrefix("worker-executor-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);

        executor.initialize();

        return executor;
    }
}

