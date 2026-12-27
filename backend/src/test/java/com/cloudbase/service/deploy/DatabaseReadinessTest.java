package com.cloudbase.service.deploy;

import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.model.DatabaseType;
import com.cloudbase.portainer.ContainerClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import reactor.core.publisher.Mono;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DatabaseReadinessTest {

    private static final Runnable WANTED = () -> { };

    private final ContainerClient containers = mock(ContainerClient.class);
    private final DatabaseReadiness readiness = new DatabaseReadiness(containers, 0);

    private static ServiceEntity database(DatabaseType type) {
        return ServiceEntity.builder().id("s").sourceDetails(Map.of("dbType", type.name())).build();
    }

    @BeforeEach
    void aRunningContainer() {
        when(containers.findId("cb-s")).thenReturn(Mono.just("id"));
        when(containers.waitUntilRunning(any(), anyInt(), anyLong())).thenReturn(Mono.empty());
    }

    @ParameterizedTest
    @EnumSource(DatabaseType.class)
    void everyEngineCanBeAsked(DatabaseType type) {
        when(containers.exec(eq("id"), contains(DatabaseReadiness.READY))).thenReturn(Mono.just("cloudbase-ready\n"));
        assertTrue(readiness.await(database(type), "cb-s", WANTED));
    }

    @Test
    void aDatabaseThatOnlyRunsIsNotReady() {
        when(containers.exec(any(), any())).thenReturn(Mono.just(""));
        assertFalse(readiness.await(database(DatabaseType.MYSQL), "cb-s", WANTED));
    }

    @Test
    void aStoppedContainerEndsTheWaitWithItsReason() {
        when(containers.exec(any(), any())).thenReturn(Mono.error(new IllegalStateException("Container is exited")));
        when(containers.waitUntilRunning(any(), anyInt(), anyLong()))
                .thenReturn(Mono.error(new IllegalStateException("Container is exited (exit code 1)")));
        RuntimeException error = assertThrows(RuntimeException.class,
                () -> readiness.await(database(DatabaseType.POSTGRESQL), "cb-s", WANTED));
        assertEquals("Container is exited (exit code 1)", error.getMessage());
    }

    @Test
    void aCancelledDeployStopsAsking() {
        assertThrows(IllegalStateException.class, () -> readiness.await(database(DatabaseType.REDIS), "cb-s", () -> {
            throw new IllegalStateException("cancelled");
        }));
        verify(containers, never()).exec(any(), any());
    }
}
