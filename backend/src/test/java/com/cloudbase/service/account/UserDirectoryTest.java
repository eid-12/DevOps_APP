package com.cloudbase.service.account;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class UserDirectoryTest {

    @Test
    void newAccountEmailsAreTrimmedAndLowercased() {
        assertEquals("carol@e2e.test", UserDirectory.normalizeEmail("  Carol@E2E.Test "));
        assertEquals("", UserDirectory.normalizeEmail(null));
    }
}
