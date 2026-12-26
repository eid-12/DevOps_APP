package com.cloudbase.service.deploy;

import jakarta.annotation.PreDestroy;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

/**
 * Threads that run deploys. A few at a time: each pulls an image and starts containers on one shared host. The rest
 * wait as QUEUED. Kept apart from request and scheduler threads, so slow pulls never make the API unresponsive.
 */
@Component
class DeployWorker {

    private static final int PARALLEL_DEPLOYS = 4;
    private static final int MAX_WAITING = 200;

    private final ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
    private volatile boolean stopping;

    DeployWorker() {
        executor.setThreadNamePrefix("deploy-");
        executor.setCorePoolSize(PARALLEL_DEPLOYS);
        executor.setMaxPoolSize(PARALLEL_DEPLOYS);
        executor.setQueueCapacity(MAX_WAITING);
        executor.initialize();
    }

    /** @throws org.springframework.core.task.TaskRejectedException when too many are waiting, or on shutdown */
    void submit(Runnable job) {
        executor.execute(job);
    }

    /** True once the API is shutting down: an interrupted deploy is resumed after the restart, not failed. */
    boolean isStopping() {
        return stopping;
    }

    @PreDestroy
    void stop() {
        stopping = true;
        executor.shutdown();
    }
}
