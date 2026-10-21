package com.scholarmba.robotrunner.config;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Configuration
public class RunnerConfiguration {

    @Bean(destroyMethod = "shutdown")
    @Qualifier("robotExecutionExecutor")
    Executor robotExecutionExecutor(RobotRunnerProperties properties) {
        int concurrency = properties.getMaxConcurrentExecutions();
        return new ThreadPoolExecutor(
                concurrency,
                concurrency,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(concurrency * 4),
                new ThreadPoolExecutor.AbortPolicy()
        );
    }
}
