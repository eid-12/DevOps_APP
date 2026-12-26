package com.cloudbase.service.backup;

import com.cloudbase.entity.BackupEntity;
import com.cloudbase.entity.ProjectEntity;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.BackupKind;
import com.cloudbase.model.BackupStatus;
import com.cloudbase.model.ServiceSourceType;
import com.cloudbase.model.ServiceStatus;
import com.cloudbase.model.UserRole;
import com.cloudbase.repository.BackupRepository;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.service.ContainerRuntimeService;
import com.cloudbase.service.DeploymentEventPublisher;
import com.cloudbase.service.NotificationService;
import com.cloudbase.service.deploy.DeploymentRecorder;
import com.cloudbase.service.deploy.ServiceLocks;
import com.cloudbase.service.support.AccessGuard;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A restore never costs data that was not saved first, and old backups go without taking a good one with them. */
class BackupServiceTest {

    private final AccessGuard access = mock(AccessGuard.class);
    private final BackupRepository backups = mock(BackupRepository.class);
    private final ServiceRepository services = mock(ServiceRepository.class);
    private final BackupHost host = mock(BackupHost.class);
    private final ContainerRuntimeService runtime = mock(ContainerRuntimeService.class);
    private final DeploymentRecorder deployments = mock(DeploymentRecorder.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final TransactionTemplate transactions = new TransactionTemplate(mock(PlatformTransactionManager.class));
    private final ServiceLocks locks = new ServiceLocks();
    private final BackupWorker worker = new BackupWorker(backups, services, host, runtime, deployments,
            mock(DeploymentEventPublisher.class), notifications, locks, transactions);
    private final BackupService service = new BackupService(access, backups, worker, host, locks, transactions);

    private final Map<String, BackupEntity> stored = new HashMap<>();
    private final UserEntity user = UserEntity.builder().id("u").role(UserRole.ADMIN).build();
    private final ServiceEntity app = ServiceEntity.builder().id("s").name("app").sourceType(ServiceSourceType.DOCKER)
            .volumeMountPath("/data").status(ServiceStatus.RUNNING)
            .project(ProjectEntity.builder().id("p").ownerId("u").name("p").build()).build();

    @BeforeEach
    void storage() {
        when(access.service("s", user)).thenReturn(app);
        when(access.lockedService("s")).thenReturn(app);
        when(services.findByIdWithProject("s")).thenReturn(Optional.of(app));
        when(backups.save(any())).thenAnswer(call -> {
            BackupEntity b = call.getArgument(0);
            stored.put(b.getId(), b);
            return b;
        });
        when(backups.findById(anyString())).thenAnswer(call -> Optional.ofNullable(stored.get(call.<String>getArgument(0))));
        when(backups.findByIdAndServiceId(anyString(), anyString())).thenAnswer(call ->
                Optional.ofNullable(stored.get(call.<String>getArgument(0))).filter(b -> b.getServiceId().equals(call.getArgument(1))));
        when(backups.findByServiceIdOrderByCreatedAtDesc("s")).thenAnswer(call -> stored.values().stream()
                .sorted(Comparator.comparing(BackupEntity::getCreatedAt).reversed()).toList());
        when(host.save(any(), any())).thenReturn(42L);
    }

    @AfterEach
    void stop() {
        worker.stop();
    }

    private BackupEntity known(String id, BackupKind kind, BackupStatus status, long age) {
        BackupEntity b = BackupEntity.builder().id(id).serviceId("s").kind(kind).status(status)
                .createdAt(Instant.now().minusSeconds(age)).build();
        stored.put(id, b);
        return b;
    }

    private void waitFor(BackupEntity backup) {
        long end = System.currentTimeMillis() + 5_000;
        while (BackupStatus.BUSY.contains(backup.getStatus()) && System.currentTimeMillis() < end) {
            Thread.onSpinWait();
        }
    }

    @Test
    void aRestoreSavesTheCurrentDataAndStopsTheAppFirst() {
        BackupEntity old = known("bk-old", BackupKind.DAILY, BackupStatus.READY, 100);
        service.restore("s", "bk-old", user);
        verify(notifications, timeout(5_000)).notifyUser(any(), any(), any(), any());
        InOrder order = inOrder(host, runtime);
        order.verify(host).save(any(), any());
        order.verify(runtime).stop(app);
        order.verify(host).restore(app, old);
        order.verify(runtime).start(app);
        assertEquals(BackupStatus.READY, old.getStatus());
        assertNotNull(old.getRestoredAt());
        assertEquals(ServiceStatus.RUNNING, app.getStatus());
        assertTrue(stored.values().stream().anyMatch(b -> b.getKind() == BackupKind.BEFORE_RESTORE && b.getStatus() == BackupStatus.READY));
    }

    @Test
    void withoutASafetyCopyNothingIsReplaced() {
        BackupEntity old = known("bk-old", BackupKind.DAILY, BackupStatus.READY, 100);
        doThrow(new BackupHost.BackupException("disk")).when(host).save(any(), any());
        service.restore("s", "bk-old", user);
        waitFor(old);
        verify(host, never()).restore(any(), any());
        verify(runtime, never()).stop(any());
        assertTrue(old.getMessage().contains("nothing was changed"));
        assertNull(old.getRestoredAt());
    }

    @Test
    void theAppRunsAgainAfterAFailedRestore() {
        BackupEntity old = known("bk-old", BackupKind.DAILY, BackupStatus.READY, 100);
        doThrow(new IllegalStateException("host gone")).when(host).restore(any(), any());
        service.restore("s", "bk-old", user);
        verify(runtime, timeout(5_000)).start(app);
        waitFor(old);
        assertTrue(old.getMessage().contains("newest backup"));
        assertNull(old.getRestoredAt());
    }

    @Test
    void failedAttemptsDoNotPushOutGoodBackups() {
        for (int i = 0; i < 9; i++) known("bk-failed-" + i, BackupKind.DAILY, BackupStatus.FAILED, 10 + i);
        for (int i = 0; i < 9; i++) known("bk-good-" + i, BackupKind.DAILY, BackupStatus.READY, 1000 + i);
        List<String> deleted = new ArrayList<>();
        doAnswer(call -> {
            call.<List<BackupEntity>>getArgument(1).forEach(b -> deleted.add(b.getId()));
            return null;
        }).when(host).delete(any(), any());
        service.create("s", user);
        verify(host, timeout(5_000)).delete(any(), any());
        assertEquals(List.of("bk-good-7", "bk-good-8"), deleted.stream().filter(id -> id.startsWith("bk-good")).sorted().toList());
        assertEquals(6, deleted.stream().filter(id -> id.startsWith("bk-failed")).count());
    }

    @Test
    void hugeBackupsMakeRoomForEachOtherButTwoAlwaysStay() {
        for (int i = 0; i < 4; i++) known("bk-big-" + i, BackupKind.DAILY, BackupStatus.READY, 1000 + i).setSizeBytes(3L << 30);
        List<String> deleted = new ArrayList<>();
        doAnswer(call -> {
            call.<List<BackupEntity>>getArgument(1).forEach(b -> deleted.add(b.getId()));
            return null;
        }).when(host).delete(any(), any());
        service.create("s", user);
        verify(host, timeout(5_000)).delete(any(), any());
        assertEquals(List.of("bk-big-1", "bk-big-2", "bk-big-3"), deleted.stream().sorted().toList());
    }

    @Test
    void oneAccountCannotHoldEveryDownload() throws IOException {
        List<Integer> refused = new ArrayList<>();
        BackupService.Download other = new BackupService.Download("someone-else", "b", 0, out -> { });
        BackupService.Download third = new BackupService.Download("u", "a", 0, out -> { });
        BackupService.Download second = new BackupService.Download("u", "a", 0, out -> {
            refused.add(assertThrows(ResponseStatusException.class, () -> service.send(third, out)).getStatusCode().value());
            service.send(other, out);
        });
        service.send(new BackupService.Download("u", "a", 0, out -> service.send(second, out)), new ByteArrayOutputStream());
        assertEquals(List.of(429), refused);
        service.send(third, new ByteArrayOutputStream()); // the places are free again
    }

    @Test
    void whatCannotBeBackedUpIsRefused() {
        app.setVolumeMountPath(null);
        assertEquals(400, assertThrows(ResponseStatusException.class, () -> service.create("s", user)).getStatusCode().value());
        app.setSourceType(ServiceSourceType.DATABASE);
        app.setStatus(ServiceStatus.STOPPED);
        assertEquals(409, assertThrows(ResponseStatusException.class, () -> service.create("s", user)).getStatusCode().value());
        app.setStatus(ServiceStatus.RUNNING);
        when(backups.existsByServiceIdAndStatusIn(any(), any())).thenReturn(true);
        assertEquals(409, assertThrows(ResponseStatusException.class, () -> service.create("s", user)).getStatusCode().value());
    }

    @Test
    void aBackupOfAnotherServiceIsNotFound() {
        known("bk-foreign", BackupKind.MANUAL, BackupStatus.READY, 1).setServiceId("other");
        assertEquals(404, assertThrows(ResponseStatusException.class, () -> service.download("s", "bk-foreign", user)).getStatusCode().value());
        assertEquals(404, assertThrows(ResponseStatusException.class, () -> service.restore("s", "bk-foreign", user)).getStatusCode().value());
        assertEquals(404, assertThrows(ResponseStatusException.class, () -> service.delete("s", "bk-foreign", user)).getStatusCode().value());
    }

    @Test
    void workCutOffByARestartIsClosed() {
        BackupEntity making = known("bk-a", BackupKind.DAILY, BackupStatus.RUNNING, 1);
        BackupEntity restoring = known("bk-b", BackupKind.DAILY, BackupStatus.RESTORING, 2);
        when(backups.findByStatusIn(BackupStatus.BUSY)).thenReturn(List.of(making, restoring));
        when(deployments.inFlight("s")).thenReturn(List.of());
        worker.endInterrupted();
        assertEquals(BackupStatus.FAILED, making.getStatus());
        assertEquals(BackupStatus.READY, restoring.getStatus());
        verify(services).updateStatusIfUnchanged("s", ServiceStatus.DEPLOYING, ServiceStatus.RUNNING);
    }
}
