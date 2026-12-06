package com.cloudbase.service.impl;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Custom domains: what people paste is cleaned up, anything else is refused with a reason, never silently changed. */
class CustomHostnameTest {

    private static String check(String typed) {
        return ProjectServiceImpl.hostnameProblem(ProjectServiceImpl.normalizeHostname(typed));
    }

    @Test
    void pastedUrlsAndCapitalsBecomeTheHostname() {
        assertEquals("app.example.com", ProjectServiceImpl.normalizeHostname("  HTTPS://App.Example.com/login?x=1 "));
        assertEquals("app.example.com", ProjectServiceImpl.normalizeHostname("app.example.com."));
        assertEquals("shop.example.co.uk", ProjectServiceImpl.normalizeHostname("http://shop.example.co.uk#top"));
    }

    @Test
    void internationalNamesBecomePunycode() {
        String arabic = ProjectServiceImpl.normalizeHostname("متجر.السعودية");
        assertEquals(true, arabic.startsWith("xn--") && arabic.endsWith(".xn--mgberp4a5d4ar"), arabic);
        assertEquals(arabic, java.net.IDN.toASCII("متجر.السعودية"));
        assertNull(ProjectServiceImpl.hostnameProblem(arabic));
    }

    @Test
    void realHostnamesPass() {
        for (String ok : List.of("app.example.com", "a.io", "my-app.example.org", "x1.y2.example.dev", "app.example.xn--p1ai")) {
            assertNull(check(ok), ok);
        }
    }

    @Test
    void everythingElseIsRefusedWithAReason() {
        for (String bad : List.of("my app.example.com", "app.example.com;", "app\"example.com", "app.example.com:8443",
                "*.example.com", "localhost", "example", "-app.example.com", "app-.example.com", "app..example.com",
                ".example.com", "app.example.123", "a".repeat(64) + ".example.com", ("a".repeat(60) + ".").repeat(5) + "com",
                "app_x.example.com", "app.example.com\nserver_name evil")) {
            assertNotNull(check(bad), bad);
        }
    }
}
