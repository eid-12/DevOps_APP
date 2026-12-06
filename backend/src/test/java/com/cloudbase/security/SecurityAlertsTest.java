package com.cloudbase.security;

import com.cloudbase.email.EmailService;
import com.cloudbase.entity.UserEntity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SecurityAlertsTest {

    private final EmailService email = mock(EmailService.class);
    private final SecurityAlerts alerts = new SecurityAlerts(email);
    private final UserEntity user = new UserEntity();

    SecurityAlertsTest() {
        user.setId("u1");
        user.setName("Owner");
        user.setEmail("owner@example.com");
        when(email.isEnabled()).thenReturn(true);
    }

    @AfterEach
    void clearTransaction() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) TransactionSynchronizationManager.clearSynchronization();
    }

    @Test
    void sentOnlyOnceTheChangeIsCommitted() {
        TransactionSynchronizationManager.initSynchronization();
        alerts.send(user, SecurityAlerts.Event.TWO_FACTOR_OFF);
        verify(email, never()).sendSecurityAlert(anyString(), anyString(), anyString(), anyString(), any());
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(email).sendSecurityAlert(eq("owner@example.com"), eq("Owner"), eq("Two-step sign-in was turned off"),
                contains("no longer asks"), any());
    }

    @Test
    void aRolledBackChangeSendsNothing() {
        TransactionSynchronizationManager.initSynchronization();
        alerts.send(user, SecurityAlerts.Event.PASSWORD_CHANGED);
        TransactionSynchronizationManager.getSynchronizations().forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        verify(email, never()).sendSecurityAlert(anyString(), anyString(), anyString(), anyString(), any());
    }

    @Test
    void aMailFailureNeverBreaksTheChange() {
        doThrow(new IllegalStateException("Resend down")).when(email)
                .sendSecurityAlert(anyString(), anyString(), anyString(), anyString(), any());
        assertDoesNotThrow(() -> alerts.send(user, SecurityAlerts.Event.SIGNED_OUT_EVERYWHERE));
    }

    @Test
    void nothingIsSentWithoutEmailOrAddress() {
        when(email.isEnabled()).thenReturn(false);
        alerts.send(user, SecurityAlerts.Event.PASSWORD_RESET);
        when(email.isEnabled()).thenReturn(true);
        UserEntity noMail = new UserEntity();
        alerts.send(noMail, SecurityAlerts.Event.PASSWORD_RESET);
        verify(email, never()).sendSecurityAlert(anyString(), anyString(), anyString(), anyString(), any());
    }
}
