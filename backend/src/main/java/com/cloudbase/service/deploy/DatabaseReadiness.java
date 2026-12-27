package com.cloudbase.service.deploy;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.DatabaseType;
import com.cloudbase.portainer.ContainerClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;

/**
 * Waits until a database takes connections. Its container runs long before that: on the first start an engine creates
 * its files, and an app that connects meanwhile is refused.
 */
@Component
class DatabaseReadiness {

    private static final Logger log = LoggerFactory.getLogger(DatabaseReadiness.class);
    static final String READY = "cloudbase-ready";
    private static final Duration ASK_TIMEOUT = Duration.ofSeconds(20);
    private static final Duration PAUSE = Duration.ofSeconds(2);

    private final ContainerClient containers;
    private final Duration limit;

    DatabaseReadiness(ContainerClient containers, @Value("${cloudbase.deploy.database-ready-ms:180000}") long limitMs) {
        this.containers = containers;
        this.limit = Duration.ofMillis(limitMs);
    }

    /**
     * @param stillWanted called between two questions; it throws when the deployment is no longer wanted
     * @return false when it runs but does not answer yet: recovering much data takes longer and is no failure
     * @throws RuntimeException when its container stopped, with the reason
     */
    boolean await(ServiceEntity service, String container, Runnable stillWanted) {
        String question = question(typeOf(service)) + " > /dev/null 2>&1 && echo " + READY;
        Instant end = Instant.now().plus(limit);
        do {
            stillWanted.run();
            if (answers(container, question)) {
                return true;
            }
            containers.waitUntilRunning(container, 1, 0).block(ASK_TIMEOUT);
            Mono.delay(PAUSE).block();
        } while (Instant.now().isBefore(end));
        log.warn("{} does not take connections after {}", container, limit);
        return false;
    }

    private boolean answers(String container, String question) {
        try {
            String answer = containers.findId(container).flatMap(id -> containers.exec(id, question)).block(ASK_TIMEOUT);
            return answer != null && answer.contains(READY);
        } catch (RuntimeException e) {
            log.debug("{} could not be asked: {}", container, e.getMessage());
            return false;
        }
    }

    /**
     * Asked over the network address: while Postgres and MySQL prepare their files, a temporary server answers on the
     * local socket only. MongoDB's temporary server answers there too, but is not the container's main process.
     */
    private static String question(DatabaseType type) {
        return switch (type) {
            case POSTGRESQL -> "pg_isready -h 127.0.0.1";
            case MYSQL -> "mysqladmin ping -h 127.0.0.1 --connect-timeout=5 --silent";
            case REDIS -> "redis-cli -h 127.0.0.1 ping";
            case MONGODB -> "[ \"$(cat /proc/1/comm)\" = mongod ] && mongosh --quiet --eval 'db.runCommand({ ping: 1 })'";
        };
    }

    private static DatabaseType typeOf(ServiceEntity service) {
        Object type = service.getSourceDetails() == null ? null : service.getSourceDetails().get("dbType");
        return type == null ? DatabaseType.POSTGRESQL : DatabaseType.valueOf(String.valueOf(type));
    }
}
