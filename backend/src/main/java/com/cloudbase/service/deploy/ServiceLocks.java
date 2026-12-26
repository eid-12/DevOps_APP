package com.cloudbase.service.deploy;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Lets only one job at a time touch a service's containers. Without it a deploy that was just cancelled could still
 * be creating the stack while a delete removes it, leaving a container nobody tracks. In memory: one API instance.
 */
@Component
public class ServiceLocks {

    private static final Duration MAX_WAIT = Duration.ofSeconds(30);

    private final Map<String, ReentrantLock> locks = new ConcurrentHashMap<>();

    /** Waits as long as needed; for background jobs. */
    public void run(String serviceId, Runnable job) {
        ReentrantLock lock = lockOf(serviceId);
        lock.lock();
        try {
            job.run();
        } finally {
            lock.unlock();
        }
    }

    /** Holds all given services; for requests, which give up with 409 rather than hang. */
    public void runExclusively(Collection<String> serviceIds, Runnable job) {
        Deque<ReentrantLock> held = new ArrayDeque<>();
        try {
            for (String id : serviceIds.stream().sorted().toList()) { // one order everywhere, so no deadlock
                ReentrantLock lock = lockOf(id);
                if (!lock.tryLock(MAX_WAIT.toMillis(), TimeUnit.MILLISECONDS)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT,
                            "A deploy or backup of this service is still finishing. Try again in a minute.");
                }
                held.push(lock);
            }
            job.run();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Interrupted. Please try again.");
        } finally {
            held.forEach(ReentrantLock::unlock);
        }
    }

    private ReentrantLock lockOf(String serviceId) {
        return locks.computeIfAbsent(serviceId, id -> new ReentrantLock());
    }
}
