package com.cloudbase.security;

import com.cloudbase.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A 401 ends the session in the browser, so only a session that is really invalid may get one. */
class JwtAuthFilterTest {

    private final JwtService jwt = mock(JwtService.class);
    private final UserRepository users = mock(UserRepository.class);
    private final JwtAuthFilter filter = new JwtAuthFilter(jwt, users, new JsonSecurityErrorHandler(new ObjectMapper()));
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final MockFilterChain chain = new MockFilterChain();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private void request() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer token");
        filter.doFilter(request, response, chain);
    }

    @Test
    void aDatabaseOutageIsNotAnInvalidSession() throws Exception {
        when(jwt.isTokenValid("token")).thenReturn(true);
        when(jwt.parseToken("token")).thenReturn(Jwts.claims().subject("u1").build());
        when(users.findById(any())).thenThrow(new DataAccessResourceFailureException("connection refused"));
        request();
        assertEquals(503, response.getStatus());
        assertEquals("10", response.getHeader("Retry-After"));
        assertNull(chain.getRequest(), "the request must not continue without a session check");
    }

    @Test
    void anInvalidTokenContinuesUnauthenticated() throws Exception {
        when(jwt.isTokenValid("token")).thenThrow(new IllegalArgumentException("malformed"));
        request();
        assertNotNull(chain.getRequest());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }
}
