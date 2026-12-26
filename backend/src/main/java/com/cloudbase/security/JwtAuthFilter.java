package com.cloudbase.security;

import com.cloudbase.entity.UserEntity;
import com.cloudbase.model.AccountStatus;
import com.cloudbase.repository.UserRepository;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

@Component
public class JwtAuthFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthFilter.class);

    private final JwtService jwtService;
    private final UserRepository userRepository;
    private final JsonSecurityErrorHandler errors;

    public JwtAuthFilter(JwtService jwtService, UserRepository userRepository, JsonSecurityErrorHandler errors) {
        this.errors = errors;
        this.jwtService = jwtService;
        this.userRepository = userRepository;
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain
    ) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) {
            String token = header.substring(7);
            try {
                if (jwtService.isTokenValid(token)) {
                    Claims claims = jwtService.parseToken(token);
                    String purpose = claims.get("purpose", String.class);
                    // Reject password-reset / OAuth-state tokens as session credentials
                    if (purpose == null || purpose.isBlank()) {
                        String userId = claims.getSubject();
                        UserEntity user = userRepository.findById(userId).orElse(null);
                        if (user != null && user.getAccountStatus() == AccountStatus.ACTIVE && user.isEmailVerified()
                                && jwtService.isCurrentSession(claims, user.getSessionVersion())) {
                            var auth = new UsernamePasswordAuthenticationToken(
                                    user,
                                    null,
                                    List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name()))
                            );
                            SecurityContextHolder.getContext().setAuthentication(auth);
                        }
                    }
                }
            } catch (DataAccessException | TransactionException e) {
                log.error("Session check failed, database unavailable: {}", e.getMessage());
                // Our fault, not an invalid session: a 401 would sign every open browser out.
                errors.unavailable(response);
                return;
            } catch (RuntimeException invalidToken) {
                SecurityContextHolder.clearContext();
            }
        }
        filterChain.doFilter(request, response);
    }
}
