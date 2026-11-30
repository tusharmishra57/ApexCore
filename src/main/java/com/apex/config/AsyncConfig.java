package com.apex.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.interceptor.AsyncUncaughtExceptionHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.support.TaskExecutorAdapter;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.annotation.EnableAsync;

import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/**
 * Configures the async infrastructure to use Java 21 Virtual Threads.
 *
 * <p>All {@code @Async("virtualThreadExecutor")} methods — including the
 * ledger's {@link com.apex.ledger.LedgerService#handleTradeExecutedEvent} —
 * run on virtual threads instead of platform threads, giving us:
 * <ul>
 *   <li>Near-zero overhead per concurrent task (vs. 1MB stack per platform thread)</li>
 *   <li>Automatic yielding on I/O (JDBC, file, network) without blocking the carrier</li>
 *   <li>Millions of concurrent tasks on a t2.micro EC2 instance</li>
 * </ul>
 */
@Configuration
@EnableAsync
public class AsyncConfig implements AsyncConfigurer {

    private static final Logger log = LoggerFactory.getLogger(AsyncConfig.class);

    @Bean(name = "virtualThreadExecutor")
    public AsyncTaskExecutor virtualThreadExecutor() {
        return new TaskExecutorAdapter(Executors.newVirtualThreadPerTaskExecutor());
    }

    @Override
    public Executor getAsyncExecutor() {
        return virtualThreadExecutor();
    }

    /**
     * Global handler for uncaught exceptions in {@code @Async} methods.
     * Without this, exceptions in async event listeners are silently swallowed.
     */
    @Override
    public AsyncUncaughtExceptionHandler getAsyncUncaughtExceptionHandler() {
        return (throwable, method, params) -> {
            log.error("Uncaught exception in @Async method '{}': {}",
                    method.getName(), throwable.getMessage(), throwable);
        };
    }
}
