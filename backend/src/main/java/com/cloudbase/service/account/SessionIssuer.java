package com.cloudbase.service.account;

import com.cloudbase.dto.AuthDtos.AuthResponse;
import com.cloudbase.entity.UserEntity;
import com.cloudbase.security.JwtService;
import org.springframework.stereotype.Component;

/** Hands out a session at the account's current session version. */
@Component
class SessionIssuer {

    private final JwtService jwt;

    SessionIssuer(JwtService jwt) {
        this.jwt = jwt;
    }

    AuthResponse open(UserEntity user, String message) {
        String token = jwt.generateToken(user.getId(), user.getRole().name(), user.getSessionVersion());
        return new AuthResponse(token, AccountMapper.toAccount(user), message,
                jwt.getExpiration(token).toInstant().toString(), jwt.getExpiresInSeconds());
    }
}
