package com.cloudbase.service.admin;

import com.cloudbase.email.EmailService;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.AccountStatus;
import com.cloudbase.model.UserRole;
import com.cloudbase.repository.UserRepository;
import com.cloudbase.security.SecurityAlerts;
import com.cloudbase.service.AuditService;
import com.cloudbase.service.deploy.RuntimeRevocationService;
import com.cloudbase.service.account.PasswordService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Administrators cannot lock themselves out, and an account that loses access also loses what it runs. */
class UserAdministrationServiceTest {

    private final UserRepository users = mock(UserRepository.class);
    private final AuditService audit = mock(AuditService.class);
    private final RuntimeRevocationService runtimes = mock(RuntimeRevocationService.class);
    private final UserAdministrationService administration = new UserAdministrationService(users, audit,
            mock(EmailService.class), mock(PasswordService.class), runtimes, mock(SecurityAlerts.class));
    private final UserEntity admin = user("admin", UserRole.ADMIN);
    private final UserEntity member = user("member", UserRole.USER);

    private static UserEntity user(String id, UserRole role) {
        UserEntity user = new UserEntity();
        user.setId(id);
        user.setName(id);
        user.setEmail(id + "@cloudbase.test");
        user.setRole(role);
        user.setAccountStatus(AccountStatus.ACTIVE);
        user.setEmailVerified(true);
        user.setDeploymentEnabled(true);
        return user;
    }

    @BeforeEach
    void bothExist() {
        when(users.findById("admin")).thenReturn(Optional.of(admin));
        when(users.findById("member")).thenReturn(Optional.of(member));
    }

    private static void assertRefused(int status, Runnable action) {
        assertEquals(status, assertThrows(ResponseStatusException.class, action::run).getStatusCode().value());
    }

    @Test
    void suspendingAnAccountTakesItsContainersDown() {
        administration.setStatus(admin, "member", AccountStatus.SUSPENDED);
        assertEquals(AccountStatus.SUSPENDED, member.getAccountStatus());
        assertFalse(member.isDeploymentEnabled());
        verify(runtimes).revokeAfterCommit(eq("member"), anyString());
        verify(audit).record(eq(admin), any(), any(), any());
    }

    @Test
    void takingDeployAwayRevokesOnlyWhenItWasOn() {
        administration.setDeployAccess(admin, "member", false);
        administration.setDeployAccess(admin, "member", false);
        verify(runtimes).revokeAfterCommit(eq("member"), anyString());
    }

    @Test
    void nobodyChangesTheirOwnRoleOrStatus() {
        assertRefused(400, () -> administration.setRole(admin, "admin", UserRole.USER));
        assertRefused(400, () -> administration.setStatus(admin, "admin", AccountStatus.SUSPENDED));
        assertEquals(UserRole.ADMIN, admin.getRole());
        verifyNoInteractions(audit, runtimes);
    }

    @Test
    void anUnverifiedAddressCannotBeActivated() {
        member.setEmailVerified(false);
        member.setAccountStatus(AccountStatus.PENDING_ACTIVATION);
        assertRefused(400, () -> administration.setStatus(admin, "member", AccountStatus.ACTIVE));
        verify(users, never()).save(any());
    }

    @Test
    void anUnknownAccountIsNotFound() {
        when(users.findById("ghost")).thenReturn(Optional.empty());
        assertRefused(404, () -> administration.setDeployAccess(admin, "ghost", true));
    }
}
