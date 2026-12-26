package com.cloudbase.service;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import org.springframework.web.server.ResponseStatusException;
import com.cloudbase.entity.ServiceEntity;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.UserRole;
import com.cloudbase.repository.DeploymentRepository;
import com.cloudbase.repository.ProjectRepository;
import com.cloudbase.repository.ServiceRepository;
import com.cloudbase.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Quota checks lock the owner row before reading usage, so concurrent requests cannot both pass. */
class PlanQuotaLockTest {

    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final ServiceRepository services = mock(ServiceRepository.class);
    private final PlanQuotaService quota = new PlanQuotaService(projects, services,
            mock(DeploymentRepository.class), users);

    private UserEntity user(UserRole role) {
        UserEntity u = new UserEntity();
        u.setId("u1");
        u.setRole(role);
        when(users.lockById("u1")).thenReturn(Optional.of(u));
        return u;
    }

    @Test
    void addServiceLocksTheOwnerBeforeReadingUsage() {
        quota.requireRoomFor(user(UserRole.USER), 512, 0, 100);
        InOrder order = inOrder(users, services);
        order.verify(users).lockById("u1");
        order.verify(services).findByOwnerIdWithProject("u1");
    }

    @Test
    void quotaIncreaseLocksTheOwnerBeforeReadingUsage() {
        quota.requireRoomFor(user(UserRole.USER), 256, 0, 0);
        InOrder order = inOrder(users, services);
        order.verify(users).lockById("u1");
        order.verify(services).findByOwnerIdWithProject("u1");
    }

    @Test
    void adminsAreNotLocked() {
        quota.requireRoomFor(user(UserRole.ADMIN), 512, 0, 100);
        verify(users, never()).lockById("u1");
    }

    private void reserved(int memoryMb) {
        when(services.findByOwnerIdWithProject("u1")).thenReturn(List.of(
                ServiceEntity.builder().id("s1").quotaMemoryMb(memoryMb).build()));
    }

    private int refusal(Runnable change) {
        return assertThrows(ResponseStatusException.class, change::run).getStatusCode().value();
    }

    @Test
    void theLastMegabyteFitsAndTheNextOneDoesNot() {
        UserEntity user = user(UserRole.USER);
        reserved(FreePlanLimits.MEMORY_MB - 256);
        assertDoesNotThrow(() -> quota.requireRoomFor(user, 256, 0, 0));
        assertEquals(402, refusal(() -> quota.requireRoomFor(user, 257, 0, 0)));
    }

    @Test
    void makingSomethingSmallerIsAllowedEvenOverTheLimit() {
        UserEntity user = user(UserRole.USER);
        reserved(FreePlanLimits.MEMORY_MB + 512);
        assertDoesNotThrow(() -> quota.requireRoomFor(user, -256, 0, 0));
        assertEquals(402, refusal(() -> quota.requireWithinLimits(user)));
    }
}
