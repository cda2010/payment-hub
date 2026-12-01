package com.gateway.payment.common.config;

import org.flowable.job.service.impl.asyncexecutor.AsyncJobExecutorConfiguration;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.time.Duration;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

@Configuration
@EnableAsync
public class GatewayAsyncConfig {

    /**
     * Remplace le pool Flowable de 8 fils. Les étapes après Confirmer y tournent.
     */
    @Bean(name = "taskExecutor")
    AsyncTaskExecutor taskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(128);
        executor.setMaxPoolSize(128);
        executor.setQueueCapacity(4_000);
        executor.setThreadNamePrefix("flowable-job-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.initialize();
        return executor;
    }

    @Bean
    BeanPostProcessor flowableJobAcquireTuning() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof AsyncJobExecutorConfiguration configuration
                        && beanName.startsWith("processAsyncExecutor")) {
                    configuration.setDefaultAsyncJobAcquireWaitTime(Duration.ofMillis(10));
                    configuration.setGlobalAcquireLockEnabled(false);
                    configuration.setMaxAsyncJobsDuePerAcquisition(256);
                }
                return bean;
            }
        };
    }

    @Bean(name = "paymentAuditExecutor")
    Executor paymentAuditExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(32);
        executor.setQueueCapacity(20_000);
        executor.setThreadNamePrefix("payment-audit-");
        executor.initialize();
        return executor;
    }

    @Bean(name = "paymentFollowUpExecutor")
    Executor paymentFollowUpExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(2_000);
        executor.setThreadNamePrefix("payment-suivi-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.initialize();
        return executor;
    }
}
